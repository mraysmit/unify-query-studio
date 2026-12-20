// A project file contains connection references, never a live JDBC configuration or database contents.
// Both designers use the same file format. Only the listed properties can enter a connection definition.
function connection({id, name, dialect, personal, postgres}) {
  const spec = {id, name, dialect, personal: !!personal};
  if (postgres) {
    const {host, port, database, username} = postgres;
    spec.postgres = {host, port, database, username};
  }
  return spec;
}

const validId = id => typeof id === 'string' && /^[\da-f]{8}(?:-[\da-f]{4}){3}-[\da-f]{12}$/i.test(id);
const string = value => typeof value === 'string' && !!value.trim();
export function readProject(text) {
  const file = JSON.parse(text);
  const {format, version, id, name, activeConnection, connections, settings, queries} = file;
  if (format !== 'Query Studio' || version !== 1 || !validId(id) || !string(name) || name.length > 100 ||
      !Array.isArray(connections) || !Array.isArray(queries) ||
      !['showTableNames', 'autoJoin', 'outputAllFields'].every(k => typeof settings?.[k] === 'boolean')) {
    throw Error('Invalid project.');
  }
  const targets = new Set();
  for (const c of connections) {
    if (!string(c.id) || targets.has(c.id) || !string(c.name) || !string(c.dialect)) throw Error('Invalid connection.');
    if (c.personal && c.dialect === 'postgresql') {
      const pg = c.postgres;
      if (!string(pg?.host) || !Number.isInteger(pg.port) || !string(pg.database) || !string(pg.username)) throw Error('Invalid PostgreSQL target.');
    }
    targets.add(c.id);
  }
  if (!targets.has(activeConnection)) throw Error('Missing project connection.');
  const ids = new Set();
  for (const q of queries) {
    if (!validId(q.id) || ids.has(q.id) || !string(q.name) || !targets.has(q.connectionId) ||
        !Array.isArray(q.versions) || !q.versions.length ||
        !q.versions.every((v, i) => v.version === i + 1 && string(v.sql) && Number.isFinite(Date.parse(v.savedAt)))) {
      throw Error('Invalid saved query.');
    }
    ids.add(q.id);
  }
  const {showTableNames, autoJoin, outputAllFields} = settings;
  return {format, version, id, name, activeConnection, connections: connections.map(connection),
    settings: {showTableNames, autoJoin, outputAllFields}, queries};
}

function data(response) {
  if (!response.ok) throw Error('Project request failed.');
  return response.data;
}

export async function snapshot(server, {id, name, connections}, activeConnection, settings) {
  const queries = [];
  for (const q of data(await server.queries())) {
    if (!connections.some(c => c.id === q.connectionId)) continue;
    const history = data(await server.versions(q.id));
    if (history.length !== q.version) throw Error('The query changed while saving.');
    const versions = history.reverse().map(({version, sql, layout, author, savedAt, references}) =>
      ({version, sql, layout, author, savedAt, references}));
    queries.push({id: q.id, connectionId: q.connectionId, name: q.name, description: q.description, versions});
  }
  return {format: 'Query Studio', version: 1, id, name, activeConnection,
    connections: connections.map(connection), settings: {...settings}, queries};
}

// Stage into a fresh workspace so errors never replace the live document. One request per version
// keeps large histories independent of the server's per-request limit.
export async function restore(server, file) {
  for (const {id, connectionId, name, description, versions} of file.queries) {
    for (const {version, sql, layout, savedAt, references} of versions) {
      data(await server.restore({id, connectionId, name, description, version, sql, layout, savedAt, references}));
    }
  }
}

export function download(file) {
  const link = document.createElement('a');
  link.download = file.name + '.qstudio';
  link.href = URL.createObjectURL(new Blob([JSON.stringify(file, null, 2)], {type: 'application/json'}));
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 1000);
}

// Recent entries are snapshots, scoped by signed-in account. Opening from disk always reads that file.
// Keep the read/modify/write in one transaction so two designers cannot drop one another's saves.
export function recentProjects(scope, file) {
  if (!scope) return Promise.resolve([]);
  return new Promise((resolve, reject) => {
    const open = indexedDB.open('qs.projects', 1);
    open.onupgradeneeded = () => open.result.createObjectStore('recent');
    open.onerror = reject;
    open.onsuccess = () => {
      const db = open.result;
      const tx = db.transaction('recent', file === undefined ? 'readonly' : 'readwrite');
      db.close();
      tx.onabort = reject;
      const store = tx.objectStore('recent');
      const request = store.get(scope);
      let list;
      request.onsuccess = () => {
        list = request.result || [];
        if (file === null) {
          list = [];
          store.delete(scope);
        } else if (file) {
          list = [file, ...list.filter(old => old.id !== file.id)].slice(0, 10);
          store.put(list, scope);
        }
      };
      tx.oncomplete = () => resolve(list);
    };
  });
}
