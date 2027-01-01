import {browserServices,browserLifetime,installDemo} from './adapters/browser.js';
import {createSession} from './application/session.js';
import {createWorkspace} from './application/workspace.js';
import {mountWorkbench} from './ui/workbench.js';
import * as markup from './presenters/view.js';
import {createDemo} from './tour/driver.js';

let mounted;
export function boot() {
  mounted?.dispose();
  const session = createSession();
  const services = browserServices();
  const lifetime = browserLifetime(services);
  const screen = mountWorkbench(intent=>workspace.dispatch(intent),services.listen,markup,
    {panels:services.preferences.panels(),collapsed:services.preferences.collapsed()}, lifetime.closeTour, services.mountFileMenu, services.mountQueryTabs);
  const workspace = createWorkspace(session,services,screen);
  installDemo(createDemo(workspace.tour,services.schedule),services.signal);
  lifetime.bind(workspace.dispatch,screen.resize);
  session.onDispose(lifetime.release);
  mounted = {ready:workspace.start(),dispose:session.dispose};
  return mounted;
}

boot();
