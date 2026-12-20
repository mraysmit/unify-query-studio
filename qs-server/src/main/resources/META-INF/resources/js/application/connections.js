// Stage the catalog and library together. A cancelled attempt cannot invalidate its successor.
export function visits() {
  let pending;
  function cancel() {
    pending?.resolve({status: 'cancelled'});
    pending = null;
  }
  async function open(api, id) {
    cancel();
    let resolve;
    const cancelled = new Promise(done => { resolve = done; });
    const token = pending = {resolve};
    try {
      const reads = Promise.all([api.catalog(id), api.queries()]).then(([tables, queries]) => {
        if (pending !== token) return {status: 'cancelled'};
        if (!tables.ok || !queries.ok) return {status: 'failed', failure: !tables.ok ? tables : queries};
        return {status: 'opened', catalog: tables.data, queries: queries.data};
      });
      return await Promise.race([reads, cancelled]);
    } finally {
      if (pending === token) pending = null;
    }
  }
  return {open, cancel};
}

export async function sendFile(api, name, file, newId, progress) {
  if (!file?.size || file.size > 64 * 1024 * 1024) return {ok:false, data:{message:'Choose a SQLite database up to 64 MiB.'}};
  const upload = newId(), size = 192 * 1024;
  for (let offset = 0; offset < file.size; offset += size) {
    progress(Math.floor(100 * offset / file.size));
    const response = await api.sqlite(name, upload, offset, file.size, file.slice(offset, offset + size));
    if (response.status !== 202) return response;
  }
  return {ok:false, data:{message:'The SQLite upload did not complete.'}};
}

export async function finishRegistration(api, id) {
  let result = await api.commit(id);
  if (!result.ok) result = await api.outcome(id);
  if (!result.ok) return 'unknown';
  return result.data.status;
}
