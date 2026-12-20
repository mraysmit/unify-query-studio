import {test} from 'node:test';
import assert from 'node:assert/strict';
import {suspension} from '../../main/resources/META-INF/resources/js/application/suspension.js';

test('stop waits for pending private writes, reports cleanup errors and restores unsaved data offline', async () => {
  const write = Promise.withResolvers(), calls = [];
  const data = Object.freeze({project:'my project',privateTarget:'original',draft:'select 1',dirty:true,result:[42]});
  const tour = suspension({
    settle:()=>write.promise,
    remove:async id=>{calls.push(id); if (id==='failed') throw Error('offline'); return {ok:id==='mine'};},
    restore:kept=>{calls.push(kept);}
  });
  const session = tour.begin(data);
  session.owned.add('mine');
  const stopping = tour.stop();
  assert.deepEqual(calls,[]);
  session.owned.add('failed');
  session.owned.add('late');
  write.resolve();
  const failures = await stopping;
  assert.deepEqual(calls,['mine','failed','late',data]);
  assert.equal(failures.length,2);
  assert.equal(tour.current(),null);
});