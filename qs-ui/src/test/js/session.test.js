import {test} from 'node:test';
import assert from 'node:assert/strict';
import {createSession} from '../../main/resources/META-INF/resources/js/application/session.js';

test('independent sessions invalidate visits even for the same target and ignore late completions', async () => {
  const a = createSession(), b = createSession();
  for (const session of [a, b]) session.visit('northstar');
  const response = Promise.withResolvers();
  const applied = [];
  const first = b.dispatch('read', async op => {
    const value = await response.promise;
    if (op.current()) applied.push(value);
  });
  a.changed('semantic');
  const before = a.snapshot();
  b.visit('northstar');
  response.resolve('old');
  assert.equal((await first).status, 'superseded');
  assert.deepEqual(applied, []);
  assert.equal(a.snapshot(), before);
  assert.equal(b.snapshot().edit, 0);
  assert.equal(b.snapshot().visit, 2);
  assert.ok(Object.isFrozen(before));
});

test('draft, persisted edits, semantics and project changes have separate revisions', () => {
  const s = createSession();
  const seen = [];
  const off = s.subscribe(({draft, edit, semantic, project}) => seen.push([draft, edit, semantic, project]));
  for (const kind of ['draft', 'layout', 'semantic', 'project']) s.changed(kind);
  off();
  s.replaceEditor();
  assert.deepEqual(seen, [[1,0,0,0], [1,1,0,0], [1,2,1,0], [1,2,1,1]]);
  assert.equal(s.snapshot().editor, 1);
});

test('double dispatch, a duplicate answer and an answer after dismissal cannot commit twice', async () => {
  const s = createSession();
  let commits = 0;
  const run = () => s.dispatch('replace', async op => {
    const choice = await op.ask('unsaved', ['discard']);
    if (choice === 'discard') commits++;
    return choice;
  });
  const first = run();
  assert.equal(run(), first);
  const {id} = s.snapshot().prompt;
  assert.equal(s.answer(id, 'unexpected'), false);
  assert.equal(s.answer(id, 'discard'), true);
  assert.equal(s.answer(id, 'discard'), false);
  assert.deepEqual(await first, {status: 'completed', value: 'discard'});
  const second = run();
  const next = s.snapshot().prompt.id;
  assert.equal(s.answer(id, 'discard'), false);
  assert.equal(s.answer(next, null), true);
  assert.equal(s.answer(next, 'discard'), false);
  assert.equal((await second).status, 'cancelled');
  assert.equal(commits, 1);
});

test('disposing a session releases listeners, invalidates reads and settles prompts', async () => {
  const target = new EventTarget();
  let n = 0;
  const mount = () => {
    const s = createSession();
    const listener = () => n++;
    target.addEventListener('change', listener);
    s.onDispose(() => target.removeEventListener('change', listener));
    return s;
  };
  const old = mount();
  const answer = old.dispatch('dialog', op => op.ask('confirm', ['yes']));
  const id = old.snapshot().prompt.id;
  old.dispose();
  old.dispose();
  assert.equal((await answer).status, 'disposed');
  assert.equal(old.answer(id, 'yes'), false);
  assert.equal((await old.dispatch('dialog', () => n++)).status, 'disposed');
  const fresh = mount();
  target.dispatchEvent(new Event('change'));
  assert.equal(n, 1);
  fresh.dispose();
});

test('replacement prompts cancel the old choice and failed commands release their key',async()=>{
  const session = createSession();
  const request = op => op.ask('save',['yes']);
  session.cancel('unused');
  const replaced = session.dispatch('first',request);
  const active = session.dispatch('second',request);
  assert.equal((await replaced).status,'cancelled');
  session.answer(session.snapshot().prompt.id,'yes');
  assert.equal((await active).value,'yes');
  let expired;
  await assert.rejects(session.dispatch('failed',op=>{expired=op;throw Error('broken');}),/broken/);
  assert.equal(await request(expired),null);
  assert.equal((await session.dispatch('failed',()=>42)).value,42);
});
