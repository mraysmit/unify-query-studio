export const tableKey = table => JSON.stringify(table);
const maxRows = 100;
const answer = response => response.ok ? {status:'rows',data:response.data} : {status:'failed',response};
const stale = {status:'stale'};

export function createPreview(read, newId, parameterError) {
  let generation = 0, tab = 0, active;
  function cancel() {
    generation++;
    const pending = active;
    active = null;
    if (pending) return pending.api.cancel(pending.id);
  }
  async function query({sql,parameters,types}, ask, started) {
    const {api,owner,connection} = read();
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
        response = await api.run(connection,{runId:id,sql,maxRows,parameterTypes:types,parameterValues:{...values}});
      } finally {
        if (active?.id === id) active = null;
      }
      if (!current()) return stale;
      if (response.ok) return answer(response);
      const name = parameterError(response);
      const retry = parameters.find(p => p.name === name);
      if (!retry) return answer(response);
      reason = response.data.message;
      remaining.push(retry);
    }
    return stale;
  }
  async function table(parts) {
    const {api,connection,owner} = read(), ticket = ++tab;
    const sql = 'SELECT * FROM ' + parts.map(part => '"' + part.replaceAll('"','""') + '"').join('.');
    const response = await api.run(connection,{runId:newId(),sql,maxRows,parameterValues:{}});
    return tab === ticket && read().owner === owner ? answer(response) : stale;
  }
  return {query,table,cancel,running:() => !!active,leaveTable:() => ++tab};
}
