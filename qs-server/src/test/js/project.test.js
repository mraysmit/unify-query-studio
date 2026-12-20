import {test} from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {recentProjects} from '../../main/resources/META-INF/resources/js/adapters/files.js';
import {readProject, snapshot, restore} from '../../main/resources/META-INF/resources/js/project.js';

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
