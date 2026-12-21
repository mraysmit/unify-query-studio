import {test} from 'node:test';
import assert from 'node:assert/strict';
import {createSession} from '../../main/resources/META-INF/resources/js/application/session.js';
import {createLibrary} from '../../main/resources/META-INF/resources/js/application/library.js';

function fixture(api) {
  const session = createSession();
  session.visit('db');
  let n = 0;
  const library = createLibrary(session, () => api, () => 'op' + ++n);
  const body = {name:'Report', sql:'SELECT 1', connectionId:'db', layout:{view:'sql'}};
  return {session, library, body};
}

test('an edit during save keeps the new edit and advances the base only for the original document', async () => {
  const response = Promise.withResolvers();
  let captured;
  const {library, session, body} = fixture({saveQuery(id, data) { captured = data; return response.promise; }});
  const first = library.write('q', body);
  assert.equal(library.write('q', body), first);
  session.changed('semantic');
  body.sql = 'SELECT 2';
  body.layout.view = 'design';
  response.resolve({ok:true, data:{id:'q',version:4}});
  const result = await first;
  assert.equal(result.version, 4);
  assert.equal(result.dirty, true);
  assert.equal(result.current, true);
  assert.equal(captured.sql,'SELECT 1');
  assert.equal(captured.layout.view,'sql');
});

test('a late create cannot attach to a new editor and a refused copy cannot erase the current identity', async () => {
  const response = Promise.withResolvers();
  const api = {createQuery: () => response.promise};
  const {library, session, body} = fixture(api);
  const first = library.write(null, body);
  session.replaceEditor();
  response.resolve({ok:true,data:{id:'old',version:1}});
  assert.equal((await first).current, false);
  api.createQuery = async () => ({ok:false,status:500});
  const refused = await library.write(null, body);
  assert.equal(refused.status,'failed');
  assert.equal(refused.id, undefined);
});

test('lost acknowledgements use receipts, and an unresolved write keeps the same key across retries', async () => {
  const keys = [];
  const api = {createQuery(data,key) { keys.push(key); return {ok:false,status:0}; },
    receipt: () => ({ok:false,status:0})};
  const {library,body} = fixture(api);
  assert.equal((await library.write(null,body)).status,'unknown');
  assert.equal((await library.write(null,body)).status,'unknown');
  assert.deepEqual(keys,['op1']);
  api.receipt = () => ({ok:false,status:404});
  api.createQuery = (data,key) => { keys.push(key); return {ok:true,data:{id:'saved',version:1}}; };
  assert.equal((await library.write(null,body)).id,'saved');
  assert.deepEqual(keys,['op1','op1']);
  api.createQuery = () => ({ok:false,status:0});
  api.receipt = () => ({ok:true,data:{id:'other',version:1}});
  assert.equal((await library.write(null,body)).id,'other');
});

test('opening an older version last cannot overtake the more recent selection', async () => {
  const versions = Promise.withResolvers();
  const {library} = fixture({query: id => ({ok:true,data:{id,version:3,sql:'latest'}}),
    versions: () => versions.promise});
  const a = library.read('a',1);
  await Promise.resolve();
  const b = await library.read('b');
  versions.resolve({ok:true,data:[{version:1,sql:'old'}]});
  assert.equal(b.view.sql,'latest');
  assert.equal((await a).status,'superseded');
});

test('a missing receipt immediately after a lost delivery is unresolved, not a failed save', async () => {
  const {library,body} = fixture({createQuery: () => ({ok:false,status:0}), receipt: () => ({ok:false,status:404})});
  assert.equal((await library.write(null,body)).status,'unknown');
});

test('failed and overtaken library requests cannot update the current editor',async()=>{
  const api = {queries:async()=>({ok:false}),query:async()=>({ok:true,data:{version:3}})};
  const {library,session} = fixture(api);
  const stale = library.list();
  const failed = library.list();
  assert.equal((await stale).status,'superseded');
  assert.equal((await failed).status,'failed');
  const before = library.rename('id','renamed');
  session.replaceEditor();
  assert.equal(await before,null);
  api.saveQuery = async () => { session.replaceEditor();return {ok:true}; };
  assert.equal(await library.rename('id','renamed'),null);
  api.versions = async()=>({ok:false});
  assert.equal((await library.read('id',2)).status,'failed');
  api.versions = async()=>({ok:true,data:[]});
  assert.equal((await library.read('id',2)).status,'missing');
});

test('after a lost save the editor must recover its revision before another write',async()=>{
  const keys=[];
  let available=false;
  const editor={
    send:async(command,key)=>{keys.push(key);return {ok:false,status:0};},
    resume:async()=>available
  };
  const {library,body}=fixture({receipt:()=>({ok:true,data:{id:'q',version:1}})});
  assert.equal((await library.write(null,body,editor)).status,'unknown');
  available=true;
  assert.equal((await library.write(null,body,editor)).status,'saved');
  assert.deepEqual(keys,['op1']);
});
