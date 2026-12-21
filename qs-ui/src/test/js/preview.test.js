import {test} from 'node:test';
import assert from 'node:assert/strict';
import {createPreview, tableKey} from '../../main/resources/META-INF/resources/js/application/preview.js';
import {parameterError} from '../../main/resources/META-INF/resources/js/adapters/http.js';

function fixture() {
  const pending = Promise.withResolvers(), calls = [];
  const api = {
    run:(id,body) => { calls.push({id,body}); return pending.promise; },
    cancel:key => calls.push(key)
  };
  const state = {owner:1,connection:'one',api};
  const preview = createPreview(()=>state,()=>String(calls.length),parameterError);
  return {pending,calls,api,state,preview};
}

test('cancel and a new design invalidate a late successful response',async () => {
  for (const cancel of [true,false]) {
    const {pending,calls,state,preview} = fixture();
    const run = preview.query({sql:'select 1',parameters:[],types:{}},()=>{},()=>{});
    assert.equal(preview.running(),true);
    if (cancel) await preview.cancel();
    else state.owner++;
    pending.resolve({ok:true,data:{rows:[[1]]}});
    assert.equal((await run).status,'stale');
    assert.equal(preview.running(),false);
    if (cancel) assert.equal(calls[1],'0');
  }
});

test('leaving the tab rejects a late table and identifier components survive dots and quotes',async () => {
  const {preview,calls,pending} = fixture();
  assert.notEqual(tableKey(['a.b','c']),tableKey(['a','b.c']));
  const run = preview.table(['a.b','c"d']);
  assert.deepEqual(calls[0].body,{runId:'0',table:['a.b','c"d']});
  preview.leaveTable();
  pending.resolve({ok:true,data:{rows:[[1]]}});
  assert.equal((await run).status,'stale');
});

test('retry only the named parameter and allocate a fresh run, including a null value without guessing from server prose',async () => {
  const {preview,api,calls} = fixture();
  const error = {ok:false,data:{parameter:'price',message:'invalid'}};
  api.run = (id,body) => { calls.push(body); return calls.length === 1 ? error : {ok:true,data:{rows:[[null]]}}; };
  const prompts = [];
  const result = await preview.query({sql:'select :price',parameters:[{name:'price'}],types:{price:'INTEGER'}},
    (p,reason) => { prompts.push(reason); return reason ? '' : 'oops'; },()=>{});
  assert.deepEqual(prompts,[undefined,'invalid']);
  assert.notEqual(calls[0].runId,calls[1].runId);
  assert.equal(calls[0].parameterValues.price,'oops');
  assert.equal(calls[1].parameterValues.price,null);
  assert.deepEqual(result.data.rows,[[null]]);
  assert.equal(parameterError({data:{message:'The value for :total must be a number.'}}),undefined);
});

test('a dismissed prompt and a changed account cannot submit recalled values',async () => {
  const {preview,calls,state} = fixture();
  const request = {sql:'select :p',parameters:[{name:'p'}],types:{}};
  assert.equal((await preview.query(request,()=>undefined,()=>{})).status,'cancelled');
  assert.equal((await preview.query(request,()=>{state.owner++; return 'private';},()=>{})).status,'stale');
  assert.deepEqual(calls,[]);
});

test('cancelling while deciding a retry leaves no second prompt or request',async()=>{
  const {api,calls,state,pending} = fixture();
  const preview = createPreview(()=>state,()=> 'id',response=>{
    preview.cancel();
    return parameterError(response);
  });
  const prompts = [];
  const run = preview.query({sql:'select :n',parameters:[{name:'n'}],types:{}},
    p=>{ prompts.push(p.name);return 'bad'; },()=>{});
  pending.resolve({ok:false,data:{message:'invalid',parameter:'n'}});
  assert.equal((await run).status,'stale');
  assert.deepEqual(prompts,['n']);
  assert.equal(calls.length,1);
});

test('the preview rejects a reply for another run and cancels a table when its tab closes',async()=>{
  const {preview,calls,pending}=fixture();
  const request=preview.query({sql:'select 1',parameters:[],types:{}},()=>{},()=>{});
  pending.resolve({ok:true,data:{runId:'different',rows:[[1]]}});
  assert.equal((await request).status,'stale');
  const tab=preview.table(['Orders']);
  preview.leaveTable();
  assert.equal(calls.at(-1),'1');
  assert.equal((await tab).status,'stale');
});
