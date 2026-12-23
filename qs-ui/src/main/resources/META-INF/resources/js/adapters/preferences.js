// Browser policy may deny access even to the storage getter.
export function preferences(storage = () => localStorage, tab = () => sessionStorage) {
  function read(key) {
    try { return storage().getItem(key); } catch { return null; }
  }
  function write(key, value) {
    try {
      if (value == null) storage().removeItem(key);
      else storage().setItem(key, value);
    } catch { /* Optional preferences cannot prevent editing or saving. */ }
  }
  function json(key) {
    try { return JSON.parse(read(key)); } catch { return null; }
  }
  return {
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
    draftId() {
      try { return tab().getItem('qs.draft'); } catch { return null; }
    },
    rememberDraft(id) {
      try {
        if (id) tab().setItem('qs.draft',id);
        else tab().removeItem('qs.draft');
      } catch { /* Storage can be disabled. Editing still works. */ }
    },
    lastConnection: () => read('qs.connection'),
    rememberConnection: id => write('qs.connection', id),
    recent(key) {
      const ids = json(key);
      return Array.isArray(ids) ? ids.filter(id => typeof id === 'string') : [];
    },
    saveRecent: (key, list) => write(key, list && JSON.stringify(list))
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
