// The page's calls to the Query Studio API, one function per endpoint. The fetch function is passed in,
// so the unit tests in src/test/js use a fake one. Every call answers {ok, status, data} and never throws.

/**
 * The server, reached through `fetch` with the page's session cookie. `unreachable` is told when a call
 * cannot reach it at all (the network is down, or the session has ended and the sign-in page answered).
 */
export function createServer(fetch, {unreachable = () => {}, workspace, expectedId, attempt} = {}, editorFactory, checkDesigner = (_,r)=>r, workspaceFactory) {
  async function request(method, path, body, write) {
    let response, text;
    try {
      const binary = body instanceof Blob;
      const headers = body === undefined ? {} : {'Content-Type': binary ? 'application/octet-stream' : 'application/json'};
      if (attempt) headers['X-Query-Studio-Attempt'] = attempt;
      if (write) headers['X-Query-Studio-Write'] = write;
      if (workspace) headers['X-Query-Studio-Project'] = workspace;
      if (expectedId && method === 'POST' && path.startsWith('api/personal/')) {
        headers['X-Query-Studio-Reconnect'] = expectedId;
      }
      response = await fetch(path, {method, credentials: 'same-origin',
        ...(path === 'api/queries/project' ? {keepalive: true} : {}),
        headers, body: binary ? body : JSON.stringify(body)});
      text = await response.text();
    } catch {
      unreachable();
      return {kind: 'unavailable', ok: false, status: 0, data: null};
    }
    const {ok, status} = response;
    if (status === 401 || /^\s*</.test(text)) {
      unreachable();
      return {kind: 'authentication', ok: false, status, data: {message: 'Reload the page to sign in again.'}};
    }
    let data = null;
    if (text) {
      try { data = JSON.parse(text); }
      catch { if (!ok) data = {message: text}; }
    }
    if (ok && status !== 204 && status !== 202 && (!data || typeof data !== 'object')) {
      return {kind: 'invalid', ok: false, status, data: {message: 'The server returned an invalid response.'}};
    }
    const kind = status === 202 ? 'accepted' : status === 204 ? 'empty'
      : status === 409 ? 'conflict' : status === 422 ? 'validation' : ok ? 'success' : 'error';
    return {kind, ok, status, data};
  }
  const connection = (id, path) => `api/connections/${encodeURIComponent(id)}/${path}`;
  const designer = async (id, operation, body, suffix = '') => {
    const path = 'api/v1/connections/' + encodeURIComponent(id) + '/' + operation + suffix;
    return checkDesigner(operation,await request(body ? 'POST' : 'GET',path,body));
  };
  const savedQuery = (id, path = '') => `api/queries/${encodeURIComponent(id)}${path}`;
  return {
    workspace: workspaceFactory && ((connection,uuid) => workspaceFactory(connection,request,uuid,workspace ?? null)),
    editor: editorFactory && ((connection,uuid,outputAllFields,group,query) => editorFactory(connection,request,uuid,outputAllFields,group,query)),
    connections: () => request('GET', 'api/connections'),
    commit: id => request('POST', 'api/personal/attempts/' + encodeURIComponent(id) + '/commit'),
    abort: id => request('DELETE', 'api/personal/attempts/' + encodeURIComponent(id)),
    outcome: id => request('GET', 'api/personal/attempts/' + encodeURIComponent(id)),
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
      designer(connectionId,'design:compile',design,revision == null ? '' : `?revision=${revision}`),
    /** Adds a table ({table: qualified name}) or a saved query ({query: id}) to `design` (null for its fields alone). */
    addSource: (connectionId, design, source) => request('POST', connection(connectionId, 'design:add-source'), {design, ...source}),
    parse: (connectionId, sql, lastColumn = 0) => designer(connectionId,'sql:parse',{sql,lastColumn}),
    choices: (id,sources) => designer(id,'choices',{sources}),
    grid: (id,design,edit,revision) => designer(id,'edits',{design,edit,revision}),
    example: id => designer(id,'example'),
    run: (connectionId, run) => designer(connectionId,'runs',run),
    cancel: runId => request('DELETE', `api/runs/${encodeURIComponent(runId)}`),
    queries: () => request('GET', 'api/queries'),
    revision: () => request('GET', 'api/queries/revision'),
    restore: (version, position) => request('POST', 'api/v1/projects/versions/' + position, version),
    publishProject: (header, count) => request('POST', 'api/v1/projects/publish/' + count, header),
    exportProject: header => request('POST', 'api/v1/projects/export', header),
    closeProject: () => request('DELETE', 'api/queries/project'),
    query: id => request('GET', savedQuery(id)),
    versions: id => request('GET', savedQuery(id, '/versions')),
    receipt: key => request('GET', 'api/queries/writes/' + encodeURIComponent(key)),
    createQuery: (body, key) => request('POST', 'api/queries', body, key),
    saveQuery: (id, body, key) => request('PUT', savedQuery(id), body, key),
    deleteQuery: id => request('DELETE', savedQuery(id)),
  };
}

/** What went wrong, from a failed call: the server's message, else its diagnostics, else the status. */
export function messageOf(r) {
  return r.data?.message || r.data?.diagnostics?.map(d => d.message).join(' ') || `The server answered ${r.status}.`;
}

export function parameterError(response) {
  return response.data?.parameter;
}
