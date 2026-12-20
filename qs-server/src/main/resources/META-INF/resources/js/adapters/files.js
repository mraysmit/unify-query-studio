export function download(name, text, type, platform = globalThis) {
  const link = platform.document.createElement('a');
  link.download = name;
  const url = platform.URL.createObjectURL(new Blob([text], {type}));
  try {
    link.href = url;
    link.click();
    return 'requested';
  } finally {
    platform.setTimeout(() => platform.URL.revokeObjectURL(url), 1000);
  }
}

export const readText = file => file.text();
export const selectedFile = input => input.files[0];
export const sqlFile = (sql, name) => new File([sql], name);
export const clipboard = {
  readText: () => navigator.clipboard.readText(),
  writeText: text => navigator.clipboard.writeText(text)
};

// Recent entries are snapshots, scoped by signed-in account. Opening from disk always reads that file.
// Keep the read/modify/write in one transaction so two designers cannot drop one another's saves.
export function recentProjects(scope, file, platform = globalThis) {
  if (!scope) return Promise.resolve([]);
  return new Promise((resolve, reject) => {
    const open = platform.indexedDB.open('qs.projects', 1);
    open.onupgradeneeded = () => open.result.createObjectStore('recent');
    open.onerror = reject;
    open.onsuccess = () => {
      const db = open.result;
      const tx = db.transaction('recent', file === undefined ? 'readonly' : 'readwrite');
      db.close();
      tx.onabort = reject;
      const store = tx.objectStore('recent');
      const request = store.get(scope);
      let list;
      request.onsuccess = () => {
        list = request.result || [];
        if (file === null) {
          list = [];
          store.delete(scope);
        } else if (file) {
          list = [file, ...list.filter(old => old.id !== file.id)].slice(0, 10);
          store.put(list, scope);
        }
      };
      tx.oncomplete = () => resolve(list);
    };
  });
}
