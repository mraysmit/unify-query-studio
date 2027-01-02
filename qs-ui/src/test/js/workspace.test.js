import test from 'node:test';
import assert from 'node:assert/strict';
import {createSession} from '../../main/resources/META-INF/resources/js/application/session.js';
import {messageOf,parameterError} from '../../main/resources/META-INF/resources/js/adapters/http.js';
import {createWorkspace} from '../../main/resources/META-INF/resources/js/application/workspace.js';

function harness(api={},options={}) {
  const notices = [], cancelled = [];
  const writes = [], screen = {
    projectError: text=>{screen.error=text;}, busyProject:()=>{},
    toast: message=>notices.push(message), view:()=> 'design', editing:()=>false,
    askName:async()=> 'Report', closeBackstage(){}, closeSqlEditor(){}, render(){}, renderSidebar(){},
    opening(){}, opened(){}, isOpening:()=>true, connected(){}, tableNames(){},
    resetEditor(){}, markSelection(){},showAddTables(){},setCatalog(){},
    publishing(value){ screen.committing = value; },
    clearResults(text){ screen.cleared = text; },
    mark(){}, showSql(){}, showCompiled(){}, syncTools(){}, form:{configure(){}}, showStart(){}, refreshRows(){}, update(model){ screen.model = model; },
    recent(rows){ screen.rows = rows; }, keepVisuals(){}, sqlDraft:()=>!!screen.draftPending,
    acceptSql(sql){ screen.accepted = sql; }, showProject(){}, tidy(){}, restoreVisuals(){}, dispose(){}
  };
  const prefs = {use:()=>false,panels:()=>({}),collapsed:()=>false,rememberConnection(){},recent:()=>[],options:()=>options,lastConnection:()=>null,
    savePanels:()=>writes.push('panels'),saveOptions:()=>writes.push('options'),
    saveRecent:()=>writes.push('recent'),saveZoom:()=>writes.push('zoom')};
  const files = {recentProjects:async ()=>[{id:'p',name:'Private',queries:[{sql:'secret'}]}]};
  const server = () => ({
    exportProject: header=>({ok:true,data:{...header,queries:[]}}),publishProject:()=>({ok:true}),
    queries: async()=>({ok:true,data:[]}),catalog:async()=>({ok:true,data:{tables:[]}}),
    parse:async()=>({ok:true,data:{reason:'SQL only'}}),
    ...api,
    connections:async()=>({ok:true,data:[{id:'personal'},{id:'northstar',name:'Northstar',dialect:'sqlite'}]}),
    personal:async()=>({ok:true,data:{historyScope:'owner',enabled:true}})
  });
  const session = createSession();
  const controller = new AbortController();
  const services = {
    uuid:()=> '00000000-0000-4000-8000-000000000001', recall:()=>({}), messageOf,parameterError,
    preferences:prefs, files, server, schedule(fn,ms){ screen.delay = ms; screen.scheduled = fn; return screen.timer; },cancel(id){ cancelled.push(id); },
    signal:controller.signal,dispose:()=>controller.abort()
  };
  const workspace = createWorkspace(session,services,screen);
  const send = (type,...args)=>workspace.dispatch({type,args});
  return {workspace,session,send,writes,screen,notices,files,prefs,cancelled};
}

test('a temporary failure reopening a draft keeps the tab reference for another reload',async()=>{
  let token='previous';
  const {workspace,prefs,notices} = harness({editor:()=>({
    async resume(id, retry) { assert.equal(id,'previous'); retry?.(); return false; }
  })});
  Object.assign(prefs,{lastConnection:()=> 'northstar',draftId:()=>token,rememberDraft:id=>{token=id;}});
  await workspace.start();
  assert.equal(token,'previous');
  assert.match(notices.at(-1),/Reload to retry/);
});

test('the screen receives frozen display data and only the title and identity of each recent project',async()=>{
  const {workspace,send,screen} = harness();
  await workspace.start();
  await send('showRecentProjects');
  assert.deepEqual(screen.rows,[{id:'p',name:'Private'}]);
  assert.ok(Object.isFrozen(screen.rows[0]));
  assert.throws(()=>screen.model.q.sources.push({}),TypeError);
});

test('the settings of the account that signed in replace those of the last one before a database opens',async()=>{
  const {workspace,screen,prefs,send} = harness();
  const seen=[];
  let account='last';
  Object.assign(prefs,{
    use(next) { account=next; return true; },
    options:()=>({autoJoin:account!=='owner'}), panels:()=>({grid:account.length}), collapsed:()=>account==='owner',
    lastConnection() { seen.push(account); return null; }
  });
  screen.arrange=panes=>seen.push(panes);
  await workspace.start();
  assert.deepEqual(seen,[{panels:{grid:5},collapsed:true},'owner']);
  send('options',{});
  assert.equal(screen.model.options.autoJoin,false);
});

test('tour commands cannot write personal preferences even when sent directly',async()=>{
  const {workspace,send,writes,session} = harness();
  await workspace.start();
  await workspace.tour.keep();
  assert.deepEqual(workspace.tour.connections(),[{id:'northstar',name:'Northstar',dialect:'sqlite'}]);
  send('options',{autoJoin:false});
  send('panels',{});
  send('zoom',{});
  send('handleConnection',{type:'connection.clearRecent'});
  assert.deepEqual(writes,[]);
  await workspace.tour.restore();
  session.dispose();
});

