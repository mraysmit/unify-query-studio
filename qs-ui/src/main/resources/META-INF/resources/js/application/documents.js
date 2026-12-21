import {normalizeProject, restorePayload} from '../projects/v1.js';
export {readProject} from '../projects/v1.js';

function data(response) {
  if (!response.ok) throw Error('Project request failed.');
  return response.data;
}

export async function snapshot(server, {id, name, connections}, activeConnection, settings) {
  const before = data(await server.revision()).revision;
  const queries = [];
  for (const q of data(await server.queries())) {
    if (!connections.some(c => c.id === q.connectionId)) continue;
    const history = data(await server.versions(q.id));
    if (history.length !== q.version) throw Error('The query changed while saving.');
    const versions = history.toReversed().map(({version, sql, layout, author, savedAt, references}) =>
      ({version, sql, layout, author, savedAt, references}));
    queries.push({id: q.id, connectionId: q.connectionId, name: q.name, description: q.description, versions});
  }
  if (!Number.isSafeInteger(before) || data(await server.revision()).revision !== before) {
    throw Error('The query library changed while saving.');
  }
  return normalizeProject({format: 'Query Studio', version: 1, id, name, activeConnection,
    connections, settings, queries});
}

// Only the candidate owns the new workspace. Release never touches the currently displayed project.
export function createDocuments(ports) {
  let generation = 0;

  async function release(api) {
    try { return (await api.closeProject()).ok; } catch { return false; }
  }

  async function save(server, document, connection, settings, standalone) {
    const token = ++generation;
    let candidate;
    try {
      const file = await snapshot(server, structuredClone(document), connection, {...settings});
      if (standalone) {
        candidate = ports.server(document.workspace);
        await restore(candidate, file);
      }
      if (token !== generation) throw Error('Replaced while saving.');
      ports.download(file);
      const remembered = await Promise.resolve().then(() => ports.remember(file)).catch(() => false);
      if (token !== generation) throw Error('Replaced while saving.');
      return {status:'requested', confirmRequired:!remembered, file};
    } catch {
      return {status:'failed', cleanupFailed:!!candidate && !await release(candidate)};
    }
  }

  async function open(input, personal) {
    const token = ++generation;
    const workspace = ports.newId();
    let attempt, api, committed = false;
    const result = {status:'failed'};
    const current = () => token === generation;
    const base = ports.server();
    try {
      const file = normalizeProject(input);
      const available = [...data(await base.connections())], targets = [];
      if (!current()) return {status:'superseded'};
      for (const c of file.connections) {
        let target = available.find(t => t.id === c.id && t.dialect === c.dialect);
        if (!target) {
          if (!personal || !c.personal) {
            result.status = 'unavailable';
            result.name = c.name;
            return result;
          }
          attempt ??= ports.newId();
          target = await ports.reconnect(c, attempt, workspace);
          if (!target || !current()) {
            result.status = current() ? 'cancelled' : 'superseded';
            return result;
          }
          available.push(target);
        }
        targets.push(target);
      }
      ports.progress?.(true);
      api = ports.server(workspace, attempt);
      for (const target of targets) {
        if (target.id !== file.activeConnection) data(await api.catalog(target.id));
      }
      if (!current()) return {status:'superseded'};
      await restore(api, file);
      if (!current()) return {status:'superseded'};
      ports.progress?.(false);
      const destination = {id:file.id, name:file.name, settings:file.settings, activeConnection:file.activeConnection,
        connections:targets, workspace, changed:false};
      committed = await ports.publish(file.activeConnection, {destination, automatic:true, available, attempt, current});
      if (!committed) result.status = 'cancelled';
      else {
        result.status = 'opened';
        await ports.remember(file);
      }
    } catch {
      if (committed) result.recentFailed = true;
    } finally {
      if (!committed) {
        if (current()) ports.progress?.(false);
        if (attempt) {
          try { result.cleanupFailed = !(await base.abort(attempt)).ok; }
          catch { result.cleanupFailed = true; }
        }
        if (api && !await release(api)) result.cleanupFailed = true;
      }
    }
    return result;
  }
  return {save, open, release, cancel: () => ++generation};
}

// Stage into a fresh workspace so errors never replace the live document. One request per version
// keeps large histories independent of the server's per-request limit.
export async function restore(server, file) {
  const document = normalizeProject(file);
  for (const query of document.queries) {
    for (const version of query.versions) data(await server.restore(restorePayload(query, version)));
  }
}
