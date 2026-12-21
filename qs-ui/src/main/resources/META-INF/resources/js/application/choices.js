// A menu describes a set of sources. Criteria, layout and column edits do not change it.
export function createChoices(session,read,refresh,failed) {
  let entry;
  session.onDispose(()=>{ entry = null; });

  function snapshot() {
    const {api,connection,catalog,query} = read();
    const {visit,editor} = session.snapshot();
    const sources = query.sources.map(({alias,table})=>({alias,table}));
    return {api,catalog,connection,sources,key:JSON.stringify([visit,editor,connection,sources])};
  }
  function matches(state) {
    return entry && entry.key === state.key && entry.api === state.api && entry.catalog === state.catalog;
  }
  async function load(request) {
    const reply = await request.api.choices(request.connection,request.sources);
    if (entry !== request) return;
    if (!matches(snapshot())) {
      entry = null;
      return;
    }
    if (!reply.ok) {
      request.failed = true;
      if (read().query.totals) refresh();
      failed(reply);
      return;
    }
    request.data = reply.data;
    if (read().query.totals) refresh();
    return request.data;
  }
  function menus() {
    const state = snapshot();
    if (!matches(state)) {
      entry = state;
      entry.pending = load(state);
    }
    return entry;
  }
  return {
    gridChoices() {
      const request = menus();
      return request.failed ? {failed:true} : request.data ?? null;
    },
    retryChoices() {
      if (entry?.failed) {
        entry = null;
        refresh();
      }
    },
    async fieldChoices(column) {
      if (entry?.failed) entry = null;
      const request = menus();
      const data = await request.pending;
      if (!data || entry !== request || !matches(snapshot())) return;
      return data.sources.find(s=>s.alias === column?.table)?.fields ?? data.qualified;
    }
  };
}
