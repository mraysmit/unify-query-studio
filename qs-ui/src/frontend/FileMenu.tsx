type MenuProps = {
  page: string
  project: boolean
  enabled: {newQuery:boolean,backstageSave:boolean}
  onAction: (id:string)=>void
}

export function FileMenu({page,project,enabled,onAction}:MenuProps) {
  const item = (id:string,label:string,options:{
    page?:string, hidden?:boolean, className?:string, enabled?:boolean, description?:string
  }={}) => <button id={id} className={options.className ?? 'bs-item'} hidden={options.hidden}
    data-page={options.page} aria-controls={options.page}
    aria-current={options.page ? (page === options.page ? 'page' : 'false') : undefined}
    data-new-project={id==='newProject'?'':undefined}
    aria-describedby={options.description} disabled={options.enabled===false}
    onClick={()=>onAction(id)}>{label}</button>
  return <>
    <button id="backstageBack" aria-label="Back" title="Back (Esc)" onClick={()=>onAction('backstageBack')}>
      <svg className="icon" aria-hidden="true"><use href="#i-back"/></svg>
    </button>
    {item('infoItem','Query info',{page:'infoPage'})}
    {item('newProject','New project')}
    {item('openItem','Open',{page:'openPage'})}
    {item('saveProject','Save project')}
    {item('saveProjectAs','Save project as…',{hidden:!project})}
    {item('closeProject','Close project',{hidden:!project})}
    {item('newQuery','New query',{className:'bs-item bs-action-start',enabled:enabled.newQuery})}
    {item('backstageSave','Save query',{description:'fileSaveStatus',enabled:enabled.backstageSave})}
    {item('changeConnection','Close database',{hidden:project})}
    {item('optionsButton','Options',{className:'bs-item bs-last'})}
  </>
}
