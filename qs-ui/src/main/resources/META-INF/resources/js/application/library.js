/** One pending write per editor. Never identify a saved query by its display name. */
export function createLibrary(session, server, newId) {
  let reading = 0, listing = 0;
  const writes = new Map(), unresolved = new Map();
  const current = start => {
    const now = session.snapshot();
    return now.visit === start.visit && now.editor === start.editor;
  };

  async function send(entry) {
    const {api, key, queryId, body} = entry;
    return queryId ? api.saveQuery(queryId, body, key) : api.createQuery(body, key);
  }

  async function deliver(entry, retry) {
    const {api, key, start, body} = entry;
    let checking = retry;
    let response = retry ? await api.receipt(key) : await send(entry);
    if (retry && response.status === 404) {
      checking = false;
      response = await send(entry);
    }
    if (!checking && (response.status === 0 || response.kind === 'invalid')) {
      checking = true;
      response = await api.receipt(key);
    }
    const active = current(start);
    if (checking && !response.ok) {
      unresolved.set(start.editor, entry);
      return {status:'unknown', current:active};
    }
    unresolved.delete(start.editor);
    if (!response.ok) return {status:'failed', current:active, response};
    const now = session.snapshot();
    return {status:'saved', id:response.data.id, version:response.data.version, name:body.name,
      current:active, dirty:now.edit !== start.edit || now.draft !== start.draft};
  }

  function write(queryId, body) {
    const start = session.snapshot(), id = start.editor;
    if (writes.has(id)) return writes.get(id);
    const previous = unresolved.get(id);
    const entry = previous || {start, queryId, body: structuredClone(body), key:newId(), api:server()};
    const pending = deliver(entry, !!previous).finally(() => writes.delete(id));
    writes.set(id, pending);
    return pending;
  }

  async function read(id, version) {
    const api = server(), start = session.snapshot(), request = ++reading;
    const valid = () => current(start) && request === reading && start.edit === session.snapshot().edit
      && start.draft === session.snapshot().draft;
    const latest = await api.query(id);
    if (!valid()) return {status:'superseded'};
    if (!latest.ok) return {status:'unavailable'};
    let view = latest.data;
    if (version != null && version !== view.version) {
      const versions = await api.versions(id);
      if (!valid()) return {status:'superseded'};
      if (!versions.ok) return {status:'failed', response:versions};
      const previous = versions.data.find(v => v.version === version);
      if (!previous) return {status:'missing'};
      view = {...previous, version:view.version, drift:view.drift};
    }
    return {status:'opened', view, valid, api};
  }

  async function list() {
    const request = ++listing, start = session.snapshot();
    const r = await server().queries();
    if (request !== listing || start.visit !== session.snapshot().visit) return {status:'superseded'};
    return r.ok ? {status:'listed', items:r.data} : {status:'failed', response:r};
  }

  async function rename(id, name) {
    const api = server(), start = session.snapshot();
    const r = await api.query(id);
    if (!current(start)) return null;
    if (!r.ok) return r;
    const {connectionId, sql, layout, description, version} = r.data;
    const response = await api.saveQuery(id, {name, connectionId, sql, layout, description, baseVersion:version}, newId());
    return current(start) ? response : null;
  }
  return {write, read, list, rename, history: id => server().versions(id), remove: id => server().deleteQuery(id)};
}
