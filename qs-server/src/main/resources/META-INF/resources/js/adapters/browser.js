import {createServer} from './http.js';
import {preferences, parameterRecall} from './preferences.js';
import * as files from './files.js';

const uuid = () => globalThis.crypto?.randomUUID?.() || 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, c => { const r = Math.random() * 16 | 0; return (c === 'x' ? r : (r & 3 | 8)).toString(16); });
export function browserServices() {
  const controller = new AbortController();
  const {signal} = controller;
  const listen = (target, event, handler, capture = false) =>
    target.addEventListener(event, handler, {capture, signal});
  return {
    signal, listen, dispose: () => controller.abort(),
    uuid, files, preferences: preferences(), recall: parameterRecall(),
    schedule: (fn, ms) => setTimeout(fn, ms), cancel: id => clearTimeout(id),
    server: scope => createServer((path, options) => fetch(path, {...options, signal}), scope)
  };
}
