import {createRoot} from 'react-dom/client'
import {flushSync} from 'react-dom'
import {FileMenu} from './FileMenu'
export {createEditor} from './client'
export {checkDesigner} from './designer'

export function mountFileMenu(host:HTMLElement, onAction:(id:string)=>void) {
  const root = createRoot(host)
  return {
    update(page:string, project:boolean, actions:Record<string,string|false>) {
      const enabled = {newQuery:!!actions.newQuery,backstageSave:!!actions.backstageSave}
      flushSync(()=>root.render(<FileMenu page={page} project={project} enabled={enabled} onAction={onAction}/>))
    },
    dispose(){ root.unmount() }
  }
}
