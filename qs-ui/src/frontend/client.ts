import {z} from 'zod'
import {designSchema, addedCard, checkDesigner} from './designer'
import {workspaceClient, failure, refused, root, type OpenQuery, type Request, type Result as Reply} from './workspace'
import type {components} from '../../target/generated/api'

type WorkspaceEdit = components['schemas']['WorkspaceEdit']
type Command = components['schemas']['Command']
type View = components['schemas']['Editor']
type EditorRun = components['schemas']['EditorRun']
type Response = {ok:boolean,status:number,data:unknown,kind?:string}
type GridResult = (Result & {changed?:boolean,retry?:()=>Promise<GridResult>})
type Result = Reply<View>

const id = z.uuid()
const integer = z.number().int().nonnegative()
const draft = z.object({sql:z.string(),description:z.string().nullish(),layout:z.record(z.string(),z.unknown()).nullish()})
const snapshot: z.ZodType<View> = z.object({
  id, revision:integer, connectionId:z.string(), version:integer, queryId:id.nullable(),
  dirty:z.boolean(), name:z.string().nullable(), draft:draft.nullable(),
  pendingSql:z.object({text:z.string(),baseDirty:z.boolean()}).nullish(),
  grid:z.object({added:addedCard,design:designSchema,lastColumn:integer,layout:z.record(z.string(),z.unknown()).nullish(),
    description:z.string().nullish(),title:z.string().nullish(),
    sqlOnly:z.object({sql:z.string().min(1),reason:z.string().nullish()}).nullish()}).nullish(),
  drift:z.array(z.object({table:z.array(z.string()), column:z.string().nullable(), problem:z.string(),
    savedType:z.string().nullish(), currentType:z.string().nullish()})).optional(),
  prompt:z.enum(['NAME','UNSAVED']).nullable(),decision:id.nullable()
})
export function createWorkspaceClient(connectionId:string,request:Request,uuid:()=>string,project:string|null=null) {
  return workspaceClient(connectionId,request,uuid,snapshot,project)
}
const mayRecover = (response:Response) =>
  response.status === 0 || (failure.safeParse(response.data).data?.retryable ?? response.status >= 500)

/**
 * One open query. Keep only the most recent server view in memory. An interrupted command retains its ID.
 * Editors sharing a workspace have independent command queues.
 */
export function createEditor(connectionId:string, request:Request, uuid:()=>string, outputAllFields=false,
                             group=createWorkspaceClient(connectionId,request,uuid), query:OpenQuery={}) {
  let workspace: string | undefined, opening: string | undefined, view: View | undefined
  const invalid:Result = {ok:false,status:0,kind:'invalid',data:{message:'The editor response could not be verified.'}}

  async function open():Promise<Result> {
    const response=await group.open(opening ??= uuid(),{...query,...(outputAllFields && {outputAllFields})})
    if (!response.ok) return response
    workspace=response.data.workspace.id
    view=response.data.editor
    return {ok:true,status:response.status,data:view}
  }

  async function post(editor:View, operation:string, body:Command | WorkspaceEdit, revision:number, grid=false):Promise<Result> {
    const path = root+'/'+workspace+'/editors/'+editor.id+'/'+operation
    let response = await request('POST',path,body)
    // The existing scoped write receipt resolves a lost save. Other operations can replay verbatim.
    const saving = 'action' in body && (body.action === 'SAVE' || body.action === 'SAVE_AS')
    if (response.status === 0 && !saving) response = await request('POST',path,body)
    if (!response.ok) return refused(response)
    const value = snapshot.safeParse(response.data).data
    if (!value || value.connectionId !== connectionId || editor.id !== value.id || editor.revision + 1 !== revision) return invalid
    if (grid && value.revision === revision - 1) return {ok:true,status:response.status,data:value}
    if (value.revision !== revision || (grid && !value.grid)) return invalid
    view = value
    group.edited(workspace,value)
    return {ok:true,status:response.status,data:value}
  }

  async function send(intent: Omit<Command,'id'|'revision'|'decision'>, key = uuid()):Promise<Result> {
    if (!view) {
      const initial = await open()
      if (!initial.ok) return initial
      view = initial.data
    }
    const body: Command = {...intent,id:key,revision:view.revision,decision:view.decision}
    return post(view,'commands',body,view.revision+1)
  }
  function writeGrid(intent: Omit<WorkspaceEdit,'id'|'revision'>) {
    // A timeout can follow commit. Retry the same mutation against its original revision.
    const key = uuid()
    let previous:View | undefined
    const failed = (result:Result):GridResult => mayRecover(result) ? {...result,retry:()=>queue(attempt)} : result
    async function attempt():Promise<GridResult> {
      if (!view) {
        const initial = await open()
        if (!initial.ok) return failed(initial)
        view = initial.data
      }
      previous ??= view
      const revision = previous.revision
      const result = await post(previous,'edits',{...intent,id:key,revision},revision+1,true)
      return result.ok ? {...result,changed:result.data.revision !== revision} : failed(result)
    }
    return attempt()
  }
  /** Where to find this query after a reload. */
  const token = () => view && workspace+'/'+view.id
  async function resume(place = token(), retryable?:()=>void) {
    // Before Flyway V9 a page kept one ID. The upgrade gave the query's workspace that ID too.
    const [owner,editor = owner] = place?.split('/') ?? []
    if (!id.safeParse(owner).success || !id.safeParse(editor).success || (view && place !== token())) return false
    const active = group.current()
    if (active && (active.id !== owner || !active.editors.some(e=>e.id===editor))) return false
    const result = await request('GET',root+'/'+owner+'/editors/'+editor,undefined)
    if (mayRecover(result)) retryable?.()
    const current = result.ok && snapshot.safeParse(result.data).data
    if (!current || current.id !== editor || current.connectionId !== connectionId || (view && current.revision < view.revision)) return false
    workspace = owner
    view = current
    group.edited(owner,current)
    return true
  }
  // Save and grid updates consume revisions from the same stream.
  let tail:Promise<unknown> = Promise.resolve()
  function queue<T>(operation:()=>Promise<T>):Promise<T> {
    const pending = tail.then(operation,operation)
    tail = pending
    return pending
  }
  function ensure() {
    return queue(async():Promise<Result> => view ? {ok:true,status:200,data:view} : open())
  }
  /** Runs the query as it is after the changes already queued. Later ones do not wait for its rows. */
  async function run(intent:Omit<EditorRun,'revision'>) {
    const ready = await ensure()
    if (!ready.ok) return ready
    const {id:editor,revision} = ready.data
    return checkDesigner('runs',await request('POST',root+'/'+workspace+'/editors/'+editor+'/runs',{...intent,revision}))
  }
  return {run,send:(...args:Parameters<typeof send>)=>queue(()=>send(...args)),
    edit:(intent:Omit<WorkspaceEdit,'id'|'revision'>)=>queue(()=>writeGrid(intent)),
    resume, token, ensure, current:()=>view, prompt:()=>view?.prompt}
}
