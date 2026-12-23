import {expect, test} from 'vitest'
import {createEditor} from './client'

const id = '4ca47800-0750-4867-935b-634042226fed'
const start = {id, revision:0, connectionId:'db', queryId:null, name:null, draft:null, version:0, dirty:false, prompt:null, decision:null}
const ok = (data:unknown) => ({ok:true,status:200,data})
const place = 'c0a80101-7d7c-4f0e-8a51-2f3f5f0b7a01'
const workspace = {id:place,revision:0,connectionId:'db',project:null,editors:[]}
const summary = {id,revision:0,name:null,queryId:null,dirty:false}
/** The two answers before the first command: a workspace, then an empty query in it. */
const opening = () => [ok(workspace),ok({workspace:{...workspace,revision:1,editors:[summary]},editor:start})]
const root = 'api/v1/workspaces', editor = root+'/'+place+'/editors/'+id
test('an uncertain write retries its original request and preserves the unfinished text',async()=>{
  const grid={design:{sources:[],columns:[],joins:[],criteria:[]},lastColumn:0}
  const pendingSql={text:'SELECT 1 WHERE  ',baseDirty:false}
  const replies=[...opening(),{ok:false,status:503,data:null},ok({...start,grid,pendingSql,revision:1,dirty:true})]
  const sent:unknown[]=[]
  let sequence=0
  const client=createEditor('db',async(_method,_path,body)=>{sent.push(body);return replies.shift()!},()=>String(++sequence))
  const request=await client.edit({pendingSql:pendingSql.text,title:'Work'})
  expect(request.ok).toBe(false)
  if (request.ok || !request.retry) throw Error('no recovery action')
  await request.retry()
  expect(sent[2]).toEqual({id:'1',title:'Work',pendingSql:pendingSql.text,revision:0})
  expect(sent[3]).toEqual(sent[2])
  expect(client.current()?.pendingSql).toEqual(pendingSql)
})
test('applied SQL shares its revision stream with subsequent grid commands',async()=>{
  const grid={design:{sources:[],columns:[],joins:[],criteria:[]},lastColumn:0,
    title:'Imported',sqlOnly:{sql:'SELECT 1 UNION SELECT 2',reason:'Union'}}
  const replies=[...opening(),ok({...start,revision:1,dirty:true,grid}),ok({...start,revision:2,dirty:true,grid})]
  const log:unknown[]=[]
  const client=createEditor('db',async(method,path,body)=>{
    log.push([method,path,body])
    return replies.shift()!
  },()=>id)
  await Promise.all([client.edit({sql:grid.sqlOnly.sql,title:'Imported'}),client.edit({edit:{action:'TOTALS'}})])
  expect(log[2]).toEqual(['POST',editor+'/edits',{sql:grid.sqlOnly.sql,title:'Imported',id,revision:0}])
  expect(log[3]).toMatchObject(['POST',editor+'/edits',{revision:1}])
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
  for (const bad of ['bad','bad/'+id,place+'/bad']) expect(await client.resume(bad)).toBe(false)
  expect(client.token()).toBeUndefined()
  expect(await client.resume(place+'/'+id)).toBe(true)
  expect(client.token()).toBe(place+'/'+id)
  expect(client.current()?.grid).toEqual(grid)
  const intent={edit:{action:'TOTALS' as const}}
  expect(await client.edit(intent)).toMatchObject({ok:true,changed:false})
  expect(await client.edit(intent)).toMatchObject({ok:true,changed:true})
  expect(await client.edit(intent)).toMatchObject({ok:false,kind:'invalid'})
  expect(client.current()?.revision).toBe(8)
  expect(log[0]).toEqual(['GET',editor,undefined])
  expect(log[1]).toEqual(['POST',editor+'/edits',{...intent,id,revision:7}])
})
test('a tab open since before the upgrade finds its query in the workspace the upgrade gave the same ID',async()=>{
  const log:unknown[]=[]
  const client=createEditor('db',async(_method,path)=>{log.push(path);return ok(start)},()=>id)
  expect(await client.resume(id)).toBe(true)
  expect(log).toEqual([root+'/'+id+'/editors/'+id])
})

