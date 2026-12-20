import {test} from 'node:test';
import assert from 'node:assert/strict';
import {renderRows, mountRows} from '../../main/resources/META-INF/resources/js/ui/connections.js';
import {connectionList, formModel} from '../../main/resources/META-INF/resources/js/application/projections/connections.js';
import {visits, sendFile, finishRegistration} from '../../main/resources/META-INF/resources/js/application/connections.js';

test('the chooser obeys supplied visibility and permissions even for a current sample', () => {
  const row = Object.freeze({key: 'northstar', title: 'Explicit', subtitle: 'supplied', current: true,
    openEnabled: false, forgetVisible: true, forgetEnabled: true});
  const model = Object.freeze({rows: [row], recent: null});
  const html = renderRows(model);
  assert.match(html, /data-connection="northstar"[^>]*disabled/);
  assert.match(html, /data-forget="northstar"/);
  assert.match(html, /<small>supplied<\/small>/);
  const events = [];
  const host = new EventTarget();
  const mounted = mountRows(host, intent => events.push(intent));
  mounted.update(model);
  const button = {dataset: {connection: row.key}, closest: () => button};
  const click = () => {
    const e = new Event('click');
    Object.defineProperty(e, 'target', {value: button});
    host.dispatchEvent(e);
  };
  click();
  button.dataset = {forget: row.key};
  click();
  mounted.update({rows: [{...row, openEnabled: true, forgetVisible: false}], recent: null});
  click();
  button.dataset = {connection: row.key};
  click();
  mounted.dispose();
  click();
  assert.deepEqual(events, [{type:'connection.forgetRequested', key: 'northstar'},
    {type:'connection.openRequested', key: 'northstar'}]);
});

test('sample and recent policy and allowed types are determined before rendering', () => {
  const targets = ['northstar', ...Array.from({length: 12}, (_, i) => 'db'+i)].map(id => ({id}));
  const list = connectionList(targets, 'db1', true, ['missing','db0',...targets.map(x => x.id)]);
  assert.deepEqual(list.recent.map(r => r.key), targets.slice(1,11).map(x => x.id));
  assert.equal(list.rows.length, 2);
  assert.equal(formModel('postgresql', targets, false, false).enabled, false);
  assert.equal(formModel('postgresql', targets, true, true).enabled, false);
  assert.equal(formModel('northstar', targets, false, true).enabled, true);
  assert.equal(formModel('fake', targets, true, false).enabled, false);
});

test('cancelled catalog and library reads cannot replace a later visit to the same database', async () => {
  const pending = [Promise.withResolvers(), Promise.withResolvers()];
  const api = {catalog: () => pending[0].promise, queries: () => pending[1].promise};
  const manager = visits();
  const stale = manager.open(api, 'same');
  manager.cancel();
  const fresh = await manager.open({catalog: () => ({ok:true, data: 'new'}), queries: () => ({ok:true, data: []})}, 'same');
  assert.deepEqual(fresh, {status:'opened', catalog:'new', queries:[]});
  for (const p of pending) p.resolve({ok:true, data:'old'});
  assert.equal((await stale).status, 'cancelled');
  const failed = await manager.open({catalog: () => ({ok:true}), queries: () => ({ok:false,status:503})}, 'next');
  assert.equal(failed.failure.status, 503);
});

test('uploads stop on rejection and never treat an incomplete final chunk as a registration', async () => {
  const offsets = [];
  const api = {sqlite: async (name, upload, offset) => {
    offsets.push(offset);
    return {status:202};
  }};
  const result = await sendFile(api, 'File', new Blob([new Uint8Array(196609)]), () => 'id', () => {});
  assert.deepEqual(offsets, [0,196608]);
  assert.equal(result.ok, false);
});

test('a lost commit response is resolved using the outcome before publishing a target', async () => {
  const calls = [];
  const api = {
    commit: async id => { calls.push('commit ' + id); return {ok:false, status:0}; },
    outcome: async id => { calls.push('outcome ' + id); return {ok:true, data:{status:'committed'}}; }
  };
  assert.equal(await finishRegistration(api, 'first'), 'committed');
  assert.deepEqual(calls, ['commit first','outcome first']);
  assert.equal(await finishRegistration({...api, outcome: async () => ({ok:false})}, 'second'), 'unknown');
  assert.equal(await finishRegistration({...api, commit: async () => ({ok:true,data:{status:'cancelled'}})}, 'third'), 'cancelled');
});

test('empty and oversized files are rejected before any slice or transport call',async()=>{
  for(const file of [undefined,{size:0},{size:64*1024*1024+1}]) {
    const result = await sendFile({},'Invalid',file,()=>assert.fail('allocated upload'),()=>assert.fail('progress'));
    assert.equal(result.ok,false);
    assert.match(result.data.message,/64 MiB/);
  }
});
