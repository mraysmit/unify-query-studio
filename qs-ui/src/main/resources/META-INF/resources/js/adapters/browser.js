import {createServer,parameterError,messageOf} from './http.js';
import {preferences, parameterRecall} from './preferences.js';
import * as files from './files.js';

const uuid = () => globalThis.crypto?.randomUUID?.() || 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, c => { const r = Math.random() * 16 | 0; return (c === 'x' ? r : (r & 3 | 8)).toString(16); });
export function browserServices() {
  const controller = new AbortController();
  const {signal} = controller;
  const listen = (target, event, handler, capture = false) =>
    target.addEventListener(event, handler, {capture, signal});
  return {
    mountFileMenu:window.QueryStudioFile.mountFileMenu,
    mountQueryTabs:window.QueryStudioFile.mountQueryTabs,
    signal, listen,parameterError,messageOf, dispose: () => controller.abort(),
    uuid, files, preferences: preferences(), recall: parameterRecall(),
    schedule: (fn, ms) => setTimeout(fn, ms), cancel: id => clearTimeout(id),
    server: scope => createServer((path, options) => fetch(path, {...options, signal}), scope, window.QueryStudioFile.createEditor, window.QueryStudioFile.checkDesigner, window.QueryStudioFile.createWorkspaceClient)
  };
}

export function browserLifetime({listen}) {
  const initial = document.body.cloneNode(true);
  return {
    closeTour:()=>window.QueryStudioDemo.close(),
    bind(dispatch, resize) {
      listen(window,'beforeunload',event=>{
        if (dispatch({type:'shouldWarn',args:[]})) { event.preventDefault(); event.returnValue = ''; }
      });
      listen(window,'pagehide',event=>{ if (!event.persisted) dispatch({type:'pageHidden',args:[]}); });
      listen(window,'online',()=>dispatch({type:'retryDraft',args:[]}));
      listen(window,'resize',resize);
    },
    release() {
      window.QueryStudioDemo.close();
      delete window.QueryStudioDemo;
      document.body.replaceWith(initial);
    }
  };
}

export function installDemo(driver, signal) {
  const {open, close, run, scenarios, intercept} = driver;
  document.querySelector('#demoButton').onclick = open;
  // While the demo drives the page, the keyboard belongs to the panel: keys elsewhere do nothing (the shield takes clicks).
  // The demo's own keys are not the user's, so they pass.
  for (const type of ['keydown', 'keypress', 'keyup', 'beforeinput', 'paste', 'drop']) {
    window.addEventListener(type, intercept, {capture: true, signal});
  }
  window.QueryStudioDemo = {open, close, run, scenarios: scenarios.map(({id, title}) => ({id, title}))};
}
