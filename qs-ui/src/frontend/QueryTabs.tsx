import {type KeyboardEvent, useLayoutEffect, useRef} from 'react'
import {createRoot} from 'react-dom/client'
import {flushSync} from 'react-dom'
import {Button, Dropdown, Tabs} from 'antd'
import {CloseOutlined, DownOutlined, TableOutlined} from '@ant-design/icons'
import {SuiteTheme} from './theme'

type Tab = {key:string, name:string, dirty:boolean}
type Model = {items:Tab[], active:string|null}
type Send = (action:string,key?:string)=>void
const nameOf = (item:Tab) => item.name + (item.dirty ? ', unsaved' : '')

function Title({element}:{element:HTMLElement}) {
  const slot=useRef<HTMLSpanElement>(null)
  useLayoutEffect(()=>{
    const home=element.parentElement!
    slot.current!.append(element)
    return ()=>{ home.append(element) }
  },[element])
  return <span className="tab-title" ref={slot}/>
}

export function QueryTabs({model:{items,active},title,send}:{model:Model,title:HTMLElement,send:Send}) {
  const strip=useRef<HTMLDivElement>(null)
  const focus=useRef(false)
  useLayoutEffect(()=>{
    const current=strip.current?.querySelector<HTMLElement>('[aria-selected=true], #emptyNewQuery')
    // Reveal the whole active tab when it fits, keeping the focus target visible on narrow screens.
    strip.current?.querySelector<HTMLElement>('.tab-action.selected')?.scrollIntoView?.({block:'nearest',inline:'nearest'})
    current?.scrollIntoView?.({block:'nearest',inline:'nearest'})
    if (focus.current) {
      current?.focus()
      focus.current=false
    }
  },[active])
  function select(key:string) {
    focus.current=key!==active
    send('selectQuery',key)
  }
  function move(e:KeyboardEvent) {
    if (!(e.target instanceof HTMLElement) || e.target.role!=='tab') return
    const index=items.findIndex(item=>item.key===active)
    const next=({ArrowRight:index+1,ArrowLeft:index-1,Home:0,End:items.length-1} as Record<string,number>)[e.key]
    if (next===undefined) return
    e.preventDefault()
    e.stopPropagation()
    select(items[(next+items.length)%items.length].key)
  }
  const column=(key:string)=>3*items.findIndex(item=>item.key===key)+2
  return <div ref={strip} onKeyDownCapture={move}>
    {!active ? <div className="empty-queries">
      <Button id="emptyNewQuery" type="primary" onClick={()=>send('newQuery')}>New query</Button>
      <Button onClick={()=>send('openList')}>Open</Button>
    </div> :
    <Tabs activeKey={active} animated={false} onTabClick={select}
      items={items.map(item=>({key:item.key,label:nameOf(item)}))}
      renderTabBar={({onTabClick})=><div className="query-strip">
        <div className="query-scroll">
          {/* CSS grid places each close action next to its tab, outside the ARIA tablist. */}
          <div role="tablist" aria-label="Open queries" className="query-list">
            {items.map((item,i)=><button type="button" role="tab" key={item.key} data-node-key={item.key}
              style={{gridColumn:i*3+1}} aria-label={nameOf(item)} aria-selected={item.key===active}
              tabIndex={item.key===active?0:-1} onClick={e=>onTabClick(item.key,e)}>
              {item.key===active ? <TableOutlined/> : <span className="tab-name">{item.name}</span>}
              {item.dirty && <span aria-hidden="true" className="unsaved-mark">●</span>}
            </button>)}
          </div>
          <div className="active-title" data-node-key={active} style={{gridColumn:column(active)}}><Title element={title}/></div>
          {items.map((item,i)=><div key={item.key} data-node-key={item.key} style={{gridColumn:i*3+3}}
            className={item.key===active ? 'tab-action selected' : 'tab-action'}>
            <Button type="text" size="small" icon={<CloseOutlined/>} aria-label={'Close '+item.name}
              tabIndex={item.key===active?0:-1} onClick={()=>{
                focus.current=item.key===active
                send('closeQuery',item.key)
              }}/>
          </div>)}
        </div>
        <Dropdown trigger={['click']} menu={{
        selectedKeys:[active],items:items.map(item=>({key:item.key,label:nameOf(item)})),
        onClick:({key})=>select(key)}}>
        <Button type="text" aria-label="All open queries" icon={<DownOutlined/>}/>
        </Dropdown>
      </div>}/>
    }
  </div>
}

export function mountQueryTabs(title:HTMLElement,send:Send) {
  const host=document.createElement('div')
  host.id='queryTabs'
  title.before(host)
  const root=createRoot(host)
  let previous=''
  return {
    update(model:Model|null) {
      const signature=JSON.stringify(model)
      if (previous===signature) return
      previous=signature
      flushSync(()=>root.render(model && <SuiteTheme><QueryTabs model={model} title={title} send={send}/></SuiteTheme>))
      host.hidden=!model
      title.hidden=!!model && !model.active
    },
    dispose(){root.unmount();host.remove()}
  }
}