test('the first grid command opens a workspace and retries an interrupted edit with the same id',async()=>{
  const grid={design:{sources:[],columns:[],joins:[],criteria:[]},lastColumn:0}
  const sent:unknown[]=[]
  const replies=[...opening(),{ok:false,status:0,data:null},ok({...start,grid,revision:1,dirty:true})]
  const client=createEditor('db',async(_method,_path,body)=>{sent.push(body);return replies.shift()!},()=>id)
  expect(await client.edit({edit:{action:'TOTALS'}})).toMatchObject({ok:true,changed:true})
  expect(sent[2]).toEqual(sent[3])
  const unavailable=createEditor('db',async()=>({ok:false,status:403,data:{message:'Denied'}}),()=>id)
  expect(await unavailable.edit({edit:{action:'TOTALS'}})).toMatchObject({ok:false,status:403})
})

test('the generated command contract carries revisions and server decisions',async()=>{
  const log:unknown[]=[]
  const replies = [...opening(),ok({...start,revision:1,prompt:'NAME',decision:id}),ok({...start,revision:2})]
  const client = createEditor('db',async(method,path,body)=>{
    log.push([method,path,body])
    return replies.shift()!
  },()=>id)
  expect((await client.send({action:'SAVE'})).data).toMatchObject({prompt:'NAME'})
  await client.send({action:'CANCEL'})
  expect(log).toEqual([
    ['POST',root,{connectionId:'db'}],
    ['POST',root+'/'+place+'/editors',{id,revision:0}],
    ['POST',editor+'/commands',{action:'SAVE',revision:0,id,decision:null}],
    ['POST',editor+'/commands',{action:'CANCEL',revision:1,id,decision:id}]
  ])
})
test('reconcile an interrupted command by replaying the same body, then reject an invalid response',async()=>{
  const sent:unknown[]=[]
  const responses=[...opening(),{ok:false,status:0,data:null},ok({...start,revision:1}),ok({revision:20})]
  const client=createEditor('db',async(_method,_url,body)=>{
    sent.push(body)
    return responses.shift()!
  },()=>id)
  expect((await client.send({action:'NEW'})).ok).toBe(true)
  expect(sent[2]).toEqual(sent[3])
  expect((await client.send({action:'RENAMED'})).kind).toBe('invalid')
})
test('a declined start or a wrong workspace cannot advance the local view',async()=>{
  const [,opened]=opening()
  const other={...opened!.data as {workspace:object,editor:object}}
  const responses=[{ok:false,status:403,data:{message:'denied'}},ok({...workspace,connectionId:'another'}),
    ok(workspace),{ok:false,status:409,data:{code:'CONFLICT',requestId:id,message:'moved'}},
    ok({...other,editor:{...start,connectionId:'another'}}),ok({...other,workspace:{...workspace,id}}),opened!,
    {ok:false,status:409,data:{code:'CONFLICT',requestId:id,message:'stale'}},ok({...start,revision:1,id:'a1a34e37-a9cd-4d4d-9a17-e664119f6bbf'})]
  const client=createEditor('db',async()=>responses.shift()!,()=>id)
  const send=()=>client.send({action:'NEW'})
  expect((await send()).status).toBe(403)
  expect((await send()).kind).toBe('invalid')
  expect((await send()).status).toBe(409)
  expect((await send()).kind).toBe('invalid')
  expect((await send()).kind).toBe('invalid')
  expect((await send()).status).toBe(409)
  expect((await send()).kind).toBe('invalid')
  expect(responses).toEqual([])
})

test('an interrupted opening is repeated with the same id, so that the workspace gets one query',async()=>{
  const lost={ok:false,status:0,data:null}
  const [started,opened]=opening()
  const responses=[started!,lost,lost,lost,opened!,ok({...start,revision:1})]
  const sent:unknown[]=[]
  let sequence=0
  const client=createEditor('db',async(_method,path,body)=>{
    if (path.endsWith('/editors')) sent.push(body)
    return responses.shift()!
  },()=>String(++sequence))
  expect((await client.send({action:'NEW'})).ok).toBe(false)
  expect((await client.send({action:'NEW'})).ok).toBe(true)
  expect(sent).toHaveLength(4)
  expect(new Set(sent.map(body=>JSON.stringify(body))).size).toBe(1)
})

test('a saved query can reopen with a missing table and no column details',async()=>{
  const drift=[{table:['orders'],column:null,problem:'TABLE_MISSING',savedType:null,currentType:null}]
  const replies=[...opening(),ok({...start,revision:1,drift})]
  const client=createEditor('db',async()=>replies.shift()!,()=>id)
  expect(await client.send({action:'OPEN',queryId:id})).toMatchObject({ok:true,data:{drift}})
})

