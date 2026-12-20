/** One instance owns the lifetime of a mounted designer. Snapshots contain no credentials or live objects. */
export function createSession() {
  let state = Object.freeze({connectionId: null, visit: 0, editor: 0, draft: 0, edit: 0,
    semantic: 0, project: 0, prompt: null});
  const listeners = new Set(), cleanup = new Set(), active = new Map();
  let closed = false, sequence = 0, prompt;

  function publish(patch) {
    if (closed) return;
    state = Object.freeze({...state, ...patch});
    for (const listener of listeners) listener(state);
  }
  function changed(kind) {
    const {draft, edit, semantic, project} = state;
    switch (kind) {
      case 'draft': return publish({draft: draft + 1});
      case 'layout': return publish({edit: edit + 1});
      case 'semantic': return publish({edit: edit + 1, semantic: semantic + 1});
      case 'project': return publish({project: project + 1});
    }
  }
  function answer(id, choice) {
    if (!prompt || prompt.id !== id || (choice !== null && !prompt.choices.includes(choice))) return false;
    const {resolve, owner} = prompt;
    prompt = null;
    if (choice === null) owner.cancelled = true;
    publish({prompt: null});
    resolve(choice);
    return true;
  }
  function ask(owner, kind, choices) {
    if (!owner.current()) return Promise.resolve(null);
    if (prompt) answer(prompt.id, null);
    const model = Object.freeze({id: ++sequence, kind, choices: Object.freeze([...choices])});
    return new Promise(resolve => {
      prompt = {...model, owner, resolve};
      publish({prompt: model});
    });
  }
  function cancel(key, status = 'cancelled') {
    const op = active.get(key);
    if (!op) return;
    active.delete(key);
    if (prompt?.owner === op) answer(prompt.id, null);
    op.resolve({status});
  }

  // Register before invoking the action so reentrant clicks join it. Start synchronously for file pickers.
  function dispatch(key, action) {
    if (closed) return Promise.resolve({status: 'disposed'});
    if (active.has(key)) return active.get(key).promise;
    const op = {id: ++sequence, start: state, current: () => active.get(key) === op && !op.cancelled,
      ask: (kind, choices) => ask(op, kind, choices)};
    op.promise = new Promise((resolve, reject) => Object.assign(op, {resolve, reject}));
    active.set(key, op);
    async function execute() {
      try {
        const value = await action(op);
        op.resolve(op.cancelled ? {status: 'cancelled'} : {status: 'completed', value});
      } catch (error) {
        op.reject(error);
      } finally {
        if (active.get(key) === op) active.delete(key);
      }
    }
    execute();
    return op.promise;
  }
  function invalidate(status) {
    for (const key of [...active.keys()]) cancel(key, status);
  }
  return {
    snapshot: () => state,
    subscribe(fn) { listeners.add(fn); return () => listeners.delete(fn); },
    onDispose(fn) { cleanup.add(fn); },
    visit(connectionId) {
      invalidate('superseded');
      publish({connectionId, visit: state.visit + 1});
    },
    replaceEditor() { publish({editor: state.editor + 1}); },
    changed, answer, cancel, dispatch,
    dispose() {
      if (closed) return;
      closed = true;
      invalidate('disposed');
      listeners.clear();
      for (const fn of cleanup) fn();
      cleanup.clear();
    }
  };
}
