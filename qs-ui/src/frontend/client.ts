import {z} from 'zod'
import {designSchema, addedCard, checkDesigner} from './designer'
import type {components} from '../../target/generated/api'

type WorkspaceEdit = components['schemas']['WorkspaceEdit']
type Checkpoint = components['schemas']['Checkpoint']
type Command = components['schemas']['Command']
type View = components['schemas']['Editor']
type EditorRun = components['schemas']['EditorRun']
type Response = {ok:boolean,status:number,data:unknown,kind?:string}
type Request = (method:string, path:string, body:unknown) => Promise<Response>
type GridResult = (Result & {changed?:boolean,retry?:()=>Promise<GridResult>})
type Result =
  | {ok:true,status:number,data:View,kind?:string}
  | {ok:false,status:number,data:{message:string,current?:unknown},kind?:string}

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
const workspaceId = z.object({id,connectionId:z.string()})
const opened = z.object({workspace:z.object({id}),editor:snapshot})
/** Only what the page uses. A proxy in front of the server may answer with less. */
const failure = z.object({message:z.string(),retryable:z.boolean().optional(),
  current:z.object({id,version:integer,author:z.string()}).nullish()})
const mayRecover = (response:Response) =>
  response.status === 0 || (failure.safeParse(response.data).data?.retryable ?? response.status >= 500)

/**
 * One open query. Keep only the most recent server view in memory. An interrupted command retains its ID.
 * The page has no tabs yet, so each query gets a workspace of its own when it is first changed.
 */
export function createEditor(connectionId:string, request:Request, uuid:()=>string) {
  const root = 'api/v1/workspaces'
  let workspace: string | undefined, opening: string | undefined, view: View | undefined
  const invalid:Result = {ok:false,status:0,kind:'invalid',data:{message:'The editor response could not be verified.'}}

  function refused(response:Response):Result {
    return {...response,ok:false,data:failure.safeParse(response.data).data ?? {message:'The workspace could not be updated.'}}
  }

  async function open():Promise<Result> {
    if (!workspace) {
      const response = await request('POST',root,{connectionId})
      if (!response.ok) return refused(response)
      const started = workspaceId.safeParse(response.data).data
      if (started?.connectionId !== connectionId) return invalid
      workspace = started.id
    }
    // The same command until it is answered, so that the workspace never gets a second query.
    const path = root+'/'+workspace+'/editors', body = {id:opening ??= uuid(),revision:0}
    let response = await request('POST',path,body)
    if (response.status === 0) response = await request('POST',path,body)
    if (!response.ok) return refused(response)
    const value = opened.safeParse(response.data).data
    if (value?.workspace.id !== workspace || value.editor.connectionId !== connectionId) return invalid
    view = value.editor
    return {ok:true,status:response.status,data:view}
  }

  async function post(editor:View, operation:string, body:unknown, revision:number, grid=false):Promise<Result> {
    const path = root+'/'+workspace+'/editors/'+editor.id+'/'+operation
    let response = await request('POST',path,body)
    // The existing scoped write receipt resolves a lost SAVE. Other operations can replay verbatim.
    if (response.status === 0 && (body as Command).action !== 'SAVE') response = await request('POST',path,body)
    if (!response.ok) return refused(response)
    const value = snapshot.safeParse(response.data).data
    if (!value || value.connectionId !== connectionId || editor.id !== value.id || editor.revision + 1 !== revision) return invalid
    if (grid && value.revision === revision - 1) return {ok:true,status:response.status,data:value}
    if (value.revision !== revision || (grid && !value.grid)) return invalid
    view = value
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
  function writeGrid(intent: Omit<WorkspaceEdit,'id'|'revision'> | Omit<Checkpoint,'id'|'revision'>) {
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
      const body:WorkspaceEdit | Checkpoint = {...intent,id:key,revision}
      const result = await post(previous,'grid' in intent ? 'drafts' : 'edits',body,revision+1,true)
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
    const result = await request('GET',root+'/'+owner+'/editors/'+editor,undefined)
    if (mayRecover(result)) retryable?.()
    const current = result.ok && snapshot.safeParse(result.data).data
    if (!current || current.id !== editor || current.connectionId !== connectionId || (view && current.revision < view.revision)) return false
    workspace = owner
    view = current
    return true
  }
  // Save and grid updates consume revisions from the same stream.
  let tail:Promise<unknown> = Promise.resolve()
  function queue<T>(operation:()=>Promise<T>):Promise<T> {
    const pending = tail.then(operation,operation)
    tail = pending
    return pending
  }
  /** Runs the query as it is after the changes already queued. Later ones do not wait for its rows. */
  async function run(intent:Omit<EditorRun,'revision'>) {
    const ready = await queue(async():Promise<Result> => view ? {ok:true,status:200,data:view} : open())
    if (!ready.ok) return ready
    const {id:editor,revision} = ready.data
    return checkDesigner('runs',await request('POST',root+'/'+workspace+'/editors/'+editor+'/runs',{...intent,revision}))
  }
  return {run,send:(...args:Parameters<typeof send>)=>queue(()=>send(...args)),
    edit:(intent:Omit<WorkspaceEdit,'id'|'revision'>)=>queue(()=>writeGrid(intent)),
    checkpoint:(grid:Checkpoint['grid'], pendingSql?:string)=>queue(()=>writeGrid({grid,pendingSql})),
    resume, token, current:()=>view, prompt:()=>view?.prompt}
}
