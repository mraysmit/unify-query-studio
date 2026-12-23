import {test} from 'node:test';
import assert from 'node:assert/strict';
import {preferences, parameterRecall} from '../../main/resources/META-INF/resources/js/adapters/preferences.js';
import {download, recentProjects, selectedFile, sqlFile, readText} from '../../main/resources/META-INF/resources/js/adapters/files.js';

test('unreadable and malformed preferences become defaults, unexpected properties are dropped', () => {
  const bad = preferences(() => { throw Error('disabled'); });
  assert.deepEqual(bad.options(), {});
  assert.equal(bad.lastConnection(), null);
  assert.equal(bad.use('account'), true);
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

test('SQL file handoff preserves the chosen name, statement and encoding',async()=>{
  const sql = "SELECT 'Seattle ☔'";
  const file = sqlFile(sql,'Orders.sql');
  const chosen = selectedFile({files:[file]});
  assert.equal(chosen.name,'Orders.sql');
  assert.equal(await readText(chosen),sql);
  assert.equal(selectedFile({files:[]}),undefined);
});

test('only supported options, font sizes and finite panel sizes are read back',()=>{
  const values = new Map();
  const prefs = preferences(()=>({getItem:key=>values.get(key),setItem:(k,v)=>values.set(k,v)}));
  prefs.use('account');
  prefs.saveOptions({showTableNames:false,autoJoin:true,legacy:'unknown'});
  assert.deepEqual(prefs.options(),{showTableNames:false,autoJoin:true});
  prefs.saveZoom({family:'monospace',size:16});
  assert.deepEqual(prefs.zoom(),{family:'monospace',size:16});
  prefs.saveZoom({family:'serif',size:240});
  assert.equal(prefs.zoom(),null);
  prefs.savePanels({grid:230,tools:'NaN'});
  assert.deepEqual(prefs.panels(),{grid:230});
});

test('accounts that share a browser do not share settings, a last database or an open query',()=>{
  const memory = () => {
    const values = new Map();
    return {getItem:key=>values.get(key) ?? null,setItem:(k,v)=>values.set(k,v),removeItem:key=>values.delete(key)};
  };
  const storage = memory(), tab = memory();
  const visit = () => preferences(()=>storage,()=>tab);
  const first = visit();
  first.saveOptions({autoJoin:false});
  assert.deepEqual(first.options(),{}); // nobody is signed in yet
  assert.equal(first.use('one'),true);
  first.saveOptions({autoJoin:false});
  first.savePanels({grid:230});
  first.collapse(true);
  first.saveZoom({family:'serif',size:16});
  first.rememberConnection('northstar');
  first.rememberDraft('open');
  const all = p => [p.options(),p.panels(),p.collapsed(),p.zoom(),p.lastConnection(),p.draftId()];
  const own = [{autoJoin:false},{grid:230},true,{family:'serif',size:16},'northstar','open'];
  const again = visit(); // before the server has said who it is, the page looks as it did for the last account
  assert.deepEqual(all(again),own);
  assert.equal(again.use('one'),false);
  assert.equal(again.use('two'),true);
  assert.deepEqual(all(again),[{},{},false,null,null,null]);
  assert.equal(visit().use('one'),true);
  const unknown = visit();
  assert.equal(unknown.use(null),true); // the server could not say who it is
  assert.deepEqual(all(unknown),[{},{},false,null,null,null]);
  assert.deepEqual(all(visit()),own);
});
