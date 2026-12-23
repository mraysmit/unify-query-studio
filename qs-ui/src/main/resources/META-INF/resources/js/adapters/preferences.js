// Browser policy may deny access even to the storage getter.
export function preferences(storage = () => localStorage, tab = () => sessionStorage) {
  function get(key, store = storage) {
    try { return store().getItem(key); } catch { return null; }
  }
  function set(key, value, store = storage) {
    try {
      if (value == null) store().removeItem(key);
      else store().setItem(key, value);
    } catch { /* Optional preferences cannot prevent editing or saving. */ }
  }
  // People can share a browser, so every key ends with its account. The last account's settings
  // arrange the page until the server has said who is signed in.
  let account = get('qs.account');
  const read = (name, store) => account ? get(name + '.' + account, store) : null;
  const write = (name, value, store) => { if (account) set(name + '.' + account, value, store); };
  function json(key) {
    try { return JSON.parse(read(key)); } catch { return null; }
  }
  return {
    /** Whether the account signed in is not the one whose settings are in use. Null is an account the server could not name. */
    use(next) {
      if (next === account) return false;
      account = next;
      if (next) set('qs.account', next);
      return true;
    },
    options() {
      const value = json('qs.options');
      const fields = ['showTableNames', 'autoJoin', 'outputAllFields'];
      return Object.fromEntries(fields.filter(k => typeof value?.[k] === 'boolean').map(k => [k, value[k]]));
    },
    saveOptions: options => write('qs.options', JSON.stringify(options)),
    zoom() {
      const font = json('qs.zoomFont');
      return typeof font?.family === 'string' && [12,14,16,18,20,24].includes(Number(font.size)) ? font : null;
    },
    saveZoom: font => write('qs.zoomFont', JSON.stringify(font)),
    panels: () => Object.fromEntries(Object.entries(json('qs.panelSizes') || {}).filter(([, n]) => Number.isFinite(n))),
    savePanels: panels => write('qs.panelSizes', JSON.stringify(panels)),
    collapsed: () => read('qs.navShut') === 'true',
    collapse: value => write('qs.navShut', String(value)),
    // One opaque reference to the open query per browser tab. SQL, layout and parameters never go into browser storage.
    draftId: () => read('qs.draft', tab),
    rememberDraft: id => write('qs.draft', id, tab),
    lastConnection: () => read('qs.connection'),
    rememberConnection: id => write('qs.connection', id),
    recent() {
      const ids = json('qs.recent');
      return Array.isArray(ids) ? ids.filter(id => typeof id === 'string') : [];
    },
    saveRecent: list => write('qs.recent', list && JSON.stringify(list))
  };
}

// Parameter input stays in memory. An unnamed query gets a fresh editor identity.
export function parameterRecall() {
  const memory = new Map();
  return (...scope) => {
    const key = JSON.stringify(scope);
    if (!memory.has(key)) memory.set(key, Object.create(null));
    return memory.get(key);
  };
}
