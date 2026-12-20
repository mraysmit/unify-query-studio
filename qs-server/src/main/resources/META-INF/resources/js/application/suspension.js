/** Each suspension owns an explicit set of write receipts, independent of names and server lists. */
export function suspension({settle,remove,restore}) {
  let active;
  function begin(data) {
    active = {data,owned:new Set()};
    return active;
  }
  async function stop() {
    const failures = [];
    await settle();
    const {owned,data} = active;
    for (const id of owned) {
      try { if ((await remove(id)).ok) continue; }
      catch { /* retain the failed ID for the user */ }
      failures.push('Could not remove demo query ' + id + '.');
    }
    active = null;
    restore(data);
    return failures;
  }
  return {begin,stop,current:()=>active};
}
