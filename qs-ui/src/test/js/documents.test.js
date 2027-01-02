import {test} from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {createDocuments} from '../../main/resources/META-INF/resources/js/application/documents.js';

function fixture() {
  const file = JSON.parse(readFileSync(new URL('../../../../samples/Northstar.qstudio', import.meta.url)));
  const calls = [];
  const ok = data => ({ok:true, data});
  const api = {
    revision: () => ok({revision:1}),
    exportProject: header => ok({...header, queries:file.queries}),
    publishProject: () => ok(),
    connections: () => ok([]),
    restore: v => { calls.push('restore ' + v.version); return ok(); },
    catalog: id => { calls.push('catalog ' + id); return ok({}); },
    closeProject: () => { calls.push('release'); return ok(); },
    abort: () => { calls.push('abort'); return ok(); }
  };
  const ports = {
    newId: () => 'candidate', server: () => api,
    reconnect: c => c, publish: () => { calls.push('publish'); return true; },
    remember: () => { calls.push('remember'); return true; },
    download: () => { calls.push('download'); return 'requested'; }
  };
  return {ports, file, api, calls};
}

test('a cancelled second connection aborts the whole candidate without a cache or restore', async () => {
  const {file, ports, calls} = fixture();
  file.connections[0].personal = true;
  file.connections.push({...file.connections[0],id:'second'});
  ports.reconnect = c => c.id === 'second' ? null : c;
  assert.equal((await createDocuments(ports).open(file, true)).status,'cancelled');
  assert.deepEqual(calls,['abort']);
});

test('a rejected last version releases only the staged workspace and private targets', async () => {
  const {file, ports, calls, api} = fixture();
  file.connections[0].personal = true;
  api.restore = v => ({ok:v.version === 1});
  api.closeProject = () => { calls.push('release'); return {ok:false}; };
  const result = await createDocuments(ports).open(file,true);
  assert.equal(result.status,'failed');
  assert.equal(result.cleanupFailed,true);
  assert.deepEqual(calls,['abort','release']);
});

test('a superseded candidate cannot publish after a newer open', async () => {
  const {file,ports,calls,api} = fixture();
  const first = Promise.withResolvers();
  let reads = 0;
  api.connections = () => ++reads === 1 ? first.promise : {ok:true, data:file.connections};
  const docs = createDocuments(ports);
  const old = docs.open(file,true);
  assert.equal((await docs.open(file,true)).status,'opened');
  first.resolve({ok:true,data:file.connections});
  assert.equal((await old).status,'superseded');
  assert.deepEqual(calls,['restore 1','restore 2','publish','remember']);
});

test('a failed handoff never replaces the workspace or stores a new recent copy', async () => {
  const {file,ports,calls,api} = fixture();
  ports.download = () => { throw Error('blocked'); };
  const result = await createDocuments(ports).save(api, {...file,workspace:'copy'}, 'northstar',file.settings,true);
  assert.equal(result.status,'failed');
  assert.deepEqual(calls,['restore 1','restore 2','release']);
});

test('a requested download without a local copy needs separate confirmation before release', async () => {
  const {file,ports,calls,api} = fixture();
  ports.remember = () => false;
  const result = await createDocuments(ports).save(api,file,'northstar',file.settings,false);
  assert.equal(result.status,'requested');
  assert.equal(result.confirmRequired,true);
  assert.deepEqual(calls,['download']);
});

test('superseding a snapshot before and after download releases only the candidate',async()=>{
  for (const phase of ['restore','remember']) {
    const {file,ports,calls,api} = fixture();
    const docs = createDocuments(ports);
    if (phase === 'restore') api.restore = () => { docs.cancel();return {ok:true}; };
    else ports.remember = () => { docs.cancel();return true; };
    const result = await docs.save(api,{...file,workspace:'candidate'},'northstar',file.settings,true);
    assert.equal(result.status,'failed');
    assert.equal(calls.at(-1),'release');
    assert.equal(calls.includes('download'),phase==='remember');
  }
});

test('a rejected recent write still reports that download needs confirmation',async()=>{
  const {file,ports,calls,api} = fixture();
  ports.remember = async () => { throw Error('blocked'); };
  const result = await createDocuments(ports).save(api,file,'northstar',file.settings,false);
  assert.equal(result.status,'requested');
  assert.equal(result.confirmRequired,true);
  assert.deepEqual(calls,['download']);
});

test('supersession at reconnect, catalog or restore cannot publish a partially loaded document',async()=>{
  for(const phase of ['reconnect','catalog','restore']) {
    const {file,ports,api,calls} = fixture();
    const docs = createDocuments(ports);
    file.connections[0].personal = true;
    file.connections.push({...file.connections[0],id:'another'});
    const stop = target=>{ docs.cancel(); return target; };
    if(phase==='reconnect') ports.reconnect = stop;
    if(phase==='catalog') api.catalog = ()=>stop({ok:true,data:{}});
    if(phase==='restore') api.restore = ()=>stop({ok:true});
    const outcome = await docs.open(file,true);
    assert.equal(outcome.status,'superseded');
    assert.deepEqual(calls.filter(c=>!c.startsWith('catalog')),
      phase==='reconnect'?['abort']:['abort','release']);
  }
});

test('published projects survive cache failure and failed cleanup is reported separately',async()=>{
  const {file,ports,api,calls} = fixture();
  file.connections[0].personal = true;
  const docs = createDocuments(ports);
  ports.remember = async()=>{throw Error('disabled');};
  const opened = await docs.open(file,true);
  assert.equal(opened.status,'opened');
  assert.ok(opened.recentFailed);
  assert.deepEqual(calls,['restore 1','restore 2','publish']);
  ports.publish = ()=>false;
  api.abort = async()=>{throw Error('unreachable');};
  api.closeProject = async()=>{throw Error('offline');};
  const cancelled = await docs.open(file,true);
  assert.equal(cancelled.status,'cancelled');
  assert.equal(cancelled.cleanupFailed,true);
});

test('retry only an unacknowledged publication with the same version count', async () => {
  const {file, ports, calls, api} = fixture();
  api.connections = () => ({ok:true, data:file.connections});
  let attempts = 0;
  api.publishProject = (header,count) => {
    assert.equal(count,2);
    assert.equal(header.id,file.id);
    assert.equal('queries' in header,false);
    return ++attempts === 1 ? {ok:false,status:0} : {ok:true};
  };
  assert.equal((await createDocuments(ports).open(file,true)).status,'opened');
  assert.equal(attempts,2);
  assert.deepEqual(calls,['restore 1','restore 2','publish','remember']);
});
