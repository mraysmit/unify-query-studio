import {test} from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import * as reference from './grid-reference.js';
import {createGrid} from '../../main/resources/META-INF/resources/js/application/grid.js';
import {createSession} from '../../main/resources/META-INF/resources/js/application/session.js';

const trace = JSON.parse(readFileSync(new URL('../../../../qs-server/src/test/resources/grid-trace.json',import.meta.url),'utf8'));

test('offline edits wait for retry, keep the next change in order and never restart an abandoned draft',async()=>{
  const session=createSession(), calls=[], paused=Promise.withResolvers();
  const query=reference.blank();
  const editor={edit:async ({pendingSql:text})=>{
    calls.push(text);
    if (text==='second') return {ok:true,data:{id:'editor'}};
    return {ok:false,retry:async()=>{calls.push('retry');return {ok:true,data:{id:'editor'}};}};
  }};
  const grid=createGrid(session,()=>({editor,query}),()=>{},()=>assert.fail('discarded edit'),
    ()=>{},state=>{if(state==='paused') paused.resolve();});
  const first=grid.checkpoint('first');
  const second=grid.checkpoint('second');
  await paused.promise;
  assert.deepEqual(calls,['first']);
  assert.equal(await grid.ready(),false);
  grid.retry();
  await Promise.all([first,second]);
  assert.deepEqual(calls,['first','retry','second']);
  const last=grid.checkpoint('third');
  const abandoned=grid.checkpoint('abandoned');
  await new Promise(resolve=>setImmediate(resolve));
  grid.reset();
  grid.retry();
  await Promise.all([last,abandoned]);
  assert.deepEqual(calls,['first','retry','second','third']);
});

/** An editor that keeps what it is sent, as the workspace routes do. */
function keeping(writes, change = design=>design) {
  let design=reference.designJson(reference.blank());
  return {async edit(intent) {
    writes.push(intent);
    if (intent.edit) design=change(design,intent.edit);
    return {ok:true,changed:true,data:{grid:{design,lastColumn:writes.length}}};
  }};
}

test('a layout change waits for the preceding grid edit and names only what the page keeps beside the design',async()=>{
  const session=createSession(), writes=[], release=Promise.withResolvers();
  let query={...reference.blank(),name:'Report',description:'Monthly'};
  query.sources=[{alias:'C',table:['Customers'],fields:[{name:'name'}],x:0,y:5}];
  const kept=keeping(writes,design=>({...design,sources:[{alias:'C',table:['Customers']}],totals:true}));
  const editor={edit:async intent=>{ const reply=await kept.edit(intent); if(intent.edit) await release.promise; return reply; }};
  const grid=createGrid(session,()=>({query,editor}),next=>{query=next;session.changed('semantic');},()=>assert.fail('failed'));
  const edited=grid.submit('toggleTotals',[]);
  query.sources[0].x=42;
  const saved=grid.checkpoint();
  assert.equal(writes.length,1);
  release.resolve();
  await Promise.all([edited,saved]);
  assert.deepEqual(writes[1],{layout:{sources:{C:{x:42,y:5}},byId:{}},title:'Report',description:'Monthly',pendingSql:undefined});
  assert.ok(!grid.behind());
});

test('an edit names itself and the layout, and never sends the design back',async()=>{
  const session=createSession(), writes=[];
  let query=reference.blank();
  const editor=keeping(writes,design=>({...design,totals:!design.totals}));
  const grid=createGrid(session,()=>({query,editor}),next=>{ query=next; session.changed('semantic'); },()=>assert.fail('refused'));
  await grid.submit('toggleTotals',[]);
  await grid.submit('toggleTotals',[]);
  assert.deepEqual(writes,[0,1].map(lastColumn=>({edit:{action:'TOTALS',lastColumn},layout:{sources:{},byId:{}}})));
  assert.equal(query.totals,false);
});

test('SQL replaces the design only if no design change came first, and only once the server has it',async()=>{
  const session=createSession(), writes=[], applied=[], failures=[];
  let query=reference.blank(), refuse=false;
  const kept=keeping(writes);
  const editor={edit:intent=>refuse ? {ok:false,data:{message:'No'}} : kept.edit(intent)};
  const grid=createGrid(session,()=>({query,editor}),next=>{ query=next; session.changed('semantic'); },reply=>{ failures.push(reply.data.message); });
  assert.equal(await grid.replace('select 1',held=>applied.push(held.lastColumn)),true);
  assert.deepEqual(writes,[{sql:'select 1',layout:{sources:{},byId:{}}}]);
  const edited=grid.submit('toggleTotals',[]);
  const overtaken=grid.replace('select 2',()=>assert.fail('replaced a newer design'));
  await edited;
  assert.equal(await overtaken,undefined);
  refuse=true;
  assert.equal(await grid.replace('select 3',()=>assert.fail('applied what the server refused')),undefined);
  assert.deepEqual([applied,failures],[[1],['No']]);
  refuse=false;
  const abandoned=grid.replace('select 4',()=>assert.fail('applied to another query'));
  grid.reset();
  assert.equal(await abandoned,undefined);
});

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
      return {ok:true,data:{revision:revision+1,changed:true,lastColumn:original.nextColumn,design:reference.designJson(original)}};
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

test('source additions, renames and field edits share one ordered stream of working copies',async()=>{
  const session=createSession(), commands=[], hold=Promise.withResolvers();
  let query=reference.blank();
  const api={grid:async(id,design,edit,revision)=>{
    commands.push(edit);
    if(edit.action==='ADD_SOURCE') {
      await hold.promise;
      return {ok:true,data:{revision:1,changed:true,design:{...design,sources:[{alias:'C',table:['Customers']}]},
        added:{alias:'C',fields:[{name:'city',type:'VARCHAR',nullable:true,key:false}]}}};
    }
    assert.equal(design.sources[0].alias,'C');
    if(edit.action==='TYPE') return {ok:true,data:{revision:2,changed:true,
      design:{...design,columns:[{id:'k4',field:'city',table:'C',show:true}]}}};
    return {ok:true,data:{revision:3,changed:true,design:{...design,sources:[{alias:'B',table:['Customers']}],
      columns:[{...design.columns[0],table:'B'}],criteria:[{k4:'from server'},{}]}}};
  }};
  const grid=createGrid(session,()=>({query,api,connection:'db'}),next=>{query=next;session.changed('semantic');},
    ()=>assert.fail('failed to apply working copy'));
  assert.ok(grid.handles('addSource') && grid.handles('renameSource'));
  const add=grid.submit('addSource',[{table:['Customers'],autoJoin:false},{x:42,y:17}]);
  const field=grid.submit('addTypedColumn',['city']);
  const rename=grid.submit('renameSource',['C','B']);
  assert.equal(commands.length,1);
  hold.resolve();
  await Promise.all([add,field,rename]);
  assert.deepEqual(commands.map(e=>e.action),['ADD_SOURCE','TYPE','RENAME_SOURCE']);
  assert.deepEqual(commands[0].add,{table:['Customers'],autoJoin:false,x:42,y:17});
  assert.equal(query.sources[0].x,42);
  assert.equal(query.sources[0].alias,'B');
  assert.equal(query.sources[0].fields[0].name,'city');
  assert.equal(query.columns[0].id,'k4');
  assert.equal(query.criteria[0].k4,'from server');
});
