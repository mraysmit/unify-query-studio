import {z} from 'zod'
import type {components} from '../../target/generated/api'

type Command = components['schemas']['Command']
type View = components['schemas']['View']
type Request = (method:string, path:string, body:unknown) => Promise<{ok:boolean,status:number,data:unknown,kind?:string}>
type Result =
  | {ok:true,status:number,data:View,kind?:string}
  | {ok:false,status:number,data:{message:string,current?:unknown},kind?:string}

const id = z.uuid()
const integer = z.number().int().nonnegative()
const draft = z.object({sql:z.string(),description:z.string().nullish(),layout:z.record(z.string(),z.unknown()).nullish()})
const snapshot: z.ZodType<View> = z.object({
  id, revision:integer, connectionId:z.string(), version:integer, queryId:id.nullable(),
  dirty:z.boolean(), name:z.string().nullable(), draft:draft.nullable(),
  drift:z.array(z.object({table:z.array(z.string()), column:z.string().nullable(), problem:z.string(),
    savedType:z.string().nullish(), currentType:z.string().nullish()})).optional(),
  prompt:z.enum(['NAME','UNSAVED']).nullable(),decision:id.nullable()
})
const failure: z.ZodType<components['schemas']['Failure']> = z.object({
  code:z.string(),message:z.string(),requestId:id,current:z.record(z.string(),z.unknown()).nullish()
})

/** Keep only the most recent server view in memory. An interrupted command retains its ID. */
export function createEditor(connectionId:string, request:Request, uuid:()=>string) {
  const root = 'api/v1/workspaces'
  let view: View | undefined
  const invalid:Result = {ok:false,status:0,kind:'invalid',data:{message:'The editor response could not be verified.'}}

  async function post(path:string, body:unknown, revision:number):Promise<Result> {
    let response = await request('POST',path,body)
    // The existing scoped write receipt resolves a lost SAVE. Other operations can replay verbatim.
    if (response.status === 0 && path !== root && (body as Command).action !== 'SAVE') response = await request('POST',path,body)
    if (!response.ok) {
      const parsed = failure.safeParse(response.data)
      const message = z.object({message:z.string()}).safeParse(response.data)
      return {...response,ok:false,data:parsed.data ?? message.data ?? {message:'The workspace could not be updated.'}}
    }
    const value = snapshot.safeParse(response.data).data
    if (!value || value.connectionId !== connectionId || value.revision !== revision
        || (view && (view.id !== value.id || view.revision + 1 !== revision))) return invalid
    view = value
    return {ok:true,status:response.status,data:value}
  }

  async function send(intent: Omit<Command,'id'|'revision'|'decision'>, key = uuid()):Promise<Result> {
    if (!view) {
      const initial = await post(root,{connectionId},0)
      if (!initial.ok) return initial
      view = initial.data
    }
    const body: Command = {...intent,id:key,revision:view.revision,decision:view.decision}
    return post(root+'/'+view.id+'/commands',body,view.revision+1)
  }
  async function resume() {
    if (!view) return false
    const result = await request('GET',root+'/'+view.id,undefined)
    const current = result.ok && snapshot.safeParse(result.data).data
    if (!current || current.id !== view.id || current.connectionId !== connectionId || current.revision < view.revision) return false
    view = current
    return true
  }
  return {send,resume, prompt:()=>view?.prompt}
}
