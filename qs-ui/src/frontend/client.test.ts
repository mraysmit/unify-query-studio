import {expect, test} from 'vitest'
import {createEditor} from './client'

const id = '4ca47800-0750-4867-935b-634042226fed'
const start = {id, revision:0, connectionId:'db', queryId:null, name:null, draft:null, version:0, dirty:false, prompt:null, decision:null}
const ok = (data:unknown) => ({ok:true,status:200,data})
test('an uncertain checkpoint retries its original request and preserves the unfinished text',async()=>{
  const grid={design:{sources:[],columns:[],joins:[],criteria:[]},lastColumn:0}
  const pendingSql={text:'SELECT 1 WHERE  ',baseDirty:false}
  const replies=[ok(start),{ok:false,status:503,data:null},ok({...start,grid,pendingSql,revision:1,dirty:true})]
  const sent:unknown[]=[]
  let sequence=0
  const client=createEditor('db',async(_method,_path,body)=>{sent.push(body);return replies.shift()!},()=>String(++sequence))
  const request=await client.checkpoint(grid,pendingSql.text)
  expect(request.ok).toBe(false)
  if (request.ok || !request.retry) throw Error('no recovery action')
  await request.retry()
  expect(sent[1]).toEqual({id:'1',grid,pendingSql:pendingSql.text,revision:0})
  expect(sent[2]).toEqual(sent[1])
  expect(client.current()?.pendingSql).toEqual(pendingSql)
})
test('a layout or SQL checkpoint shares its revision stream with subsequent grid commands',async()=>{
  const grid={design:{sources:[],columns:[],joins:[],criteria:[]},lastColumn:0,
    title:'Imported',sqlOnly:{sql:'SELECT 1 UNION SELECT 2',reason:'Union'}}
  const replies=[ok(start),ok({...start,revision:1,dirty:true,grid}),ok({...start,revision:2,dirty:true,grid})]
  const log:unknown[]=[]
  const client=createEditor('db',async(method,path,body)=>{
    log.push([method,path,body])
    return replies.shift()!
  },()=>id)
  await Promise.all([client.checkpoint(grid),client.edit({edit:{action:'TOTALS'}})])
  expect(log[1]).toEqual(['POST','api/v1/workspaces/'+id+'/drafts',{grid,id,revision:0}])
  expect(log[2]).toMatchObject(['POST','api/v1/workspaces/'+id+'/edits',{revision:1}])
  expect(client.current()?.grid).toEqual(grid)
})
test('a fresh tab client resumes an acknowledged grid and uses the server revision on edit',async()=>{
  const design={sources:[],columns:[],joins:[],criteria:[]}
  const grid={design,lastColumn:0}
  const snapshot={...start,grid,revision:7,dirty:true}
  const log:unknown[]=[]
  const replies=[snapshot,snapshot,{...snapshot,revision:8},{...snapshot,revision:9,grid:null}]
  const client=createEditor('db',async(method,path,body)=>{
    log.push([method,path,body])
    return ok(replies.shift())
  },()=>id)
  expect(await client.resume('bad')).toBe(false)
  expect(await client.resume(id)).toBe(true)
  expect(client.current()?.grid).toEqual(grid)
  const intent={edit:{action:'TOTALS' as const}}
  expect(await client.edit(intent)).toMatchObject({ok:true,changed:false})
  expect(await client.edit(intent)).toMatchObject({ok:true,changed:true})
  expect(await client.edit(intent)).toMatchObject({ok:false,kind:'invalid'})
  expect(client.current()?.revision).toBe(8)
  expect(log[0]).toEqual(['GET','api/v1/workspaces/'+id,undefined])
  expect(log[1]).toEqual(['POST','api/v1/workspaces/'+id+'/edits',{...intent,id,revision:7}])
})

test('the first grid command opens a workspace and retries an interrupted edit with the same id',async()=>{
  const grid={design:{sources:[],columns:[],joins:[],criteria:[]},lastColumn:0}
  const sent:unknown[]=[]
  const replies=[ok(start),{ok:false,status:0,data:null},ok({...start,grid,revision:1,dirty:true})]
  const client=createEditor('db',async(_method,_path,body)=>{sent.push(body);return replies.shift()!},()=>id)
  expect(await client.edit({seed:grid.design,edit:{action:'TOTALS'}})).toMatchObject({ok:true,changed:true})
  expect(sent[1]).toEqual(sent[2])
  const unavailable=createEditor('db',async()=>({ok:false,status:403,data:{message:'Denied'}}),()=>id)
  expect(await unavailable.edit({edit:{action:'TOTALS'}})).toMatchObject({ok:false,status:403})
})