test('resuming accepts only the same workspace and connection at this revision or later',async()=>{
  const replies=[...opening(),...[{...start,revision:1},start,{...start,revision:2,connectionId:'other'},
    {...start,revision:2,prompt:'NAME',decision:id}].map(ok)]
  const client=createEditor('db',async()=>replies.shift()!,()=>id)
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
test('the server says whether an error is worth retrying, whatever its status',async()=>{
  for (const [status,retryable] of [[500,false],[409,true]] as const) {
    const client=createEditor('db',async()=>({ok:false,status,data:{message:'No',retryable}}),()=>id)
    let retry=false
    await client.resume(id,()=>{retry=true})
    expect(retry).toBe(retryable)
    expect(!!(await client.edit({edit:{action:'TOTALS'}}) as {retry?:unknown}).retry).toBe(retryable)
  }
})

test('a transport failure without an API response still gives the user a message',async()=>{
  const client=createEditor('db',async()=>({ok:false,status:0,data:null}),()=>id)
  expect(await client.send({action:'NEW'})).toMatchObject({ok:false,data:{message:'The workspace could not be updated.'}})
})

test('a workspace source edit retains its returned card metadata',async()=>{
  const added={alias:'C',fields:[{name:'city',type:'VARCHAR',key:false,nullable:true}]}
  const grid={design:{sources:[{alias:'C',table:['Customers']}],columns:[],joins:[],criteria:[]},lastColumn:0,added}
  const replies=[...opening(),ok({...start,revision:1,dirty:true,grid})]
  const client=createEditor('db',async()=>replies.shift()!,()=>id)
  await client.edit({edit:{action:'ADD_SOURCE',add:{table:['Customers']}}})
  expect(client.current()?.grid?.added).toEqual(added)
})

test('a run names the revision after every change sent before it, and does not hold up the next one',async()=>{
  const grid={design:{sources:[],columns:[],joins:[],criteria:[]},lastColumn:0}
  const rows={runId:id,columns:[{name:'city',type:'VARCHAR'}],rows:[['Seattle']],durationMs:3,truncated:false}
  let answer:(rows:ReturnType<typeof ok>)=>void=()=>{}
  const answered=new Promise<ReturnType<typeof ok>>(resolve=>{answer=resolve})
  const replies=[...opening(),ok({...start,revision:1,dirty:true,grid}),ok({...start,revision:2,dirty:true,grid})]
  const log:unknown[]=[]
  const client=createEditor('db',async(_method,path,body)=>{
    if (path.endsWith('/runs')) { log.push([path,body]); return answered }
    return replies.shift()!
  },()=>id)
  const before=client.edit({edit:{action:'TOTALS'}})
  const run=client.run({runId:id,parameterValues:{Town:'Seattle'}})
  await before
  expect(await client.edit({edit:{action:'TOTALS'}})).toMatchObject({ok:true,changed:true})
  expect(log).toEqual([[editor+'/runs',{runId:id,parameterValues:{Town:'Seattle'},revision:1}]])
  answer(ok(rows))
  expect(await run).toMatchObject({ok:true,data:rows})
})
test('a run opens the query if need be, and reports what the server refuses or garbles',async()=>{
  const stale={ok:false,status:409,data:{message:'The editor changed.'}}
  const replies=[{ok:false,status:404,data:null},...opening(),stale,ok({runId:id,rows:'none'})]
  const client=createEditor('db',async()=>replies.shift()!,()=>id)
  expect(await client.run({runId:id})).toMatchObject({ok:false,status:404})
  expect(await client.run({runId:id})).toMatchObject(stale)
  expect(await client.run({runId:id})).toMatchObject({ok:false,kind:'invalid'})
})
test('a blank query starts with the option to output all fields, and a lost copy is not sent twice',async()=>{
  const lost={ok:false,status:0,data:null}, sent:unknown[]=[]
  const replies=[...opening(),lost]
  const client=createEditor('db',async(_method,_path,body)=>{sent.push(body);return replies.shift()!},()=>id,true)
  expect(await client.send({action:'SAVE_AS',name:'Copy'})).toMatchObject({ok:false,status:0})
  expect(sent.slice(1)).toEqual([{id,revision:0,outputAllFields:true},{action:'SAVE_AS',name:'Copy',id,revision:0,decision:null}])
})
