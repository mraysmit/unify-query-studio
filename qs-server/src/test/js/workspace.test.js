import test from 'node:test';
import assert from 'node:assert/strict';
import {createSession} from '../../main/resources/META-INF/resources/js/application/session.js';
import {createWorkspace} from '../../main/resources/META-INF/resources/js/application/workspace.js';

function harness(api={}) {
  const writes = [], screen = {
    clearResults(text){ screen.cleared = text; },
    mark(){}, showSql(){}, showCompiled(){}, syncTools(){}, form:{configure(){}}, showStart(){}, refreshRows(){}, update(model){ screen.model = model; },
    recent(rows){ screen.rows = rows; }, keepVisuals(){}, sqlDraft:()=>!!screen.draftPending,
    showProject(){}, tidy(){}, restoreVisuals(){}, dispose(){}
  };
  const prefs = {options:()=>({}),lastConnection:()=>null,
    savePanels:()=>writes.push('panels'),saveOptions:()=>writes.push('options'),
    saveRecent:()=>writes.push('recent'),saveZoom:()=>writes.push('zoom')};
  const files = {recentProjects:async ()=>[{id:'p',name:'Private',queries:[{sql:'secret'}]}]};
  const server = () => ({
    ...api,
    connections:async()=>({ok:true,data:[{id:'personal'},{id:'northstar'}]}),
    personal:async()=>({ok:true,data:{historyScope:'owner',enabled:true}})
  });
  const session = createSession();
  const workspace = createWorkspace(session,{preferences:prefs,files,server,schedule(fn,ms){ screen.delay = ms; },cancel(){},signal:{},dispose(){}},screen);
  const send = (type,...args)=>workspace.dispatch({type,args});
  return {workspace,session,send,writes,screen};
}

test('the screen receives frozen display data and only the title and identity of each recent project',async()=>{
  const {workspace,send,screen} = harness();
  await workspace.start();
  await send('showRecentProjects');
  assert.deepEqual(screen.rows,[{id:'p',name:'Private'}]);
  assert.ok(Object.isFrozen(screen.rows[0]));
  assert.throws(()=>screen.model.q.sources.push({}),TypeError);
});

test('tour commands cannot write personal preferences even when sent directly',async()=>{
  const {workspace,send,writes,session} = harness();
  await workspace.start();
  await workspace.tour.keep();
  assert.deepEqual(workspace.tour.connections(),[{id:'northstar'}]);
  send('options',{autoJoin:false});
  send('panels',{});
  send('zoom',{});
  send('handleConnection',{type:'connection.clearRecent'});
  assert.deepEqual(writes,[]);
  await workspace.tour.restore();
  session.dispose();
});

test('a single editor intent marks and invalidates only the affected revisions, without UI follow-up',async()=>{
  const {workspace,session,send,screen} = harness();
  await workspace.start();
  send('edit','metadata',{description:'private note'});
  assert.equal(screen.model.dirty,true);
  assert.equal(session.snapshot().edit,1);
  assert.equal(session.snapshot().semantic,0);
  assert.equal(screen.delay,undefined);
  send('edit','addTypedColumn','');
  assert.equal(session.snapshot().edit,1);
  send('edit','toggleTotals');
  assert.equal(session.snapshot().edit,2);
  assert.equal(session.snapshot().semantic,1);
  assert.match(screen.cleared,/refresh/);
  assert.equal(screen.delay,120);
});

test('File Save requests the correct recovery view instead of handing policy to the button',async()=>{
  const {workspace,send,screen} = harness();
  await workspace.start();
  const requested = [];
  screen.saveHelp = key => requested.push(key);
  await send('saveFromFile');
  screen.draftPending = true;
  await send('saveFromFile');
  assert.deepEqual(requested,['empty','draft']);
});

test('Fill from data requests fresh headings and cannot replace a newer edit',async()=>{
  let next;
  const {workspace,send,screen} = harness({
    async compile(id,query,revision) {
      assert.deepEqual(query.columnHeadings,[]);
      const columnHeadings = await next;
      return {ok:true,data:{columnHeadings,revision}};
    }
  });
  await workspace.start();
  send('edit','options',{outputAllFields:true,columnHeadings:['old']});
  next = ['new'];
  await send('fillHeadings');
  assert.deepEqual(screen.model.q.columnHeadings,['new']);
  let release;
  next = new Promise(resolve=>{ release = resolve; });
  const pending = send('fillHeadings');
  send('edit','options',{columnHeadings:['manual']});
  release(['late']);
  await pending;
  assert.deepEqual(screen.model.q.columnHeadings,['manual']);
});
