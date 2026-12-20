// The page's calls to the Query Studio API, one function per endpoint. The fetch function is passed in,
// so the unit tests in src/test/js use a fake one. Every call answers {ok, status, data} and never throws.

/**
 * The server, reached through `fetch` with the page's session cookie. `unreachable` is told when a call
 * cannot reach it at all (the network is down, or the session has ended and the sign-in page answered).
 */
export function createServer(fetch, {unreachable = () => {}} = {}) {
  async function request(method, path, body) {
    let response;
    try {
      const binary = body instanceof Blob;
      response = await fetch(path, {method, credentials: 'same-origin',
        ...(path === 'api/queries/project' ? {keepalive: true} : {}),
        headers: body === undefined ? {} : {'Content-Type': binary ? 'application/octet-stream' : 'application/json'},
        body: binary ? body : JSON.stringify(body)});
    } catch {
      unreachable();
      return {ok: false, status: 0, data: null};
    }
    const text = await response.text();
    let data = null;
    if (text) { try { data = JSON.parse(text); } catch { data = {message: text}; } }
    return {ok: response.ok, status: response.status, data};
  }
  const connection = (id, path) => `api/connections/${encodeURIComponent(id)}/${path}`;
  const savedQuery = (id, path = '') => `api/queries/${encodeURIComponent(id)}${path}`;
  return {
    connections: () => request('GET', 'api/connections'),
    personal: () => request('GET', 'api/personal'),
    postgres: details => request('POST', 'api/personal/postgresql', details),
    sqlite: (name, upload, offset, total, part) => request('POST',
      'api/personal/sqlite?' + new URLSearchParams({name, upload, offset, total}), part),
    forget: id => request('DELETE', 'api/personal/' + encodeURIComponent(id)),
    catalog: connectionId => request('GET', connection(connectionId, 'catalog')),
    functions: connectionId => request('GET', connection(connectionId, 'functions')),
    /**
     * The design compiled; a crosstab without Column Headings has them read from the data in the same call. The answer
     * carries `revision` back, to be matched with the design the page has when it comes.
     */
    compile: (connectionId, design, revision) =>
      request('POST', connection(connectionId, 'design:compile') + (revision == null ? '' : `?revision=${revision}`), design),
    /** Adds a table ({table: qualified name}) or a saved query ({query: id}) to `design` (null for its fields alone). */
    addSource: (connectionId, design, source) => request('POST', connection(connectionId, 'design:add-source'), {design, ...source}),
    renameSource: (connectionId, design, from, to) => request('POST', connection(connectionId, 'design:rename-source'), {design, from, to}),
    parse: (connectionId, sql) => request('POST', connection(connectionId, 'sql:parse'), {sql}),
    run: (connectionId, run) => request('POST', connection(connectionId, 'runs'), run),
    cancel: runId => request('DELETE', `api/runs/${encodeURIComponent(runId)}`),
    queries: () => request('GET', 'api/queries'),
    restore: version => request('POST', 'api/queries/restore', version),
    closeProject: () => request('DELETE', 'api/queries/project'),
    query: id => request('GET', savedQuery(id)),
    versions: id => request('GET', savedQuery(id, '/versions')),
    createQuery: body => request('POST', 'api/queries', body),
    saveQuery: (id, body) => request('PUT', savedQuery(id), body),
    deleteQuery: id => request('DELETE', savedQuery(id)),
  };
}

/** What went wrong, from a failed call: the server's message, else its diagnostics, else the status. */
export function messageOf(r) {
  return r.data?.message || r.data?.diagnostics?.map(d => d.message).join(' ') || `The server answered ${r.status}.`;
}
