import {browserServices} from './adapters/browser.js';
import {createSession} from './application/session.js';
import {mountDesigner} from './legacy-controller.js';

let mounted;
export function boot() {
  mounted?.dispose();
  const session = createSession();
  const ready = mountDesigner(session, browserServices());
  mounted = {ready, dispose: session.dispose};
  return mounted;
}

boot();
