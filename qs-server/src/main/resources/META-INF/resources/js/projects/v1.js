import {layoutOf} from './layout.js';

// A project file contains connection references, never a live JDBC configuration or database contents.
// Both designers use the same file format. Only the listed properties can enter a connection definition.
function connection({id, name, dialect, personal, postgres}) {
  const spec = {id, name, dialect, personal: !!personal};
  if (personal && dialect === 'postgresql') {
    const {host, port, database, username} = postgres;
    spec.postgres = {host, port, database, username};
  }
  return spec;
}

const validId = id => typeof id === 'string' && /^[\da-f]{8}(?:-[\da-f]{4}){3}-[\da-f]{12}$/i.test(id);
const string = value => typeof value === 'string' && !!value.trim();
export function readProject(text) {
  return normalizeProject(JSON.parse(text));
}

function reference({table, column, type}) {
  if (!Array.isArray(table) || !table.length || !table.every(string) || !string(column) || !string(type)) {
    throw Error('Invalid field reference.');
  }
  return {table: [...table], column, type};
}

function timestamp(value) {
  return string(value) && /^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d{1,9})?(?:Z|[+-]\d\d:\d\d)$/.test(value)
    && Number.isFinite(Date.parse(value));
}

export function restorePayload({id, connectionId, name, description}, {version, sql, layout, savedAt, references}) {
  return {id, connectionId, name, description, version, sql, layout, savedAt, references};
}

function history(query) {
  const {id, connectionId, name, description = null} = query;
  if (name.length > 255 || (description !== null && typeof description !== 'string')) throw Error('Invalid query metadata.');
  const versions = query.versions.map(({version, sql, layout, author, savedAt, references}) => {
    if (!Array.isArray(references) || !timestamp(savedAt) || (author != null && !string(author))) {
      throw Error('Invalid saved version.');
    }
    const item = {version, sql, layout: layoutOf(layout), author: author ?? null, savedAt, references: references.map(reference)};
    const bytes = new TextEncoder().encode(JSON.stringify(restorePayload({id, connectionId, name, description}, item)));
    if (bytes.length > 256 * 1024) throw Error('Saved version exceeds the restore request limit.');
    return item;
  });
  return {id, connectionId, name, description, versions};
}

export function normalizeProject(file) {
  const {format, version, id, name, activeConnection, connections, settings, queries} = file;
  if (format !== 'Query Studio' || version !== 1 || !validId(id) || !string(name) || name.length > 100 ||
      !Array.isArray(connections) || !Array.isArray(queries) ||
      !['showTableNames', 'autoJoin', 'outputAllFields'].every(k => typeof settings?.[k] === 'boolean')) {
    throw Error('Invalid project.');
  }
  const targets = new Set();
  for (const c of connections) {
    if (!string(c.id) || targets.has(c.id) || !string(c.name) || !['sqlite', 'postgresql'].includes(c.dialect) || (c.personal !== undefined && typeof c.personal !== 'boolean')) throw Error('Invalid connection.');
    if (c.personal && c.dialect === 'postgresql') {
      const pg = c.postgres;
      if (!string(pg?.host) || !Number.isInteger(pg.port) || pg.port < 1 || pg.port > 65535 || !string(pg.database) || !string(pg.username)) throw Error('Invalid PostgreSQL target.');
    }
    targets.add(c.id);
  }
  if (!targets.has(activeConnection)) throw Error('Missing project connection.');
  const ids = new Set();
  for (const q of queries) {
    if (!validId(q.id) || ids.has(q.id) || !string(q.name) || !targets.has(q.connectionId) ||
        !Array.isArray(q.versions) || !q.versions.length ||
        !q.versions.every((v, i) => v.version === i + 1 && string(v.sql))) {
      throw Error('Invalid saved query.');
    }
    ids.add(q.id);
  }
  const {showTableNames, autoJoin, outputAllFields} = settings;
  return {format, version, id, name, activeConnection, connections: connections.map(connection),
    settings: {showTableNames, autoJoin, outputAllFields}, queries: queries.map(history)};
}
