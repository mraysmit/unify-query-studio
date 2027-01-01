import {createStore} from 'zustand/vanilla'
import {z} from 'zod'
import type {components} from '../../target/generated/api'

type Api = components['schemas']
type Workspace = Api['Workspace']
type Editor = Api['Editor']
type Close = Api['WorkspaceCommand']
export type OpenQuery = Omit<Api['OpenEditor'],'id'|'revision'>
type Response = {ok:boolean,status:number,data:unknown,kind?:string}
export type Request = (method:string,path:string,body:unknown)=>Promise<Response>
export type Result<T> =
  | {ok:true,status:number,data:T,kind?:string}
  | {ok:false,status:number,data:{message:string,current?:unknown},kind?:string}

export const root = 'api/v1/workspaces'
const id = z.uuid()
const revision = z.number().int().nonnegative()
const summary = z.object({id,revision,name:z.string().nullable(),queryId:id.nullable(),dirty:z.boolean()})
const workspace:z.ZodType<Workspace> = z.object({
  id,revision,connectionId:z.string(),project:id.nullable(),editors:z.array(summary)
})
const closed:z.ZodType<Api['Closed']> = z.object({workspace,unsaved:z.array(summary)})
const invalid = {ok:false,status:0,kind:'invalid',data:{message:'The workspace response could not be verified.'}} as const

export const failure = z.object({message:z.string(),retryable:z.boolean().optional(),
  current:z.object({id,version:revision,author:z.string()}).nullish()})
export function refused(response:Response) {
  return {...response,ok:false as const,data:failure.safeParse(response.data).data ?? {message:'The workspace could not be updated.'}}
}

/** Serialize workspace changes, leaving each editor free to edit and run on its own revision. */
export function workspaceClient(connectionId:string,request:Request,uuid:()=>string,snapshot:z.ZodType<Editor>,project:string|null) {
  const opened = z.object({workspace,editor:snapshot})
  const store = createStore<Workspace|undefined>(()=>undefined)
  const current = store.getState
  let tail:Promise<unknown> = Promise.resolve()
  function queue<T>(operation:()=>Promise<T>) {
    const pending = tail.then(operation,operation)
    tail = pending
    return pending
  }
  function matches(value:Workspace, owner:string) {
    const active=current()
    return value.id===owner && value.connectionId===connectionId && value.project===project
      && (!active || active.id===owner && value.revision>=active.revision)
  }
  function accept(value:Workspace) {
    // A response to a workspace command may arrive after an edit on a different request.
    const previous=new Map(current()?.editors.map(e=>[e.id,e]))
    const editors=value.editors.map(e=>{
      const known=previous.get(e.id)
      return known && known.revision>e.revision ? known : e
    })
    const next={...value,editors}
    store.setState(next,true)
    return next
  }
  function edited(owner:string|undefined,editor:Editor) {
    const active=current()
    if (!active || active.id!==owner) return
    const editors=active.editors.map(e=>e.id!==editor.id || e.revision>editor.revision ? e : {
      id:editor.id,revision:editor.revision,name:editor.name ?? editor.grid?.title ?? null,
      dirty:editor.dirty,queryId:editor.queryId
    })
    store.setState({...active,editors},true)
  }
  async function post(path:string,body:Api['OpenEditor']|Close) {
    const result=await request('POST',path,body)
    return result.status===0 ? request('POST',path,body) : result
  }
  function restore(owner:string):Promise<Result<Workspace>> {
    return queue(async()=>{
      if (!id.safeParse(owner).success) return invalid
      const response=await request('GET',root+'/'+owner,undefined)
      if (!response.ok) return refused(response)
      const value=workspace.safeParse(response.data).data
      if (!value || !matches(value,owner)) return invalid
      return {ok:true,status:response.status,data:accept(value)} as const
    })
  }
  function open(key:string,query:OpenQuery):Promise<Result<Api['Opened']>> {
    return queue(async()=>{
      let active=current()
      if (!active) {
        const start=await request('POST',root,{connectionId})
        if (!start.ok) return refused(start)
        active=workspace.safeParse(start.data).data
        if (!active || !matches(active,active.id)) return invalid
        accept(active)
      }
      const result=await post(root+'/'+active.id+'/editors',{...query,id:key,revision:active.revision})
      if (!result.ok) return refused(result)
      const value=opened.safeParse(result.data).data
      if (!value || !matches(value.workspace,active.id) || value.editor.connectionId!==connectionId
          || !value.workspace.editors.some(e=>e.id===value.editor.id && e.revision===value.editor.revision)
          || query.queryId && query.queryId!==value.editor.queryId) return invalid
      return {ok:true,status:result.status,data:{workspace:accept(value.workspace),editor:value.editor}} as const
    })
  }
  function close(editors:Close['editors']):Promise<Result<Api['Closed']>> {
    return queue(async()=>{
      const active=current()
      if (!active || !editors.length) return invalid
      const result=await post(root+'/'+active.id+'/commands',{action:'CLOSE',editors,id:uuid(),revision:active.revision})
      if (!result.ok) return refused(result)
      const value=closed.safeParse(result.data).data
      if (!value || !matches(value.workspace,active.id)) return invalid
      // Close is atomic. A prompt must leave the requested editors open, a success closes all of them.
      const requested=new Set(editors.map(e=>e.id))
      const remaining=new Set(value.workspace.editors.map(e=>e.id))
      if (value.unsaved.some(e=>!requested.has(e.id))
          || editors.some(e=>remaining.has(e.id)!==(value.unsaved.length>0))) return invalid
      return {ok:true,status:result.status,data:{workspace:accept(value.workspace),unsaved:value.unsaved}} as const
    })
  }
  return {current,open,restore,close,edited,subscribe:store.subscribe}
}