test('the generated command contract carries revisions and server decisions',async()=>{
  const log:unknown[]=[]
  const replies = [start,{...start,revision:1,prompt:'NAME',decision:id},{...start,revision:2}]
  const client = createEditor('db',async(method,path,body)=>{
    log.push([method,path,body])
    return ok(replies.shift())
  },()=>id)
  expect((await client.send({action:'SAVE'})).data).toMatchObject({prompt:'NAME'})
  await client.send({action:'CANCEL'})
  expect(log).toEqual([
    ['POST','api/v1/workspaces',{connectionId:'db'}],
    ['POST','api/v1/workspaces/'+id+'/commands',{action:'SAVE',revision:0,id,decision:null}],
    ['POST','api/v1/workspaces/'+id+'/commands',{action:'CANCEL',revision:1,id,decision:id}]
  ])
})
test('reconcile an interrupted command by replaying the same body, then reject an invalid response',async()=>{
  const sent:unknown[]=[]
  const responses=[ok(start),{ok:false,status:0,data:null},ok({...start,revision:1}),ok({revision:20})]
  const client=createEditor('db',async(_method,_url,body)=>{
    sent.push(body)
    return responses.shift()!
  },()=>id)
  expect((await client.send({action:'NEW'})).ok).toBe(true)
  expect(sent[1]).toEqual(sent[2])
  expect((await client.send({action:'EDIT',draft:{sql:'select 1'}})).kind).toBe('invalid')
})
test('a declined start or a wrong workspace cannot advance the local view',async()=>{
  const responses=[{ok:false,status:403,data:{message:'denied'}},ok({...start,connectionId:'another'}),ok(start),
    {ok:false,status:409,data:{code:'CONFLICT',requestId:id,message:'stale'}},ok({...start,revision:1,id:'a1a34e37-a9cd-4d4d-9a17-e664119f6bbf'})]
  const client=createEditor('db',async()=>responses.shift()!,()=>id)
  expect((await client.send({action:'NEW'})).status).toBe(403)
  expect((await client.send({action:'NEW'})).kind).toBe('invalid')
  expect((await client.send({action:'NEW'})).status).toBe(409)
  expect((await client.send({action:'NEW'})).kind).toBe('invalid')
})

test('a saved query can reopen with a missing table and no column details',async()=>{
  const drift=[{table:['orders'],column:null,problem:'TABLE_MISSING',savedType:null,currentType:null}]
  const replies=[ok(start),ok({...start,revision:1,drift})]
  const client=createEditor('db',async()=>replies.shift()!,()=>id)
  expect(await client.send({action:'OPEN',queryId:id})).toMatchObject({ok:true,data:{drift}})
})

test('resuming accepts only the same workspace and connection at this revision or later',async()=>{
  const replies=[start,{...start,revision:1},start,{...start,revision:2,connectionId:'other'},
    {...start,revision:2,prompt:'NAME',decision:id}]
  const client=createEditor('db',async()=>ok(replies.shift()),()=>id)
  expect(await client.resume()).toBe(false)
  await client.send({action:'NEW'})
  expect(await client.resume()).toBe(false)
  expect(await client.resume()).toBe(false)
  expect(await client.resume()).toBe(true)
  expect(client.prompt()).toBe('NAME')
})

test('only temporary resume failures offer another reload',async()=>{
  for (const status of [0,403,404,503]) {
    const client=createEditor('db',async()=>({ok:false,status,data:null}),()=>id)
    let retry=false
    expect(await client.resume(id,()=>{retry=true})).toBe(false)
    expect(retry).toBe(status===0 || status===503)
  }
})

test('a transport failure without an API response still gives the user a message',async()=>{
  const client=createEditor('db',async()=>({ok:false,status:0,data:null}),()=>id)
  expect(await client.send({action:'NEW'})).toMatchObject({ok:false,data:{message:'The workspace could not be updated.'}})
})

test('a workspace source edit retains its returned card metadata',async()=>{
  const added={alias:'C',fields:[{name:'city',type:'VARCHAR',key:false,nullable:true}]}
  const grid={design:{sources:[{alias:'C',table:['Customers']}],columns:[],joins:[],criteria:[]},lastColumn:0,added}
  const replies=[ok(start),ok({...start,revision:1,dirty:true,grid})]
  const client=createEditor('db',async()=>replies.shift()!,()=>id)
  await client.edit({edit:{action:'ADD_SOURCE',add:{table:['Customers']}}})
  expect(client.current()?.grid?.added).toEqual(added)
})
