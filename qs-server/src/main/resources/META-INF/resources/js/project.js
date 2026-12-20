import {normalizeProject, restorePayload} from './projects/v1.js';
export {readProject} from './projects/v1.js';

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
    const versions = history.toReversed().map(({version, sql, layout, author, savedAt, references}) =>
      ({version, sql, layout, author, savedAt, references}));
    queries.push({id: q.id, connectionId: q.connectionId, name: q.name, description: q.description, versions});
  }
  return normalizeProject({format: 'Query Studio', version: 1, id, name, activeConnection,
    connections, settings, queries});
}

// Stage into a fresh workspace so errors never replace the live document. One request per version
// keeps large histories independent of the server's per-request limit.
export async function restore(server, file) {
  const document = normalizeProject(file);
  for (const query of document.queries) {
    for (const version of query.versions) data(await server.restore(restorePayload(query, version)));
  }
}
