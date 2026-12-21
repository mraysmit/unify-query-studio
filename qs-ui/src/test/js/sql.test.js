import {test} from 'node:test';
import assert from 'node:assert/strict';
import {createSql} from '../../main/resources/META-INF/resources/js/application/sql.js';
import {blank} from '../../main/resources/META-INF/resources/js/editor/design.js';

function fixture() {
  const design = {...blank(),sources:[{alias:'t',table:['a.b','c']}]};
  const pending = Promise.withResolvers(), hydrated = Promise.withResolvers();
  const api = {
    compile: () => pending.promise,
    parse: () => ({ok:false,status:422,data:{representable:true,design}}),
    addSource: () => { hydrated.resolve(); return pending.promise; }
  };
  const state = {api,connection:'one',owner:1,query:{...blank(),outputAllFields:true}};
  const timers = new Map();
  const workflow = createSql(() => state, (fn,ms) => { timers.set(fn,ms); return fn; }, fn => timers.delete(fn));
  return {state,timers,workflow,api,pending,hydrated,design};
}

test('the 120 ms window invalidates earlier compiles before the next request starts',async () => {
  const {workflow:w,timers,pending,api} = fixture();
  const old = w.compile();
  const calls = [];
  w.scheduleCompile(() => calls.push('obsolete'));
  w.scheduleCompile(() => calls.push('current'));
  assert.deepEqual([...timers.values()],[120]);
  pending.resolve({ok:true,data:{revision:1}});
  assert.equal(await old,null);
  timers.keys().next().value();
  assert.deepEqual(calls,['current']);
  api.compile = (id,design,revision) => ({ok:true,data:{revision}});
  assert.equal((await w.compile()).ok,true);
  w.scheduleCompile(()=>{});
  w.reset();
  assert.equal(timers.size,0);
});

test('replacement during field hydration and disposal invalidate even explicit applies',async () => {
  for (const change of ['switch','close','type']) {
    const {state,workflow:w,pending,hydrated} = fixture();
    const apply = w.parse('sql');
    await hydrated.promise;
    if (change === 'switch') state.owner++;
    if (change === 'close') w.reset();
    if (change === 'type') w.typing(()=>{});
    pending.resolve({ok:true,data:{fields:[]}});
    assert.equal((await apply).status,'stale');
  }
});

test('recoverable 422, failed fields, invalid drafts and SQL-only success are different outcomes',async () => {
  const {api,workflow:w} = fixture();
  api.addSource = () => ({ok:false,status:503});
  assert.deepEqual((await w.parse('sql')).query.sources[0].fields,[]);
  api.addSource = () => ({ok:false,status:403});
  assert.equal((await w.parse('sql')).status,'failed');
  api.addSource = () => ({ok:true,data:{fields:[]}});
  assert.equal((await w.parse('sql')).status,'design');
  assert.equal((await w.parse('sql',true)).status,'failed');
  api.parse = () => ({ok:false,status:400});
  assert.equal((await w.parse('bad')).status,'failed');
  api.parse = () => ({ok:true,data:{representable:false,reason:'union'}});
  assert.equal((await w.parse('sql')).status,'only');
  assert.equal((await w.parse('sql',true)).status,'advice');
});

test('queued additions are serialized and never issued for the previous editor',async () => {
  const {state,workflow:w,pending,hydrated,api} = fixture();
  let calls = 0;
  api.addSource = () => { calls++; hydrated.resolve(); return pending.promise; };
  const a = w.add({table:['t']},()=>assert.fail()), b = w.add({table:['s']},()=>assert.fail());
  await hydrated.promise;
  state.owner++;
  pending.resolve({ok:true,data:{}});
  await Promise.all([a,b]);
  assert.equal(calls,1);
});

test('a known dropped table remains a repairable card with no fields',async () => {
  const {state,workflow:w,api,design} = fixture();
  state.query.drift = [{problem:'TABLE_MISSING',table:['a.b','c']}];
  api.addSource = () => ({ok:false,status:404});
  const result = await w.parse('sql');
  assert.deepEqual(result.query.sources[0].fields,[]);
});

test('typing during the initial parse prevents old SQL from starting hydration',async()=>{
  const {workflow,api,pending} = fixture();
  api.parse = () => pending.promise;
  const active = workflow.parse('select old', true);
  workflow.typing(()=>{});
  pending.resolve({ok:true,data:{representable:true}});
  assert.equal((await active).status,'stale');
});

test('a server-parsed source includes its card and needs no second catalog request', async()=>{
  const {api,workflow,design}=fixture();
  api.parse=()=>({ok:true,data:{representable:true,design,fields:{t:[{name:'number',type:'INTEGER',key:true}]}}});
  api.addSource=()=>assert.fail('unnecessary source hydration');
  const r=await workflow.parse('select * from t');
  assert.equal(r.status,'design');
  assert.deepEqual(r.query.sources[0].pk,['number']);
});
