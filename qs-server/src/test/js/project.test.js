import {test} from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {recentProjects} from '../../main/resources/META-INF/resources/js/adapters/files.js';
import {readProject, snapshot, restore} from '../../main/resources/META-INF/resources/js/application/documents.js';

function sample() {
  return JSON.parse(readFileSync(new URL('../../../../samples/Northstar.qstudio', import.meta.url), 'utf8'));
}

test('Northstar example opens with a configured connection and two versions of a design', () => {
  const project = readProject(JSON.stringify(sample()));
  assert.equal(project.activeConnection, 'northstar');
  assert.equal(project.queries[0].versions.length, 2);
  assert.equal(project.queries[0].connectionId, project.activeConnection);
});

test('reject unsupported files, malformed references and discontinuous history', () => {
  for (const change of [
    p => p.version++, p => p.id = 'invalid', p => p.name = '', p => delete p.settings,
    p => p.connections.push(p.connections[0]), p => p.connections[0].dialect = '',
    p => Object.assign(p.connections[0], {dialect: 'postgresql', personal: true}),
    p => p.activeConnection = 'missing', p => p.queries[0].connectionId = 'missing',
    p => p.queries.push(p.queries[0]), p => p.queries[0].versions = [],
    p => p.queries[0].versions[0].version++, p => p.queries[0].versions[0].sql = ' ',
    p => p.queries[0].versions[0].savedAt = 'invalid'
  ]) {
    const file = sample();
    change(file);
    assert.throws(() => readProject(JSON.stringify(file)));
  }
});

test('whitelist PostgreSQL fields, exclude other connections and detect partial snapshots', async () => {
  const postgres = {host: 'localhost', port: 5432, database: 'example', username: 'reader'};
  const file = sample(), query = file.queries[0];
  const target = file.connections[0];
  Object.assign(target, {personal: true, dialect: 'postgresql', postgres: {...postgres, password: 'hidden'}, jdbcUrl: 'hidden'});
  query.version = 2;
  const server = {
    revision: () => ({ok:true,data:{revision:1}}),
    queries: async () => ({ok: true, data: [{connectionId: 'other'}, query]}),
    versions: async () => ({ok: true, data: [...query.versions].reverse()})
  };
  const text = JSON.stringify(await snapshot(server, file, file.activeConnection, file.settings));
  assert.doesNotMatch(text, /hidden|password|jdbcUrl/);
  const opened = readProject(text);
  assert.deepEqual(opened.connections[0].postgres, postgres);
  assert.equal(opened.queries.length, 1);
  const restored = [];
  await restore({restore: async v => { restored.push(v.version); return {ok: true}; }}, opened);
  assert.deepEqual(restored, [1, 2]);
  query.version++;
  await assert.rejects(snapshot(server, file, file.activeConnection, file.settings), /changed/);
  await assert.rejects(restore({restore: async () => ({ok: false})}, opened), /failed/);
  assert.deepEqual(await recentProjects(null, file), []);
});

test('validate the entire project before staging even the first version', async () => {
  for (const damage of [
    v => delete v.references,
    v => v.references = [{table: 'Orders', column: 'id', type:'INTEGER'}],
    v => v.layout.sources.Customers.x = '3px',
    v => v.layout.sources.Customers.w = -1,
    v => v.layout.parameters = {who:'not a type'},
    v => v.layout.columnProps = [{decimals:-1}],
    v => v.savedAt = '2026',
    v => v.sql = 'é'.repeat(132000)
  ]) {
    const file = sample();
    damage(file.queries[0].versions[1]);
    let requests = 0;
    await assert.rejects(restore({restore: async () => { requests++; return {ok:true}; }}, file));
    assert.equal(requests, 0);
    assert.throws(() => readProject(JSON.stringify(file)));
  }
});

test('read and write reconstruct only portable data, including SQL view and declared parameter types', async () => {
  const file = sample(), q = file.queries[0], v = q.versions[0];
  const layout = {sources: {Customers:{x:0,y:9,w:220,h:180}}, parameters:{city:'VARCHAR'},
    columns:[null,150], columnProps:[{caption:'City',description:'X',format:'Fixed',decimals:2},null],
    view:'sql', headingsFromData:true};
  const references = [{table:['odd.schema','Cities'],column:'city',type:'VARCHAR'}];
  Object.assign(v, {layout:structuredClone(layout), references:structuredClone(references)});
  for (const obj of [file, file.settings, q, v, v.layout, v.layout.sources.Customers, v.layout.columnProps[0], v.references[0]]) {
    Object.assign(obj, {password:'hidden', parameterValues:{city:'hidden'}, handle:'hidden'});
  }
  const normalized = readProject(JSON.stringify(file));
  const saved = normalized.queries[0].versions[0];
  assert.deepEqual(saved.layout, layout);
  assert.deepEqual(saved.references, references);
  assert.doesNotMatch(JSON.stringify(normalized), /hidden/);
  assert.deepEqual(readProject(JSON.stringify(normalized)), normalized);
  const server = {revision: () => ({ok:true,data:{revision:1}}), queries: async () => ({ok:true, data:[{...q, version:2}]}),
    versions: async () => ({ok:true, data:[...q.versions].reverse()})};
  assert.deepEqual(await snapshot(server, file, 'northstar', file.settings), normalized);
});

test('a change to the library after history capture invalidates the complete snapshot', async () => {
  const file = sample(), query = file.queries[0];
  let revision = 0;
  const server = {
    revision: async () => ({ok:true, data:{revision}}),
    queries: async () => ({ok:true, data:[{...query,version:2}]}),
    versions: async () => { revision++; return {ok:true, data:query.versions.toReversed()}; }
  };
  await assert.rejects(snapshot(server, file, 'northstar', file.settings), /changed/);
});
