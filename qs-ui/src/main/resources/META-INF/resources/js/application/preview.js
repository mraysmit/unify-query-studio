export const tableKey = table => JSON.stringify(table);
const answer = response => response.ok ? {status:'rows',data:response.data} : {status:'failed',response};
const stale = {status:'stale'};

export function createPreview(read, newId, parameterError) {
  let generation = 0, tab = 0, active, tableRun;
  function cancel() {
    generation++;
    const pending = active;
    active = null;
    if (pending) return pending.api.cancel(pending.id);
  }
  /** @param submit runs a query the server holds. Without it, sql is run on the connection. */
  async function query({sql,parameters,types,submit}, ask, started) {
    const {api,owner,connection} = read();
    const send = submit ?? (request => api.run(connection,{...request,sql,parameterTypes:types}));
    const request = ++generation;
    const current = () => generation === request && read().owner === owner;
    const values = Object.create(null);
    const remaining = [...parameters];
    let reason;
    while (current()) {
      for (const p of remaining) {
        const value = await ask(p,reason);
        if (!current()) return stale;
        if (value === undefined) return {status:'cancelled'};
        values[p.name] = value === '' ? null : value;
      }
      remaining.length = 0;
      const id = newId();
      active = {id,api};
      started();
      let response;
      try {
        response = await send({runId:id,parameterValues:{...values}});
      } finally {
        if (active?.id === id) active = null;
      }
      if (!current()) return stale;
      if (response.ok) return response.data.runId != null && response.data.runId !== id ? stale : answer(response);
      const name = parameterError(response);
      const retry = parameters.find(p => p.name === name);
      if (!retry) return answer(response);
      reason = response.data.message;
      remaining.push(retry);
    }
    return stale;
  }
  function leaveTable() {
    tab++;
    const pending = tableRun;
    tableRun = null;
    if (pending) return pending.api.cancel(pending.id);
  }
  async function table(parts) {
    leaveTable();
    const {api,connection,owner} = read(), ticket = tab, id = newId();
    tableRun = {api,id};
    try {
      const response = await api.run(connection,{runId:id,table:parts});
      if (tab !== ticket || read().owner !== owner || (response.ok && response.data.runId !== id)) return stale;
      return answer(response);
    } finally {
      if (ticket === tab) tableRun = null;
    }
  }
  return {query,table,cancel,running:() => !!active,leaveTable};
}
