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
    queries: () => ok([{...file.queries[0],version:2}]),
    versions: () => ok(file.queries[0].versions.toReversed()),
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
