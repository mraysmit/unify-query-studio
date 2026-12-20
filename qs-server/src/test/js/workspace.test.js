import test from 'node:test';
import assert from 'node:assert/strict';
import {createSession} from '../../main/resources/META-INF/resources/js/application/session.js';
import {messageOf,parameterError} from '../../main/resources/META-INF/resources/js/adapters/http.js';
import {createWorkspace} from '../../main/resources/META-INF/resources/js/application/workspace.js';

function harness(api={}) {
  const notices = [];
  const writes = [], screen = {
    toast: message=>notices.push(message), view:()=> 'design', editing:()=>false,
    askName:async()=> 'Report', closeBackstage(){}, closeSqlEditor(){}, render(){}, renderSidebar(){},
    opening(){}, opened(){}, isOpening:()=>true, connected(){}, tableNames(){},
    resetEditor(){}, markSelection(){},showAddTables(){},setCatalog(){},
    publishing(value){ screen.committing = value; },
    clearResults(text){ screen.cleared = text; },
    mark(){}, showSql(){}, showCompiled(){}, syncTools(){}, form:{configure(){}}, showStart(){}, refreshRows(){}, update(model){ screen.model = model; },
    recent(rows){ screen.rows = rows; }, keepVisuals(){}, sqlDraft:()=>!!screen.draftPending,
    showProject(){}, tidy(){}, restoreVisuals(){}, dispose(){}
  };
  const prefs = {rememberConnection(){},recent:()=>[],options:()=>({}),lastConnection:()=>null,
    savePanels:()=>writes.push('panels'),saveOptions:()=>writes.push('options'),
    saveRecent:()=>writes.push('recent'),saveZoom:()=>writes.push('zoom')};
  const files = {recentProjects:async ()=>[{id:'p',name:'Private',queries:[{sql:'secret'}]}]};
  const server = () => ({
    queries: async()=>({ok:true,data:[]}),catalog:async()=>({ok:true,data:{tables:[]}}),
    ...api,
    connections:async()=>({ok:true,data:[{id:'personal'},{id:'northstar'}]}),
    personal:async()=>({ok:true,data:{historyScope:'owner',enabled:true}})
  });
  const session = createSession();
  const controller = new AbortController();
  const services = {
    uuid:()=> 'write-1', recall:()=>({}), messageOf,parameterError,
    preferences:prefs, files, server, schedule(fn,ms){ screen.delay = ms; },cancel(){},
    signal:controller.signal,dispose:()=>controller.abort()
  };
  const workspace = createWorkspace(session,services,screen);
  const send = (type,...args)=>workspace.dispatch({type,args});
  return {workspace,session,send,writes,screen,notices,files};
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

async function connected(api) {
  const state = harness(api);
  await state.workspace.start();
  await state.send('handleConnection',{type:'connection.openRequested',key:'northstar'});
  assert.equal(state.session.snapshot().connectionId,'northstar');
  return state;
}

test('a lost save and receipt keep the editor dirty, then reconcile without a second create',async()=>{
  let created = 0, checked = 0;
  const {send,notices,screen} = await connected({
    createQuery(body,key) {
      assert.equal(body.sql,'select 1');
      assert.equal(key,'write-1');
      created++;
      return {ok:false,status:0};
    },
    receipt:key=>{
      assert.equal(key,'write-1');
      return ++checked === 1 ? {ok:false,status:503} : {ok:true,data:{id:'doc',version:1}};
    }
  });
  send('edit','options',{sqlOnly:{sql:'select 1'}});
  assert.equal(await send('save'),false);
  assert.match(notices.at(-1),/Save not confirmed/);
  assert.equal(screen.model.dirty,true);
  assert.equal(await send('save'),true);
  assert.equal(created,1);
  assert.equal(screen.model.q.id,'doc');
  assert.equal(screen.model.dirty,false);
});

test('an acknowledgement advances the saved version without erasing a newer title',async()=>{
  const posted = Promise.withResolvers(), answer = Promise.withResolvers();
  const {screen,send} = await connected({
    createQuery(body){ posted.resolve(body);return answer.promise; }
  });
  send('edit','options',{sqlOnly:{sql:'select 2'}});
  const result = send('save');
  assert.equal((await posted.promise).name,'Report');
  send('edit','metadata',{name:'New title'});
  answer.resolve({ok:true,data:{id:'doc',version:1}});
  assert.equal(await result,false);
  assert.equal(screen.model.q.id,'doc');
  assert.equal(screen.model.q.name,'New title');
  assert.equal(screen.model.dirty,true);
});

test('changing visits detaches a pending save, history, and SQL hydration',async()=>{
  for(const phase of ['save','history','parse','hydrate']){
    const started = Promise.withResolvers(), release = Promise.withResolvers();
    const wait = ()=>{started.resolve();return release.promise;};
    const query = {id:'id',version:1,name:'Earlier',drift:[],sql:'SELECT * FROM T'};
    const parse = {ok:true,data:{design:{sources:[{alias:'T',table:['T']}],joins:[],columns:[],criteria:[]}}};
    const {session,screen,send,notices} = await connected({
      query:()=>({ok:true,data:query}), createQuery:wait, versions:wait,
      parse:phase==='parse'?wait:()=>parse, addSource:wait
    });
    if(phase==='save') send('edit','options',{sqlOnly:{sql:'select 1'}});
    const action = phase==='save'?send('save'):send('open','id',phase==='history'?2:undefined);
    await started.promise;
    session.visit('elsewhere');
    release.resolve(phase==='parse'?parse:{ok:true,data:[]});
    await action;
    assert.equal(screen.model.q.id,null);
    assert.deepEqual(notices,[]);
  }
});

test('a denied field lookup keeps the saved SQL available without inventing editable fields',async()=>{
  const sql = 'SELECT * FROM T';
  const {screen,send} = await connected({
    query:()=>({ok:true,data:{id:'id',version:1,name:'Earlier',drift:[],sql}}),
    parse:()=>({ok:true,data:{design:{sources:[{alias:'T',table:['T']}]}}}),
    addSource:()=>({ok:false,status:403,data:{message:'Denied'}})
  });
  await send('open','id');
  assert.deepEqual(screen.model.q.sqlOnly,{sql,reason:'Denied'});
  assert.deepEqual(screen.model.q.sources,[]);
});

test('a rejected connection commit cannot be cancelled mid-publication or replace the active visit',async()=>{
  const started = Promise.withResolvers(), finish = Promise.withResolvers(), aborted = [];
  const {send,session,screen,notices} = await connected({
    postgres:async()=>({ok:true,data:{name:'Office',id:'pg'}}),
    commit(){started.resolve();return finish.promise;},
    outcome:()=>({ok:false}),abort:key=>aborted.push(key)
  });
  Object.assign(screen.form,{progress(){},close(){}});
  const attempt = send('handleConnection',{type:'connection.submit',key:'postgresql',name:'Office',postgres:{}});
  await started.promise;
  assert.equal(screen.committing,true);
  assert.equal(send('cancelOpening'),false);
  finish.resolve({ok:false});
  await attempt;
  assert.equal(screen.committing,false);
  assert.equal(session.snapshot().connectionId,'northstar');
  assert.match(notices.at(-1),/Could not confirm registration/);
  assert.deepEqual(aborted,['write-1']);
});