test('a single editor intent marks and invalidates only the affected revisions, without UI follow-up',async()=>{
  const {session,send,screen} = await connected({grid:async(id,design,edit,revision)=>
    ({ok:true,data:{revision:revision+1,design:{...design,outputAllFields:edit.enabled}}})});
  send('edit','metadata',{description:'private note'});
  assert.equal(screen.model.dirty,true);
  assert.equal(session.snapshot().edit,1);
  assert.equal(session.snapshot().semantic,0);
  assert.equal(screen.delay,undefined);
  send('edit','addTypedColumn','');
  assert.equal(session.snapshot().edit,1);
  await send('edit','setOutputAll',true);
  assert.equal(session.snapshot().edit,2);
  assert.equal(session.snapshot().semantic,1);
  assert.match(screen.cleared,/refresh/);
  assert.equal(screen.delay,0);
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

/** Answers a Column Headings edit as the server does. */
const setHeadings = async(id,design,edit,revision)=>
  ({ok:true,data:{revision:revision+1,design:{...design,columnHeadings:edit.text ? edit.text.split(', ') : []}}});

test('an old compile cannot publish SQL while the server is accepting new headings',async()=>{
  const answer = Promise.withResolvers(), accept = Promise.withResolvers();
  const {send,screen} = await connected({
    compile:async(id,query,revision)=>({ok:true,data:{revision,
      targetSql:query.columnHeadings.length ? query.columnHeadings.join(', ') : await answer.promise}}),
    grid:async(...args)=>{ await accept.promise; return setHeadings(...args); }
  },{outputAllFields:true});
  const editing = send('edit','setHeadings',"'Shipped', 'Completed'");
  answer.resolve('Processing');
  await new Promise(resolve=>setImmediate(resolve));
  assert.equal(screen.model.compiled,null);
  accept.resolve();
  await editing;
  await screen.scheduled();
  assert.equal(screen.model.compiled.targetSql,"'Shipped', 'Completed'");
});

test('a compile remains valid if the pending grid edit leaves the design unchanged',async()=>{
  for (const response of [{ok:true,data:{changed:false,revision:0}}, {ok:false,data:{message:'Invalid edit'}}]) {
    const answer = Promise.withResolvers(), edit = Promise.withResolvers();
    const {send,screen} = await connected({
      compile:async(id,query,revision)=>({ok:true,data:{revision,targetSql:await answer.promise}}),
      grid:()=>edit.promise
    },{outputAllFields:true});
    const editing = send('edit','setHeadings','');
    answer.resolve('original');
    await new Promise(resolve=>setImmediate(resolve));
    assert.equal(screen.model.compiled,null);
    edit.resolve(response);
    await editing;
    await new Promise(resolve=>setImmediate(resolve));
    assert.equal(screen.model.compiled.targetSql,'original');
  }
});

test('a paused edit with an uncertain outcome cannot publish the previous SQL',async()=>{
  const answer = Promise.withResolvers(), paused = Promise.withResolvers();
  const {send,screen,session} = await connected({
    editor:unconfirmed,
    compile:async(id,query,revision)=>({ok:true,data:{revision,targetSql:await answer.promise}})
  },{outputAllFields:true});
  screen.syncDraft=state=>{ if (state==='paused') paused.resolve(); };
  const editing = send('edit','setHeadings',"'Shipped'");
  await paused.promise;
  answer.resolve('Processing');
  await new Promise(resolve=>setImmediate(resolve));
  assert.equal(screen.model.compiled,null);
  session.dispose();
  await editing;
});

test('Fill from data requests fresh headings and cannot replace a newer edit',async()=>{
  let next, asked;
  const {send,screen} = await connected({
    async compile(id,query,revision) {
      assert.deepEqual(query.columnHeadings,[]);
      asked?.();
      const columnHeadings = await next;
      return {ok:true,data:{columnHeadings,revision}};
    },
    grid:setHeadings
  },{outputAllFields:true});
  await send('edit','setHeadings','old');
  next = ['new','newer'];
  await send('fillHeadings');
  assert.deepEqual(screen.model.q.columnHeadings,['new','newer']);
  const reading = Promise.withResolvers(), answer = Promise.withResolvers();
  asked = reading.resolve;
  next = answer.promise;
  const pending = send('fillHeadings');
  await reading.promise;
  await send('edit','setHeadings','manual');
  answer.resolve(['late']);
  await pending;
  assert.deepEqual(screen.model.q.columnHeadings,['manual']);
});

async function connected(api,options) {
  const state = harness(api,options);
  await state.workspace.start();
  await state.send('handleConnection',{type:'connection.openRequested',key:'northstar'});
  assert.equal(state.session.snapshot().connectionId,'northstar');
  return state;
}
/** Replaces the query in SQL view and leaves the view, as the user does. */
async function write({send,screen},sql) {
  Object.assign(screen,{editing:()=>true,draft:()=>sql,original:()=>''});
  await send('applySql');
  screen.editing=()=>false;
}
/** What the server answers to a change it has stored. */
const kept = async intent=>({ok:true,changed:true,data:{grid:{sqlOnly:intent.sql ? {sql:intent.sql} : null}}});

test('continued typing during an outage is retained behind the first uncertain write',async()=>{
  const writes=[];
  const editor={
    async edit(intent) {
      writes.push(intent.pendingSql);
      if (writes.length===1) return {ok:false,retry:async()=>{
        writes.push('replayed');
        return kept(intent);
      }};
      return kept(intent);
    }
  };
  const {send,screen}=await connected({
    editor:()=>editor,
    parse:async()=>({ok:false,status:422,data:{message:'Incomplete SQL'}})
  });
  let text='SELECT ';
  screen.editing=()=>true;
  screen.draftPending=true;
  screen.draft=()=>text;
  screen.original=()=>'';
  send('draft');
  await screen.scheduled();
  await new Promise(resolve=>setImmediate(resolve));
  text='SELECT name FROM ';
  send('draft');
  await screen.scheduled();
  assert.deepEqual(writes,['SELECT ']);
  send('retryDraft');
  await new Promise(resolve=>setImmediate(resolve));
  assert.deepEqual(writes,['SELECT ','replayed',text]);
});

test('a lost save and receipt keep the editor dirty, then reconcile without a second create',async()=>{
  let created = 0, checked = 0;
  const state = await connected({
    createQuery(body,key) {
      assert.equal(body.sql,'select 1');
      assert.equal(key,'00000000-0000-4000-8000-000000000001');
      created++;
      return {ok:false,status:0};
    },
    receipt:key=>{
      assert.equal(key,'00000000-0000-4000-8000-000000000001');
      return ++checked === 1 ? {ok:false,status:503} : {ok:true,data:{id:'doc',version:1}};
    }
  });
  const {send,notices,screen} = state;
  await write(state,'select 1');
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
  const state = await connected({
    createQuery(body){ posted.resolve(body);return answer.promise; }
  });
  const {screen,send} = state;
  await write(state,'select 2');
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
    const state = await connected({
      query:()=>({ok:true,data:query}), createQuery:wait, versions:wait,
      parse:phase==='parse'?wait:phase==='save'?()=>({ok:true,data:{reason:'SQL only'}}):()=>parse, addSource:wait
    });
    const {session,screen,send,notices} = state;
    if(phase==='save') await write(state,'select 1');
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
  assert.deepEqual(aborted,['00000000-0000-4000-8000-000000000001']);
});

test('a disposed designer ignores a registration response even when transport finishes',async()=>{
  const response = Promise.withResolvers(), progress = [];
  const {session,send,screen} = await connected({postgres:()=>response.promise});
  screen.form.progress = x=>progress.push(x);
  const attempt=send('handleConnection',{type:'connection.submit',key:'postgresql',postgres:{},name:'Orders'});
  session.dispose();
  response.resolve({ok:true,data:{id:'added'}});
  await attempt;
  assert.equal(screen.model.conn.id,'northstar');
  assert.deepEqual(progress,['Checking the connection…']);
});

test('late refresh and rename replies cannot cross a database switch, even back to the same ID',async()=>{
  const deferred = Promise.withResolvers();
  let first = true;
  const {send,screen,notices} = await connected({
    catalog:()=>first ? {ok:true,data:{tables:[]}} : deferred.promise,
    queries:()=>({ok:true,data:[{id:'q',name:'Old',connectionId:'northstar'}]}),
    query:()=>deferred.promise,
    grid:()=>deferred.promise
  });
  first=false;
  const refresh = send('loadCatalog');
  const rename = send('keepName','q','New');
  first=true;
  await send('handleConnection',{type:'connection.openRequested',key:'personal'});
  await send('handleConnection',{type:'connection.openRequested',key:'northstar'});
  deferred.resolve({ok:false,data:{message:'Old target'}});
  assert.equal(await refresh,false);
  await rename;
  assert.equal(screen.model.saved[0].name,'Old');
  assert.deepEqual(notices,[]);
});

test('an old import cannot replace an editor changed during read, parse or unsaved decision',async()=>{
  for(const phase of ['read','parse','confirm']){
    const started = Promise.withResolvers(), done = Promise.withResolvers();
    const pause = async response=>{ started.resolve();await done.promise;return response; };
    const {session,send,screen,files} = await connected({
      parse:()=>{ const value={ok:true,data:{representable:false,reason:'SQL only'}};
        return phase==='parse' ? pause(value) : value; }
    });
    files.readText = ()=>phase==='read'?pause('select 1'):'select 1';
    screen.unsaved = ()=>started.resolve();
    send('edit','metadata',{name:'Work'});
    const importing=send('importSql',{name:'Other.sql'});
    await started.promise;
    session.replaceEditor();
    if(phase==='confirm') send('answer',session.snapshot().prompt.id,'discard');
    done.resolve();
    await importing;
    assert.equal(screen.model.q.name,'Work');
  }
});

test('cancelling a project name, or a required query save, keeps the document in place',async()=>{
  const state = await connected({}), {send,screen,session} = state;
  screen.nameProject = async()=>null;
  await send('createProject');
  assert.equal(screen.model.project,null);
  await write(state,'select 3');
  screen.askName = async()=>null;
  await send('saveProject');
  assert.equal(screen.model.dirty,true);
  screen.unsaved = (draft,allowed,id)=>send('answer',id,'save');
  await send('newQuery');
  assert.equal(session.snapshot().prompt,null);
  assert.equal(screen.model.q.sqlOnly.sql,'select 3');
});

test('unsuccessful candidate release is reported on both save failure and project close',async()=>{
  const api = {
    revision:()=>({ok:true,data:{revision:1}}),closeProject:()=>({ok:false})
  };
  const {send,screen,files,notices} = await connected(api);
  screen.nameProject = async()=> 'Work';
  files.download=()=>{ throw Error('refused'); };
  await send('saveProject');
  assert.match(screen.error,/Could not save/);
  assert.match(notices.at(-1),/temporary project/);
  const start=harness(api);
  start.screen.nameProject=screen.nameProject;
  await start.workspace.start();
  await start.send('createProject');
  assert.equal(start.screen.model.project.name,'Work');
  start.send('closeProject');
  await new Promise(resolve=>setImmediate(resolve));
  assert.equal(start.screen.model.project,null);
  assert.match(start.notices.at(-1),/temporary project/);
});

test('saving a project detaches its query from the standalone editor',async()=>{
  const writes = [];
  let serial = 0;
  const state = await connected({
    revision:()=>({ok:true,data:{revision:0}}),
    editor:()=>{
      const id = ++serial;
      return keeping(command=>{
        writes.push([id,command.action,command.name]);
        return {ok:true,data:command.name ? {queryId:'new',version:1} : {prompt:'NAME'}};
      },{prompt:()=>writes.length === 1 ? 'NAME' : null});
    }
  });
  const {send,screen,files} = state;
  screen.nameProject = async()=> 'Work';
  screen.askName = async()=> 'Cities';
  screen.endProgress = ()=>{};
  files.download = ()=>{};
  await send('saveProject');
  assert.equal(screen.model.project.name,'Work');
  await write(state,'select 3');
  await send('save');
  assert.deepEqual(writes,[[2,'SAVE',undefined],[2,'SAVE','Cities']]);
  assert.equal(screen.model.q.id,'new');
});

/** An editor whose server keeps every change, and answers each command with what `answer` returns. */
const keeping = (answer,more) => ({prompt:()=>null,current:()=>null,token:()=>'here',edit:kept,send:async command=>answer(command),...more});
/** The answer to opening a query that only SQL can show. */
const opened = (more={}) => ({ok:true,data:{queryId:'doc',draft:{sql:'select 1'},version:1,name:'Theirs',drift:[],
  grid:{sqlOnly:{sql:'select 1',reason:'SQL only'}},...more}});
const blank = {sources:[],joins:[],columns:[],criteria:[{},{}]};

/** A shared connection, with a separate revision and token for each editor. */
async function tabGroup({close,restore,editor,api={},token}={}) {
  let serial=0;
  const group={current:()=>({id:'group'}),restore,close:close ?? (async()=>({ok:true,data:{unsaved:[]}}))};
  const state=harness({...api,workspace:()=>group,editor:(_connection,_uuid,_flags,owner)=>{
    assert.equal(owner,group);
    const view={id:'e'+ ++serial,revision:1,dirty:false};
    return keeping(()=>({ok:true,data:view}),{
      token:()=> 'group/'+view.id,current:()=>view,ensure:async()=>({ok:true,data:view}),
      ...editor?.(view)
    });
  }});
  Object.assign(state.prefs,{lastConnection:()=> 'northstar',draftId:()=>token,rememberDraft:value=>{state.token=value;}});
  Object.assign(state.screen,{captureVisuals:()=>({}),showTabs:tabs=>{state.tabs=tabs;},running(){},closeTables(){}});
  await state.workspace.start();
  return state;
}

test('tab group keeps every tab if a close is refused or a revision changed',async()=>{
  const replies=[{ok:false,data:{message:'Unavailable'}},{ok:true,data:{unsaved:['e1']}},{ok:true,data:{unsaved:[]}}];
  const state=await tabGroup({close:async entries=>{
    assert.deepEqual(entries,[{id:'e1',revision:1,discard:true}]);
    return replies.shift();
  }});
  const {send,notices}=state;
  await send('newQuery');
  await send('closeQuery','e1');
  assert.equal(notices.at(-1),'Unavailable');
  assert.equal(state.tabs.items.length,2);
  await send('closeQuery','e1');
  assert.match(notices.at(-1),/query changed/);
  assert.equal(state.tabs.items.length,2);
  await send('closeQuery','e1');
  assert.equal(state.tabs.active,'e2');
  assert.deepEqual(state.tabs.items.map(t=>t.key),['e2']);
});

test('tab group refuses to switch when the current editor cannot be confirmed',async()=>{
  const state=await tabGroup({editor:()=>({ensure:async()=>({ok:false,data:{message:'Try again'}})})});
  await state.send('newQuery');
  await state.send('open','other');
  await state.send('closeQuery','all');
  assert.deepEqual(state.notices,['Try again','Try again','Try again']);
  assert.equal(state.tabs.active,'e1');
});

test('tab group keeps the last source fields on a failed refresh and updates only the matching query on retry',async()=>{
  const design={...blank,sources:[{alias:'A',table:['queries','doc']},{alias:'B',table:['Customers']}]};
  const fields={A:[{name:'city'}],B:[{name:'name'}]};
  let online=false;
  const state=await tabGroup({
    api:{parse:async()=>({ok:true,data:{fields}}),addSource:async(_id,_query,source)=>{
      assert.deepEqual(source,{query:'doc'});
      return online ? {ok:true,data:{fields:[{name:'country'}]}} : {ok:false,data:{message:'Refresh unavailable'}};
    }},
    editor:()=>({send:async({queryId})=>queryId==='joined' ?
      opened({queryId,name:'Joined',grid:{design,lastColumn:0}}) : opened()})
  });
  const {send,screen,notices}=state;
  await send('open','joined');
  await send('open','doc');
  for (online of [false,true]) {
    assert.equal(await send('save'),true);
    await send('open','joined');
    assert.deepEqual(screen.model.q.sources.map(s=>s.fields[0].name),[online ? 'country' : 'city','name']);
    await send('open','doc');
  }
  assert.ok(notices.includes('Refresh unavailable'));
  state.session.dispose();
});

test('tab group project export skips clean tabs and stops at a refused save',async()=>{
  const state=await tabGroup({editor:()=>({send:async({action})=>
    action==='SAVE' ? {ok:false,data:{message:'Cannot save'}} : opened()})});
  const {send,screen}=state;
  await send('open','doc');
  await write(state,'select 9');
  await send('newQuery');
  screen.nameProject=()=>assert.fail('offered to export an unsaved project');
  await send('saveProject');
  assert.equal(state.tabs.active,'e2');
  assert.equal(screen.model.dirty,true);
  assert.equal(state.notices.at(-1),'Cannot save');
});

test('tab group reschedules an interrupted compile when returning from a tour',async()=>{
  const state=await tabGroup();
  const {workspace,screen}=state;
  screen.timer='pending';
  await write(state,'select 7');
  await workspace.tour.keep();
  screen.scheduled=null;
  await workspace.tour.restore();
  assert.equal(typeof screen.scheduled,'function');
  await screen.scheduled();
  assert.equal(screen.model.q.sqlOnly.sql,'select 7');
  assert.equal(screen.model.dirty,true);
});

test('tab group warns before unloading if the only unfinished SQL is in the background',async()=>{
  const state=await tabGroup();
  state.screen.draftPending=true;
  state.screen.draft=()=> 'select (';
  state.screen.resetEditor=()=>{state.screen.draftPending=false;};
  await state.send('newQuery');
  assert.equal(state.screen.draftPending,false);
  assert.equal(state.screen.model.dirty,false);
  assert.equal(state.send('shouldWarn'),true);
});

test('tab group preserves the recovery token after a temporary failure and accepts an empty workspace',async()=>{
  const failed=await tabGroup({token:'group/e1',restore:async()=>({ok:false,status:503})});
  assert.equal(failed.token,'group/e1');
  assert.match(failed.notices.at(-1),/Reload to retry/);
  const empty=await tabGroup({token:'group/',restore:async()=>({ok:true,data:{editors:[]}})});
  assert.deepEqual(empty.tabs,{items:[],active:null});
  assert.equal(empty.token,'group/');
  await empty.send('newQuery');
  assert.equal(empty.tabs.active,'e1');
});

test('tab group keeps an uncertain save with its owner until the receipt confirms it',async()=>{
  let confirmed=false, attempts=0;
  const state=await tabGroup({
    api:{receipt:async()=>confirmed ? {ok:true,data:{id:'doc',version:2}} : {ok:false,status:503}},
    editor:()=>({resume:async()=>true,send:async({action})=>{
      if (action==='OPEN') return opened();
      if (action==='SAVE') { attempts++; return {ok:false,status:0}; }
      return {ok:true};
    }})
  });
  const {send,screen,notices}=state;
  await send('open','doc');
  await write(state,'select 5');
  assert.equal(await send('save'),false);
  await send('selectQuery','e1');
  assert.match(notices.at(-1),/Save not confirmed/);
  assert.equal(state.tabs.active,'e2');
  confirmed=true;
  assert.equal(await send('saveTab','e2'),true);
  assert.equal(attempts,1);
  assert.equal(screen.model.q.version,2);
  await send('selectQuery','e1');
  assert.equal(state.tabs.active,'e1');
});

test('Save names the query and how it is shown, and leaves its SQL to the server',async()=>{
  const sent=[];
  let prompt=null;
  const state=await connected({
    editor:()=>keeping(command=>{
      sent.push(command);
      prompt=command.name ? null : 'NAME';
      return {ok:true,data:{queryId:'doc',version:1}};
    },{prompt:()=>prompt,async edit(intent) { sent.push(intent); return kept(intent); }})
  });
  const {send,screen}=state;
  screen.timer='due';
  await write(state,'select 1');
  send('edit','metadata',{description:'Ones'});
  assert.equal(await send('save'),true);
  const layout={sources:{},byId:{}};
  assert.deepEqual(sent,[{sql:'select 1',layout},{title:'Untitled query',description:'Ones',pendingSql:undefined,layout},
    {action:'SAVE'},{action:'SAVE',name:'Report',layout:{sources:{}}}]);
  assert.equal(screen.model.dirty,false);
});

test('Save first gives the server a change it refused, and stops if it refuses it again',async()=>{
  const actions=[];
  let refuse=false;
  const state=await connected({
    editor:()=>keeping(({action})=>{ actions.push(action); return {ok:true,data:{queryId:'doc',version:1}}; },
      {async edit(intent) { actions.push('keep'); return refuse ? {ok:false,data:{message:'Too long'}} : kept(intent); }})
  });
  const {send,screen,notices}=state;
  await write(state,'select 1');
  refuse=true;
  await send('edit','metadata',{name:'Much too long'});
  await screen.scheduled();
  assert.equal(await send('save'),false);
  assert.deepEqual([actions.splice(0),notices.at(-1)],[['keep','keep','keep'],'Too long']);
  refuse=false;
  assert.equal(await send('save'),true);
  assert.deepEqual(actions,['keep','SAVE','SAVE']);
  assert.equal(screen.model.dirty,false);
});

test('New over a changed saved query asks first, and Save & continue saves that query',async()=>{
  const editors=[], asked=[];
  const state=await connected({
    editor:()=>{
      const seen=[];
      editors.push(seen);
      return keeping(({action})=>{ seen.push(action); return opened(); });
    }
  });
  const {send,screen}=state;
  screen.unsaved=(draft,allowed,id)=>{ asked.push(allowed); send('answer',id,'save'); };
  await send('open','doc');
  await write(state,'select 2');
  await send('newQuery');
  assert.deepEqual(asked,[true]);
  assert.deepEqual(editors[1],['OPEN','SAVE']);
  assert.equal(screen.model.q.id,null);
});

test('after a save conflict the server saves its own copy of the work as a new query',async()=>{
  const seen=[];
  const state=await connected({
    editor:()=>keeping(({action,name})=>{
      seen.push([action,name]);
      if (action==='SAVE') return {ok:false,status:409,data:{message:'Newer',current:{id:'doc',version:2,author:'bob'}}};
      return opened(action==='SAVE_AS' ? {queryId:'copy'} : {});
    })
  });
  const {send,screen}=state;
  screen.conflict=async()=> 'copy';
  await send('open','doc');
  await write(state,'select 2');
  await send('save');
  assert.deepEqual(seen,[['OPEN',undefined],['SAVE','Theirs'],['SAVE_AS','Theirs (copy)']]);
  assert.equal(screen.model.q.id,'copy');
  assert.equal(screen.model.q.name,'Theirs (copy)');
});

test('editing while the server is asked to save cannot mark newer SQL saved',async()=>{
  const pending=Promise.withResolvers(), started=Promise.withResolvers(), actions=[];
  const state=await connected({
    editor:()=>keeping(({action})=>{
      actions.push(action);
      started.resolve();
      return pending.promise;
    })
  });
  const {send,screen}=state;
  await write(state,'select 1');
  const saved=send('save');
  await started.promise;
  await write(state,'select 2');
  pending.resolve({ok:true});
  assert.equal(await saved,false);
  assert.equal(screen.model.dirty,true);
  assert.equal(screen.model.q.sqlOnly.sql,'select 2');
  assert.deepEqual(actions,['SAVE']);
});

test('renaming the open query keeps its unsaved changes and moves its editor on to the renamed version',async()=>{
  const row={id:'doc',version:1,name:'Original',connectionId:'northstar',sql:'select 1'};
  const seen=[];
  const state=await connected({
    queries:async()=>({ok:true,data:[{...row}]}),query:async()=>({ok:true,data:{...row}}),
    saveQuery:async()=>({ok:true,data:{version:++row.version}}),
    editor:()=>keeping(({action})=>{ seen.push(action); return opened({version:row.version,name:row.name}); })
  });
  const {send,screen}=state;
  screen.rename=()=>{};
  await send('open','doc');
  await write(state,'select 2');
  await send('keepName','doc','Renamed');
  await send('save');
  assert.deepEqual(seen,['OPEN','RENAMED','SAVE']);
  assert.equal(screen.model.q.sqlOnly.sql,'select 2');
  assert.equal(screen.model.q.name,'Renamed');
});

test('a single editor resolves the pending decision before replacing a design',async()=>{
  for (const choice of ['discard','save',null]) {
    const actions=[];
    let prompt=null;
    const state=await connected({editor:()=>keeping(({action})=>{
      actions.push(action);
      prompt=action==='NEW' && actions.length===1 ? 'UNSAVED' : null;
      return {ok:true,data:{queryId:'saved',version:1}};
    },{prompt:()=>prompt})});
    await write(state,'select 1');
    const {screen,send}=state;
    screen.unsaved=(_,allowed,id)=>send('answer',id,choice);
    await send('newQuery');
    assert.equal(screen.model.dirty,choice===null);
    assert.deepEqual(actions,choice==='save' ? ['NEW','CANCEL','SAVE','SAVE','NEW'] :
      ['NEW',choice==='discard' ? 'DISCARD' : 'CANCEL']);
  }
});

test('a single editor keeps its changes when the discard or save is refused',async()=>{
  for (const choice of ['discard','save']) {
    let prompt=null;
    const state=await connected({editor:()=>keeping(({action})=>{
      prompt=action==='NEW' ? 'UNSAVED' : null;
      return ['SAVE','DISCARD'].includes(action) ? {ok:false,data:{message:'Refused'}} : {ok:true};
    },{prompt:()=>prompt})});
    const {screen,send}=state;
    if (choice==='save') await write(state,'select 1');
    screen.unsaved=(_,allowed,id)=>{
      assert.equal(allowed,choice==='save');
      send('answer',id,choice);
    };
    await send('newQuery');
    assert.equal(state.notices.at(-1),'Refused');
  }
});

test('close all also closes read-only tables in a single-editor session',async()=>{
  const {send,screen}=await connected();
  let closed=false;
  screen.closeTables=()=>{closed=true;};
  await send('closeQuery','all');
  assert.equal(closed,true);
});

test('tab group refuses a database switch if closing its editors fails',async()=>{
  const state=await tabGroup({close:async()=>({ok:false,data:{message:'Reload the workspace'}})});
  await state.send('handleConnection',{type:'connection.openRequested',key:'personal'});
  assert.equal(state.notices.at(-1),'Reload the workspace');
  assert.equal(state.session.snapshot().connectionId,'northstar');
  assert.equal(state.screen.committing,false);
  assert.equal(state.tabs.active,'e1');
});

test('tab group never closes another editor when selecting its unsaved tab fails',async()=>{
  const checks=[true,false,true,false];
  const state=await tabGroup({editor:()=>({ensure:async()=>({ok:checks.shift(),data:{message:'No connection'}})}),
    close:async()=>assert.fail('closed an unconfirmed tab')});
  await write(state,'select 1');
  await state.send('newQuery');
  assert.equal(state.send('shouldWarn'),true);
  state.screen.unsaved=()=>assert.fail('asked about the wrong tab');
  // Confirming the group checks the foreground editor, then selects the first dirty tab.
  await state.send('saveTab','e1');
  await state.send('closeQuery','e1');
  assert.deepEqual(state.notices,['No connection','No connection']);
  assert.equal(state.tabs.active,'e2');
});

test('a single editor ignores a discard choice if the query changed while the prompt was open',async()=>{
  const asked=Promise.withResolvers();
  let prompt=null;
  const state=await connected({editor:()=>keeping(({action})=>{
    assert.equal(action,'NEW');
    prompt='UNSAVED';
    return {ok:true};
  },{prompt:()=>prompt})});
  await write(state,'select 1');
  state.screen.unsaved=(_,allowed,id)=>asked.resolve(id);
  const creating=state.send('newQuery');
  const id=await asked.promise;
  await write(state,'select 2');
  state.send('answer',id,'discard');
  await creating;
  assert.equal(state.screen.model.q.sqlOnly.sql,'select 2');
  assert.equal(state.screen.model.dirty,true);
});

test('discard applies only to the draft that raised the New prompt',async()=>{
  const started=Promise.withResolvers(), released=Promise.withResolvers();
  let prompt=null;
  const state=await connected({
    editor:()=>keeping(async({action})=>{
      if(action==='NEW') prompt='UNSAVED';
      if(action==='DISCARD') {
        started.resolve();
        await released.promise;
        prompt=null;
      }
      return {ok:true};
    },{prompt:()=>prompt})
  });
  const {send,screen}=state;
  await write(state,'select 1');
  screen.unsaved=(_,allowed,id)=>send('answer',id,'discard');
  const creating=send('newQuery');
  await started.promise;
  await write(state,'select 2');
  released.resolve();
  await creating;
  assert.equal(screen.model.q.sqlOnly?.sql,'select 2');
  assert.equal(screen.model.dirty,true);
});

test('a new query starts on the server with the option to output all fields',async()=>{
  const seen=[];
  const state=await connected({
    compile:async(id,query,revision)=>({ok:true,data:{revision}}),
    editor:(connection,uuid,outputAllFields)=>{
      seen.push(outputAllFields);
      return keeping(({action,...rest})=>{ seen.push([action,rest]); return {ok:true}; });
    }
  },{outputAllFields:true});
  await state.send('newQuery');
  assert.deepEqual(seen,[true,['NEW',{outputAllFields:true}]]);
  assert.equal(state.screen.model.q.outputAllFields,true);
});

test('an opened query uses the columns the server gave it, so that edits name the right ones',async()=>{
  const sent=[], design={...blank,sources:[{alias:'C',table:['Customers']}],columns:[{id:'k7',table:'C',field:'city'}]};
  const fields={C:[{name:'city',type:'VARCHAR'}]};
  const {send,screen}=await connected({
    parse:async()=>({ok:true,data:{design:{...design,columns:[{id:'k1',table:'C',field:'city'}]},fields,lastColumn:1}}),
    compile:async(id,query,revision)=>({ok:true,data:{revision}}),
    editor:()=>keeping(()=>opened({draft:{sql:'select city',layout:{sources:{C:{x:7,y:8}}}},grid:{design,lastColumn:9}}),
      {async edit(intent) { sent.push(intent); return {ok:true,changed:true,data:{grid:{design:{...design,totals:true},lastColumn:9}}}; }})
  });
  await send('open','doc');
  assert.equal(screen.model.q.columns[0].id,'k7');
  assert.deepEqual([screen.model.q.sources[0].x,screen.model.q.sources[0].fields[0].name],[7,'city']);
  assert.equal(screen.model.dirty,false);
  await send('edit','toggleTotals');
  assert.deepEqual(sent,[{edit:{action:'TOTALS',lastColumn:9},layout:{sources:{C:{x:7,y:8}},byId:{}}}]);
  assert.equal(screen.model.q.totals,true);
});

test('an earlier version opens as unsaved work the server already holds',async()=>{
  const seen=[], remembered=[];
  const state=await connected({
    editor:()=>keeping(({action,version})=>{ seen.push([action,version]);
      return version===9 ? {ok:false,status:404,data:{message:'Version 9 is no longer available.'}} : opened({version:4}); })
  });
  state.prefs.rememberDraft=place=>remembered.push(place);
  await state.send('open','doc',2);
  assert.deepEqual(seen,[['OPEN',2]]);
  assert.deepEqual([state.screen.model.q.version,state.screen.model.dirty,remembered.at(-1)],[4,true,'here']);
  assert.match(state.notices.at(-1),/Version 2 is open/);
  state.screen.unsaved=(_,allowed,id)=>state.send('answer',id,'discard');
  await state.send('open','doc',9);
  assert.equal(state.notices.at(-1),'Version 9 is no longer available.');
  assert.equal(state.screen.model.q.version,4);
});

test('SQL is applied on the server first, and what the user did meanwhile stays',async()=>{
  const answer=Promise.withResolvers(), started=Promise.withResolvers(), sent=[];
  const source={alias:'C',table:['Customers']}, fields={C:[{name:'city',type:'VARCHAR'}]};
  const state=await connected({
    parse:async()=>({ok:true,data:{design:{...blank,sources:[source],columns:[{id:'k1',table:'C',field:'city'}]},fields,lastColumn:1}}),
    editor:()=>keeping(null,{async edit(intent) {
      sent.push(intent);
      if (sent.length===2) { started.resolve(); await answer.promise; }
      return intent.sql ? {ok:true,changed:true,data:{grid:{design:{...blank,sources:[source],
        columns:[{id:'k'+sent.length,table:'C',field:'city'}]},lastColumn:sent.length}}} : kept(intent);
    }})
  });
  const {send,screen}=state;
  await write(state,'select city from customers');
  Object.assign(screen,{editing:()=>true,draft:()=>'select C.city from customers C'});
  const applying=send('applySql');
  await started.promise;
  assert.equal(screen.model.q.columns[0].id,'k1');
  send('edit','position','C',300,200);
  send('edit','metadata',{name:'Towns'});
  screen.draft=()=>'select C.city from customers C where';
  answer.resolve();
  await applying;
  const {q}=screen.model;
  assert.deepEqual([q.columns[0].id,q.nextColumn,q.sources[0].x,q.name],['k2',2,300,'Towns']);
  // Newer text is not applied yet, so SQL view stays open with it.
  assert.equal(screen.accepted,'select C.city from customers C');
});

test('SQL the server refuses, or that a design change overtakes, stays in SQL view',async()=>{
  const reply=Promise.withResolvers();
  let refuse=true;
  const state=await connected({
    editor:()=>keeping(null,{edit:async intent=>{
      if (intent.edit) return reply.promise;
      return refuse ? {ok:false,data:{message:'No such field'}} : kept(intent);
    }})
  });
  const {send,screen,notices}=state;
  screen.closeSqlEditor=()=>{ screen.closed=true; };
  await write(state,'select 1');
  assert.equal(notices.at(-1),'No such field');
  refuse=false;
  screen.editing=()=>true;
  const parsing=send('applySql');
  const totals=send('edit','toggleTotals');
  reply.resolve({ok:true,changed:true,data:{grid:{design:{...blank,totals:true},lastColumn:0}}});
  await Promise.all([parsing,totals]);
  assert.equal(screen.closed,undefined);
  assert.equal(screen.model.q.totals,true);
});

test('imported SQL reaches the server before it takes the place of the open query',async()=>{
  const sent=[], remembered=[];
  let refuse=true;
  const {send,screen,files,prefs,notices}=await connected({
    editor:()=>keeping(null,{async edit(intent) { sent.push(intent); return refuse ? {ok:false,data:{message:'Not now'}} : kept(intent); }})
  });
  prefs.rememberDraft=place=>remembered.push(place);
  files.readText=()=>'select 1';
  await send('importSql',{name:'Ones.sql'});
  assert.deepEqual([notices.at(-1),screen.model.q.name,screen.model.dirty],['Not now','Untitled query',false]);
  refuse=false;
  await send('importSql',{name:'Ones.sql'});
  assert.deepEqual(sent.at(-1),{sql:'select 1',title:'Ones'});
  assert.deepEqual([screen.model.q.name,screen.model.q.sqlOnly.sql,screen.model.dirty],['Ones','select 1',true]);
  assert.equal(remembered.at(-1),'here');
});

test('an import on its way to the server gives way to another query opened meanwhile',async()=>{
  const started=Promise.withResolvers(), stored=Promise.withResolvers();
  const {session,send,screen,files}=await connected({
    editor:()=>keeping(null,{edit() { started.resolve(); return stored.promise; }})
  });
  files.readText=()=>'select 1';
  const importing=send('importSql',{name:'Ones.sql'});
  await started.promise;
  session.replaceEditor();
  stored.resolve(await kept({sql:'select 1'}));
  await importing;
  assert.equal(screen.model.q.name,'Untitled query');
});

test('SQL is imported into a project without replacing the document',async()=>{
  const {send,screen,files}=await connected({revision:()=>({ok:true,data:{revision:0}})});
  screen.nameProject=async()=>'Work';
  screen.endProgress=()=>{};
  files.download=()=>{};
  await send('saveProject');
  files.readText=()=>'select 1';
  await send('importSql',{name:'Ones.sql'});
  assert.equal(screen.model.project.name,'Work');
  assert.deepEqual([screen.model.q.name,screen.model.q.sqlOnly.sql,screen.model.dirty],['Ones','select 1',true]);
});

test('a rapid sequence of edits waits for the server and cannot overwrite another editor',async()=>{
  const start=Promise.withResolvers(),reply=Promise.withResolvers(),seen=[];
  const {session,screen,send}=await connected({grid:async(id,design,edit,revision)=>{
    seen.push([id,edit.action,revision]);
    start.resolve();
    return reply.promise;
  }});
  const first=send('edit','toggleTotals');
  const second=send('edit','toggleTotals');
  assert.equal(screen.model.q.totals,false);
  assert.ok(first instanceof Promise);
  await start.promise;
  session.replaceEditor();
  reply.resolve({ok:true,data:{revision:1,design:{totals:true,columns:[],criteria:[{},{}]}}});
  await Promise.all([first,second]);
  assert.deepEqual(seen,[['northstar','TOTALS',0]]);
  assert.equal(screen.model.q.totals,false);
});

test('server owns typed expressions, joins and parameter declarations in a connected editor',async()=>{
  const messages=[];
  const {send,screen}=await connected({
    grid:async(id,design,edit,revision)=>{
      messages.push([edit.action,revision]);
      if(edit.action==='TYPE') design.columns=[{id:'k1',expression:'33',alias:'Amount',show:true}];
      if(edit.action==='PARAMETER') design.parameterTypes={n:'INTEGER'};
      if(edit.action==='JOIN') design.joins=[{type:'INNER',left:edit.left,right:edit.right}];
      return {ok:true,data:{design,revision:revision+1}};
    }
  });
  await Promise.all([
    send('edit','addTypedColumn','Amount: 33'),
    send('edit','declareParameter','n','INTEGER'),
    send('edit','addJoin',{source:'C',column:'id'},{source:'O',column:'id'})
  ]);
  assert.deepEqual(messages,[['TYPE',0],['PARAMETER',1],['JOIN',2]]);
  assert.equal(screen.model.q.columns[0].alias,'Amount');
  assert.equal(screen.model.q.joins[0].type,'INNER');
  assert.deepEqual(screen.model.q.parameterTypes,{n:'INTEGER'});
});

test('the next grid request preserves the ID high water mark and omits UI properties',async()=>{
  const sent=[];
  const {send}=await connected({grid:async(id,design,edit,revision)=>{
    sent.push(structuredClone({design,edit}));
    design.columns=revision===0 ? [{id:'k4',field:'city',table:'C',show:true}] : [];
    return {ok:true,data:{design,lastColumn:8,revision:revision+1}};
  }});
  await send('edit','addColumns','C',['city']);
  send('edit','width','k4',173);
  await send('edit','removeColumn','k4');
  await send('edit','insertColumn',null);
  assert.equal(sent[2].edit.lastColumn,8);
  assert.equal(Object.hasOwn(sent[1].design.columns[0],'width'),false);
});

test('an unchanged grid revision preserves the results and clean state without an error',async()=>{
  const {session,send,notices,screen}=await connected({
    grid:async(id,design,edit,revision)=>({ok:true,data:{design,revision,changed:false}})
  });
  await send('edit','moveColumn','k1','k1');
  assert.equal(session.snapshot().semantic,0);
  assert.equal(screen.model.dirty,false);
  assert.deepEqual(notices,[]);
});

test('leaving while a grid edit is in flight warns before its acknowledgement',async()=>{
  const reply=Promise.withResolvers();
  const {send}=await connected({grid:()=>reply.promise});
  const changing=send('edit','toggleTotals');
  const warned=send('shouldWarn');
  reply.resolve({ok:true,data:{changed:false,revision:0}});
  await changing;
  assert.equal(warned,true);
  assert.ok(!send('shouldWarn'));
});

test('field and total menus share a scoped lookup, drop stale replies and retry after failure',async()=>{
  const delayed=Promise.withResolvers(), requests=[];
  const source={alias:'C',table:['Customers']};
  const data={qualified:['C.city'],sources:[{alias:'C',fields:['city'],totals:{city:['COUNT']}}],expression:['AVG'],other:[]};
  const {session,send,notices}=await connected({choices:async(id,sources)=>{
    requests.push([id,sources]);
    if(requests.length===1) return delayed.promise;
    if(requests.length===2) return {ok:false,data:{message:'Unavailable'}};
    return {ok:true,data};
  }});
  send('edit','applyDesign',{joins:[],columns:[]},[{...source,fields:[{name:'city'},{name:'other'}]}]);
  const pending=send('fieldChoices',null);
  assert.equal(send('gridChoices'),null);
  assert.deepEqual(requests,[['northstar',[source]]]);
  session.replaceEditor();
  delayed.resolve({ok:true,data});
  assert.equal(await pending,undefined);
  assert.equal(await send('fieldChoices',null),undefined);
  assert.equal(notices.at(-1),'Unavailable');
  assert.deepEqual(await send('fieldChoices',{table:'C'}),['city']);
  assert.deepEqual(await send('fieldChoices',null),['C.city']);
  assert.deepEqual(send('gridChoices'),data);
  assert.equal(requests.length,3);
  send('edit','applyDesign',{joins:[],columns:[]},[source,{alias:'O',table:['Orders'],fields:[]}]);
  await send('fieldChoices',null);
  assert.equal(requests.length,4);
});

test('returning to an earlier set of sources can retry a lookup invalidated during SQL editing',async()=>{
  const delayed=Promise.withResolvers();
  let calls=0;
  const {send}=await connected({choices:async()=>{
    if(++calls===1) return delayed.promise;
    return {ok:true,data:{sources:[],qualified:['C.city']}};
  }});
  const view={joins:[],columns:[]}, source={alias:'C',table:['Customers']};
  send('edit','applyDesign',view,[source]);
  const pending=send('fieldChoices',null);
  send('edit','applyDesign',view,[]);
  delayed.resolve({ok:true,data:{sources:[],qualified:['C.name']}});
  assert.equal(await pending,undefined);
  send('edit','applyDesign',view,[source]);
  assert.deepEqual(await send('fieldChoices',null),['C.city']);
});

test('queued sources cannot start or apply after the active editor changes',async()=>{
  const deferred=Promise.withResolvers(),calls=[];
  const {send,screen,session,notices}=await connected({grid:(id,design,edit)=>{
    calls.push(edit.action);
    return deferred.promise;
  }});
  const first=send('addSource',{table:['Customers']});
  const second=send('addSource',{table:['Orders']});
  const rename=send('renameSource','Customers','Buyers');
  session.replaceEditor();
  deferred.resolve({ok:false,data:{message:'Previous editor'}});
  await Promise.all([first,second]);
  assert.equal(await rename,false);
  assert.deepEqual(calls,['ADD_SOURCE']);
  assert.deepEqual(screen.model.q.sources,[]);
  assert.deepEqual(notices,[]);
});

test('the demo can start while an edit is on its way, and waits for that edit first',async()=>{
  const reply=Promise.withResolvers();
  const {workspace,send,screen}=await connected({grid:()=>reply.promise});
  screen.busy=()=>false;
  const changing=send('edit','toggleTotals');
  assert.equal(workspace.tour.busy(),false);
  let kept=false;
  const keeping=workspace.tour.keep().then(()=>{ kept=true; });
  await new Promise(resolve=>setImmediate(resolve));
  assert.equal(kept,false);
  reply.resolve({ok:true,data:{revision:1,design:{totals:true,sources:[],joins:[],columns:[],criteria:[{},{}]}}});
  await Promise.all([changing,keeping]);
  assert.equal(screen.model.q.totals,true);
});

test('the demo cannot start while an edit waits to be retried',async()=>{
  const {workspace,send,screen}=await connected({editor:()=>({
    current:()=>null,
    edit:async()=>({ok:false,retry:async()=>({ok:true,changed:true,
      data:{grid:{design:{totals:true,sources:[],joins:[],columns:[],criteria:[{},{}]}}}})})
  })});
  screen.busy=()=>false;
  const changing=send('edit','toggleTotals');
  await new Promise(resolve=>setImmediate(resolve));
  assert.equal(workspace.tour.busy(),true);
  send('retryDraft');
  await changing;
  assert.equal(workspace.tour.busy(),false);
  assert.equal(screen.model.q.totals,true);
});

test('Fill from data waits for headings typed just before, which would otherwise replace its answer',async()=>{
  const typed=Promise.withResolvers();
  const {send,screen}=await connected({
    grid:async(...request)=>{ await typed.promise; return setHeadings(...request); },
    compile:async(id,query,revision)=>({ok:true,data:{columnHeadings:query.columnHeadings.length ? undefined : ['read'],revision}})
  },{outputAllFields:true});
  const typing=send('edit','setHeadings',"'typed'");
  const filling=send('fillHeadings');
  typed.resolve();
  await Promise.all([typing,filling]);
  assert.deepEqual(screen.model.q.columnHeadings,['read']);
});

test('Parameters asks for the SQL only after edits on their way, and not while one waits to be retried',async()=>{
  const typed=Promise.withResolvers(),compiled=[];
  const {send}=await connected({
    grid:async(id,design,edit,revision)=>{
      await typed.promise;
      return {ok:true,data:{design:{...design,totals:true},revision:revision+1}};
    },
    compile:async(id,query,revision)=>{ compiled.push(query.totals); return {ok:true,data:{revision}}; }
  },{outputAllFields:true});
  compiled.length=0;
  send('edit','toggleTotals');
  const asking=send('compile');
  typed.resolve();
  assert.notEqual(await asking,false);
  assert.deepEqual(compiled,[true]);

  const {send:offline}=await connected({editor:()=>({current:()=>null,edit:async()=>({ok:false,retry:()=>new Promise(()=>{})})})});
  offline('edit','toggleTotals');
  assert.equal(await offline('compile'),false);
});

/** An editor whose first edit is not confirmed until it is retried. */
const unconfirmed = () => ({current:()=>null,edit:async()=>({ok:false,retry:()=>new Promise(()=>{})})});

test('Copy and Export give the SQL with edits on their way in it, and none while one waits to be retried',async()=>{
  const given=[];
  const take=files=>Object.assign(files,{clipboard:{writeText:async text=>{ given.push(text); }},download:(name,text)=>given.push(text.trim())});
  for(const action of ['copySql','exportSql']) {
    const answered=Promise.withResolvers();
    const {send,files}=await connected({
      grid:async(id,design,edit,revision)=>{
        await answered.promise;
        return {ok:true,data:{design:{...design,totals:true},revision:revision+1}};
      },
      compile:async(id,query,revision)=>({ok:true,data:{revision,targetSql:query.totals ? 'with totals' : 'before'}})
    },{outputAllFields:true});
    take(files);
    send('edit','toggleTotals');
    const giving=send(action);
    answered.resolve();
    await giving;
    assert.deepEqual(given.splice(0),['with totals']);

    const offline=await connected({editor:unconfirmed});
    take(offline.files);
    offline.send('edit','toggleTotals');
    await offline.send(action);
    assert.deepEqual(given,[]);
    assert.match(offline.notices.at(-1),/Retry the pending changes/);
  }
});

test('File Save and Fill from data do nothing while an edit waits to be retried',async()=>{
  const {send,screen,notices}=await connected({editor:unconfirmed,
    compile:()=>assert.fail('compiled without the edit')});
  screen.saveHelp=()=>assert.fail('offered help before the edit was in');
  send('edit','toggleTotals');
  for(const action of ['saveFromFile','fillHeadings']) {
    notices.length=0;
    await send(action);
    assert.deepEqual(notices,['Retry the pending changes before continuing.']);
  }
});

test('leaving the page cancels the save of a draft that was about to happen',async()=>{
  const {session,send,screen,cancelled}=await connected({editor:()=>({current:()=>null,edit:kept})});
  screen.timer='due';
  send('edit','metadata',{description:'note'});
  assert.ok(!cancelled.includes('due'));
  session.dispose();
  assert.ok(cancelled.includes('due'));
});

test('a query opened while the last one is renamed keeps its own name',async()=>{
  const row={id:'doc',version:1,name:'Original',connectionId:'northstar',sql:'select 1'};
  const reading=Promise.withResolvers(),answer=Promise.withResolvers();
  let renaming=false;
  const {send,screen}=await connected({
    queries:async()=>({ok:true,data:[{...row}]}),query:async()=>({ok:true,data:{...row}}),
    saveQuery:async()=>({ok:true,data:{version:++row.version}}),
    editor:()=>keeping(async({action})=>{
      if(renaming && action==='RENAMED') { reading.resolve(); await answer.promise; }
      return opened({version:row.version,name:row.name});
    })
  });
  screen.rename=()=>assert.fail('renamed the query opened since');
  await send('open','doc');
  renaming=true;
  const pending=send('keepName','doc','Renamed');
  await reading.promise;
  renaming=false;
  await send('newQuery');
  answer.resolve();
  await pending;
  assert.equal(screen.model.q.id,null);
  assert.notEqual(screen.model.q.name,'Renamed');
});

test('the example is not imported if it cannot be read, or arrives after another query was opened',async()=>{
  const {send,notices,screen}=await connected({example:async()=>({ok:false,data:{message:'No example here'}})});
  await send('importExample');
  assert.equal(notices.at(-1),'No example here');
  assert.equal(screen.model.q.name,'Untitled query');

  const answer=Promise.withResolvers();
  const later=await connected({example:()=>answer.promise});
  later.files.sqlFile=()=>assert.fail('imported into another query');
  const importing=later.send('importExample');
  later.session.visit('elsewhere');
  answer.resolve({ok:true,data:{sql:'select 1'}});
  await importing;
  assert.deepEqual(later.notices,[]);
});

test('Run asks for the rows of the query the server holds, after every change, and sends no SQL',async()=>{
  const sent=[];
  const {send,screen}=await connected({
    compile:async(id,query,revision)=>({ok:true,data:{canonicalSql:'select :Low',targetSql:'select ?',parameters:[{name:'Low'}],revision}}),
    run:()=>assert.fail('sent SQL to the connection'),
    editor:()=>keeping(null,{
      async edit(intent) { sent.push(intent.description); return kept(intent); },
      async run(request) { sent.push(request); return {ok:true,data:{runId:request.runId,columns:[],rows:[[1]]}}; }})
  },{outputAllFields:true});
  Object.assign(screen,{timer:'due',setView(){},running(){},displayRows:data=>{ screen.shown=data.rows; },
    askParameter:async p=>{ assert.equal(p.name,'Low'); return '5'; }});
  send('edit','metadata',{description:'Low ones'});
  await send('run');
  assert.deepEqual(sent,['Low ones',{runId:'00000000-0000-4000-8000-000000000001',parameterValues:{Low:'5'}}]);
  assert.deepEqual(screen.shown,[[1]]);
});

test('Run stops if the server refuses the latest change',async()=>{
  const {send,screen,notices}=await connected({
    compile:async(id,query,revision)=>({ok:true,data:{canonicalSql:'select 1',revision}}),
    editor:()=>keeping(null,{edit:async()=>({ok:false,data:{message:'Too long'}}),run:()=>assert.fail('ran an older query')})
  },{outputAllFields:true});
  Object.assign(screen,{setView(){},running(){}});
  send('edit','metadata',{name:'Much too long'});
  await screen.scheduled();
  await send('run');
  assert.equal(notices.at(-1),'Too long');
});
