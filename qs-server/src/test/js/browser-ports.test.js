import {test} from 'node:test';
import assert from 'node:assert/strict';
import {preferences, parameterRecall} from '../../main/resources/META-INF/resources/js/adapters/preferences.js';
import {download, recentProjects} from '../../main/resources/META-INF/resources/js/adapters/files.js';

test('unreadable and malformed preferences become defaults, unexpected properties are dropped', () => {
  const bad = preferences(() => { throw Error('disabled'); });
  assert.deepEqual(bad.options(), {});
  assert.equal(bad.lastConnection(), null);
  bad.rememberConnection('other');
  bad.rememberConnection(null);
  for (const raw of ['{', 'null', 'false', '[]', '{"autoJoin":7,"secret":"no"}']) {
    const p = preferences(() => ({getItem: () => raw}));
    assert.deepEqual(p.options(), {});
    assert.deepEqual(p.recent('account'), []);
  }
});

test('parameters are ephemeral and scoped by session, workspace, connection and query', () => {
  const recall = parameterRecall();
  const scope = ['user', 'project', 'target', 'query'];
  recall(...scope).x = 'one';
  assert.equal(recall(...scope).x, 'one');
  for (let i = 0; i < scope.length; i++) assert.equal(recall(...scope.with(i, 'other')).x, undefined);
  assert.equal(parameterRecall()(...scope).x, undefined);
});

test('disabled storage does not block the synchronous download, cleanup also runs on a rejected click', async () => {
  await assert.rejects(recentProjects('account', {}, {get indexedDB() { throw Error('disabled'); }}), /disabled/);
  const closed = [], clicks = [], tasks = [];
  const platform = {
    document: {createElement: () => ({click() { clicks.push(this.download); if (clicks.length > 1) throw Error('blocked'); }})},
    URL: {createObjectURL: () => 'blob:' + clicks.length, revokeObjectURL: url => closed.push(url)},
    setTimeout: fn => tasks.push(fn)
  };
  assert.equal(download('Test.qstudio', '{}', 'application/json', platform), 'requested');
  assert.throws(() => download('Copy.qstudio', '{}', 'application/json', platform), /blocked/);
  assert.deepEqual(clicks, ['Test.qstudio', 'Copy.qstudio']);
  for (const task of tasks) task();
  assert.deepEqual(closed.sort(), ['blob:0', 'blob:1']);
});
