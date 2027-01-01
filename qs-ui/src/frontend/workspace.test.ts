import {expect, test} from 'vitest'
import {createEditor, createWorkspaceClient} from './client'

const id='35015945-5dfc-44ed-85f5-62556e388d31'
const a='0c656a13-5155-4f23-a940-8af936862d36'
const b='59dc27f1-28e3-48e3-9266-f311eaa565ba'
const saved='0972ea85-fefa-4947-a08a-11a7d684af43'
const one={id:a,revision:0,name:null,queryId:null,dirty:false}
const two={...one,id:b,name:'Seattle',queryId:saved}
const workspace={id,revision:0,connectionId:'db',project:null,editors:[]}
const first={...workspace,revision:1,editors:[one]}
const both={...workspace,revision:2,editors:[one,two]}
const editor={...one,version:0,connectionId:'db',draft:null,prompt:null,decision:null}
const other={...editor,...two,version:1}
const ok=(data:unknown)=>({ok:true,status:200,data})
const lost={ok:false,status:0,data:null}
const root='api/v1/workspaces/'+id
const uuid=()=>crypto.randomUUID()

test('opening two queries shares a workspace and each editor advances independently',async()=>{
  const requests:unknown[]=[]
  const replies=[ok(workspace),ok({workspace:first,editor}),lost,ok({workspace:both,editor:other}),
    ok({...editor,revision:1,dirty:true}),ok({...other,revision:1,name:'Cities'})]
  const request=async(method:string,path:string,body:unknown)=>{
    requests.push({method,path,body})
    return replies.shift()!
  }
  const group=createWorkspaceClient('db',request,uuid)
  const left=createEditor('db',request,uuid,false,group)
  const right=createEditor('db',request,uuid,false,group,{queryId:saved})
  await Promise.all([left.ensure(),right.ensure()])
  expect(left.token()).toBe(id+'/'+a)
  expect(right.token()).toBe(id+'/'+b)
  expect(requests[2]).toMatchObject({path:root+'/editors',body:{revision:1,queryId:saved}})
  expect(requests[3]).toEqual(requests[2])
  await left.send({action:'NEW'})
  await right.send({action:'RENAMED'})
  expect(group.current()).toEqual({...both,editors:[
    {...one,revision:1,dirty:true},{...two,revision:1,name:'Cities'}]})
  expect(left.current()?.name).toBeNull()
  expect(requests[4]).toMatchObject({path:root+'/editors/'+a+'/commands',body:{revision:0}})
  expect(requests[5]).toMatchObject({path:root+'/editors/'+b+'/commands',body:{revision:0}})
})

test('reload reads summaries first and a refused Close All keeps every editor',async()=>{
  const pending={...one,dirty:true,revision:4}
  const current={...both,editors:[pending,two]}
  const replies=[ok(current),ok({workspace:current,unsaved:[pending]}),lost,
    ok({workspace:{...workspace,revision:3},unsaved:[]})]
  const sent:unknown[]=[]
  const group=createWorkspaceClient('db',async(method,path,body)=>{
    sent.push([method,path,body])
    return replies.shift()!
  },uuid)
  const changes:number[]=[]
  const unsubscribe=group.subscribe(()=>changes.push(group.current()!.editors.length))
  expect(await group.restore(id)).toMatchObject({ok:true,data:current})
  const editors=[{id:a,revision:4},{id:b,revision:0}]
  expect(await group.close(editors)).toMatchObject({ok:true,data:{unsaved:[pending]}})
  expect(group.current()).toEqual(current)
  expect(sent[0]).toEqual(['GET',root,undefined])
  expect(sent[1]).toMatchObject(['POST',root+'/commands',{revision:2,editors,action:'CLOSE'}])
  const confirmed=[{...editors[0],discard:true},editors[1]]
  expect(await group.close(confirmed)).toMatchObject({ok:true,data:{unsaved:[]}})
  expect(sent[2]).toEqual(sent[3])
  expect(sent[2]).toMatchObject(['POST',root+'/commands',{editors:confirmed}])
  expect(group.current()?.editors).toEqual([])
  unsubscribe()
  expect(changes).toEqual([2,2,0])
})

test('wrong database, project, workspace, stale revision and malformed replies cannot replace an active list',async()=>{
  const denied={ok:false,status:403,data:{message:'Denied'}}
  const replies=[denied,ok(both),ok({...both,id:a}),ok({...both,connectionId:'other'}),
    ok({...both,project:b}),ok(first),ok({}),denied,ok({workspace:first,unsaved:[]})]
  const group=createWorkspaceClient('db',async()=>replies.shift()!,uuid)
  expect((await group.restore('invalid')).ok).toBe(false)
  expect((await group.close([])).ok).toBe(false)
  expect(await group.restore(id)).toMatchObject(denied)
  expect((await group.restore(id)).ok).toBe(true)
  for(let i=0;i<5;i++) expect((await group.restore(id)).kind).toBe('invalid')
  expect(await group.close([{id:a,revision:0}])).toMatchObject(denied)
  expect((await group.close([{id:a,revision:0}])).kind).toBe('invalid')
  expect(group.current()).toEqual(both)
})

test('a late workspace list cannot undo a newer edit or a title in the selected tab',async()=>{
  const current={...editor,revision:2,dirty:true,grid:{design:{sources:[],columns:[],joins:[],criteria:[]},
    title:'Unsaved SQL',lastColumn:0}}
  const replies=[ok(first),ok(current),ok(both)]
  const request=async()=>replies.shift()!
  const group=createWorkspaceClient('db',request,uuid)
  await group.restore(id)
  const tab=createEditor('db',request,uuid,false,group)
  expect(await tab.resume(id+'/'+a)).toBe(true)
  expect(await group.restore(id)).toMatchObject({data:{editors:[{id:a,revision:2,name:'Unsaved SQL',dirty:true},two]}})
  expect(group.current()?.editors[0]).toEqual({...one,revision:2,name:'Unsaved SQL',dirty:true})
})

test('a query from another workspace cannot be resumed in a shared client',async()=>{
  const replies=[ok(first),ok(editor)]
  const request=async()=>replies.shift()!
  const group=createWorkspaceClient('db',request,uuid)
  await group.restore(id)
  const tab=createEditor('db',request,uuid,false,group)
  expect(await tab.resume(b+'/'+a)).toBe(false)
  expect(tab.token()).toBeUndefined()
  expect(replies).toHaveLength(1)
})

test('a partial close or an unrelated unsaved query cannot remove editors from the list',async()=>{
  const replies=[ok(both),ok({workspace:both,unsaved:[two]}),
    ok({workspace:{...first,revision:3},unsaved:[one]}),ok({workspace:both,unsaved:[]})]
  const group=createWorkspaceClient('db',async()=>replies.shift()!,uuid)
  await group.restore(id)
  const left={id:a,revision:0}
  const all=[left,{id:b,revision:0}]
  expect((await group.close([left])).kind).toBe('invalid')
  expect((await group.close(all)).kind).toBe('invalid')
  expect((await group.close(all)).kind).toBe('invalid')
  expect(group.current()).toEqual(both)
})
