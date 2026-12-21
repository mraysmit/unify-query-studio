import {test} from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import * as reference from './grid-reference.js';
import {createGrid} from '../../main/resources/META-INF/resources/js/application/grid.js';
import {createSession} from '../../main/resources/META-INF/resources/js/application/session.js';

const trace = JSON.parse(readFileSync(new URL('../../../../qs-server/src/test/resources/grid-trace.json',import.meta.url),'utf8'));

test('Java grid trace matches native requests and the original visible design',async()=>{
  const session=createSession();
  const original=reference.blank();
  original.sources=[{alias:'C',table:['Customers'],fields:[{name:'city'},{name:'name'}]},
    {alias:'O',table:['Orders'],fields:[{name:'total'}]}];
  let query=structuredClone(original);
  const api={
    grid:async (connection,design,edit,revision)=>{
      const {intent:[kind,...args],command}=trace[revision];
      assert.deepEqual(JSON.parse(JSON.stringify(edit)),command);
      assert.deepEqual(design.columns.map(c=>c.id),original.columns.map(c=>c.id));
      reference[kind](original,...args);
      return {ok:true,data:{revision:revision+1,changed:true,design:reference.designJson(original)}};
    }
  };
  const grid=createGrid(session,()=>({query,api,connection:'db'}),next=>{
    query=next;
    session.changed('semantic');
  },()=>assert.fail('refused grid transition'));
  for(const {intent:[kind,...args]} of trace) await grid.submit(kind,args);
  assert.deepEqual(query.columns.map(c=>[c.id,c.field]),[['k1','city'],['k3','total'],['k2','name']]);
  assert.equal(query.columns[1].alias,'Revenue');
  assert.equal(query.criteria[1].k1,"'Seattle'");
  assert.equal(query.parameterTypes.amount,'DECIMAL');
  assert.ok(query.totals && query.uniqueRecords && !query.uniqueValues);
  assert.equal(query.joins[0].right.source,'O');
});
