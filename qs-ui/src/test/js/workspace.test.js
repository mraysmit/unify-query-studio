import test from 'node:test';
import assert from 'node:assert/strict';
import {createSession} from '../../main/resources/META-INF/resources/js/application/session.js';
import {messageOf,parameterError} from '../../main/resources/META-INF/resources/js/adapters/http.js';
import {createWorkspace} from '../../main/resources/META-INF/resources/js/application/workspace.js';

function harness(api={}) {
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
    showProject(){}, tidy(){}, restoreVisuals(){}, dispose(){}
  };
  const prefs = {rememberConnection(){},recent:()=>[],options:()=>({}),lastConnection:()=>null,
    savePanels:()=>writes.push('panels'),saveOptions:()=>writes.push('options'),
    saveRecent:()=>writes.push('recent'),saveZoom:()=>writes.push('zoom')};
  const files = {recentProjects:async ()=>[{id:'p',name:'Private',queries:[{sql:'secret'}]}]};
  const server = () => ({
    queries: async()=>({ok:true,data:[]}),catalog:async()=>({ok:true,data:{tables:[]}}),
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
  const {workspace,session,send,screen} = harness();
  await workspace.start();
  send('edit','metadata',{description:'private note'});
  assert.equal(screen.model.dirty,true);
  assert.equal(session.snapshot().edit,1);
  assert.equal(session.snapshot().semantic,0);
  assert.equal(screen.delay,undefined);
  send('edit','addTypedColumn','');
  assert.equal(session.snapshot().edit,1);
  send('edit','options',{outputAllFields:true});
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

test('continued typing during an outage is retained behind the first uncertain checkpoint',async()=>{
  const writes=[];
  const editor={
    async checkpoint(grid,text) {
      writes.push(text);
      if (writes.length===1) return {ok:false,retry:async()=>{
        writes.push('replayed');
        return {ok:true,data:{id:'editor'}};
      }};
      return {ok:true,data:{id:'editor'}};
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
  const {send,notices,screen} = await connected({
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
  const {send,screen,session} = await connected({});
  screen.nameProject = async()=>null;
  await send('createProject');
  assert.equal(screen.model.project,null);
  send('edit','options',{sqlOnly:{sql:'select 3'}});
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
  const {send,screen,files} = await connected({
    revision:()=>({ok:true,data:{revision:0}}),
    editor:()=>({prompt:()=>null,send:async command=>{
      writes.push(command.action);
      return {ok:false,data:{message:'Wrong library'}};
    }}),
    createQuery:async()=>{writes.push('project');return {ok:true,data:{id:'new',version:1}};}
  });
  screen.nameProject = async()=> 'Work';
  screen.endProgress = ()=>{};
  files.download = ()=>{};
  await send('saveProject');
  assert.equal(screen.model.project.name,'Work');
  send('edit','options',{sqlOnly:{sql:'select 3'}});
  await send('save');
  assert.deepEqual(writes,['project']);
  assert.equal(screen.model.q.id,'new');
});

/** What the server answers to a working copy it has stored. */
const kept = async()=>({ok:true,data:{grid:{}}});

test('Save names the query and how it is shown, and leaves its SQL to the server',async()=>{
  const sent=[];
  let prompt=null;
  const {send,screen}=await connected({
    editor:()=>({prompt:()=>prompt,current:()=>null,
      async checkpoint(grid) { sent.push(['keep',grid.sqlOnly.sql,grid.description]); return kept(); },
      async send(command) {
        sent.push(command);
        prompt=command.name ? null : 'NAME';
        return {ok:true,data:{queryId:'doc',version:1}};
      }})
  });
  screen.timer='due';
  send('edit','options',{sqlOnly:{sql:'select 1'}});
  send('edit','metadata',{description:'Ones'});
  assert.equal(await send('save'),true);
  assert.deepEqual(sent,[['keep','select 1',''],['keep','select 1','Ones'],{action:'SAVE'},
    {action:'SAVE',name:'Report',layout:{sources:{}}}]);
  assert.equal(screen.model.dirty,false);
});

test('Save first gives the server a change it refused, and stops if it refuses it again',async()=>{
  const actions=[];
  let refuse=true;
  const {send,screen,notices}=await connected({
    editor:()=>({prompt:()=>null,current:()=>null,
      async checkpoint() { actions.push('keep'); return refuse ? {ok:false,data:{message:'Too long'}} : kept(); },
      async send({action}) { actions.push(action); return {ok:true,data:{queryId:'doc',version:1}}; }})
  });
  await send('edit','options',{sqlOnly:{sql:'select 1'}});
  await new Promise(resolve=>setImmediate(resolve));
  assert.equal(await send('save'),false);
  assert.deepEqual([actions.splice(0),notices.at(-1)],[['keep','keep'],'Too long']);
  refuse=false;
  assert.equal(await send('save'),true);
  assert.deepEqual(actions,['keep','SAVE','SAVE']);
  assert.equal(screen.model.dirty,false);
});

test('New over a changed saved query asks first, and Save & continue saves that query',async()=>{
  const editors=[], asked=[];
  const {send,screen}=await connected({
    query:async()=>({ok:true,data:{id:'doc',version:1,name:'Mine',drift:[],sql:'select 1'}}),
    parse:async()=>({ok:true,data:{reason:'SQL only'}}),
    editor:()=>{
      const seen=[];
      editors.push(seen);
      return {prompt:()=>null,current:()=>null,checkpoint:kept,async send({action}) {
        seen.push(action);
        return {ok:true,data:{queryId:'doc',draft:{sql:'select 1'},version:2,name:'Mine',drift:[]}};
      }};
    }
  });
  screen.unsaved=(draft,allowed,id)=>{ asked.push(allowed); send('answer',id,'save'); };
  await send('open','doc');
  send('edit','options',{sqlOnly:{sql:'select 2'}});
  await send('newQuery');
  assert.deepEqual(asked,[true]);
  assert.deepEqual(editors[1],['OPEN','SAVE']);
  assert.equal(screen.model.q.id,null);
});

test('a copy kept after a save conflict is the whole working query, not only its SQL',async()=>{
  const editors=[];
  const {send,screen}=await connected({
    query:async()=>({ok:true,data:{id:'doc',version:1,name:'Theirs',drift:[],sql:'select 1'}}),
    parse:async()=>({ok:true,data:{reason:'SQL only'}}),
    editor:()=>{
      const seen=[], opened=()=>seen.some(([action])=>action==='OPEN');
      editors.push(seen);
      return {prompt:()=>null,current:()=>null,
        async checkpoint(grid) { seen.push(['keep',grid.sqlOnly.sql]); return kept(); },
        async send({action,name}) {
          seen.push([action,name]);
          if (action==='SAVE' && opened()) return {ok:false,status:409,data:{message:'Newer',current:{id:'doc',version:2,author:'bob'}}};
          return {ok:true,data:{queryId:opened() ? 'doc' : 'copy',draft:{sql:'select 1'},version:1,name:'Theirs',drift:[]}};
        }};
    }
  });
  screen.conflict=async()=> 'copy';
  await send('open','doc');
  send('edit','options',{sqlOnly:{sql:'select 2'}});
  await send('save');
  assert.deepEqual(editors.at(-1),[['keep','select 2'],['SAVE','Theirs (copy)']]);
  assert.equal(screen.model.q.id,'copy');
});

test('editing while the server is asked to save cannot mark newer SQL saved',async()=>{
  const pending=Promise.withResolvers(), started=Promise.withResolvers(), actions=[];
  const {send,screen}=await connected({
    editor:()=>({prompt:()=>null,current:()=>null,checkpoint:kept,send:async command=>{
      actions.push(command.action);
      if (command.action==='SAVE') {started.resolve();return pending.promise;}
      return {ok:true,data:{queryId:'doc',version:1}};
    }})
  });
  send('edit','options',{sqlOnly:{sql:'select 1'}});
  const saved=send('save');
  await started.promise;
  send('edit','options',{sqlOnly:{sql:'select 2'}});
  pending.resolve({ok:true});
  assert.equal(await saved,false);
  assert.equal(screen.model.dirty,true);
  assert.equal(screen.model.q.sqlOnly.sql,'select 2');
  assert.deepEqual(actions,['SAVE']);
});

test('renaming the open query keeps its local edits and saves against the renamed version',async()=>{
  const row={id:'doc',version:1,name:'Original',connectionId:'northstar',sql:'select 1'};
  const versions=[];
  const {send,screen}=await connected({
    queries:async()=>({ok:true,data:[{...row}]}),query:async()=>({ok:true,data:{...row}}),
    saveQuery:async()=>({ok:true,data:{version:++row.version}}),
    parse:async()=>({ok:true,data:{reason:'SQL only'}}),
    editor:()=>{
      let version;
      return {prompt:()=>null,current:()=>null,checkpoint:kept,send:async command=>{
        if(command.action==='OPEN') version=row.version;
        if(command.action==='SAVE') versions.push(version);
        return {ok:true,data:{queryId:'doc',draft:{sql:row.sql},version,name:row.name,drift:[]}};
      }};
    }
  });
  screen.rename=()=>{};
  await send('open','doc');
  send('edit','options',{sqlOnly:{sql:'select 2'}});
  await send('keepName','doc','Renamed');
  await send('save');
  assert.deepEqual(versions,[2]);
  assert.equal(screen.model.q.sqlOnly.sql,'select 2');
});

test('discard applies only to the draft that raised the New prompt',async()=>{
  const started=Promise.withResolvers(), released=Promise.withResolvers();
  let prompt=null;
  const {send,screen}=await connected({
    editor:()=>({prompt:()=>prompt,current:()=>null,checkpoint:kept,send:async({action})=>{
      if(action==='NEW') prompt='UNSAVED';
      if(action==='DISCARD') {
        started.resolve();
        await released.promise;
        prompt=null;
      }
      return {ok:true};
    }})
  });
  send('edit','options',{sqlOnly:{sql:'select 1'}});
  screen.unsaved=(_,allowed,id)=>send('answer',id,'discard');
  const creating=send('newQuery');
  await started.promise;
  send('edit','options',{sqlOnly:{sql:'select 2'}});
  released.resolve();
  await creating;
  assert.equal(screen.model.q.sqlOnly?.sql,'select 2');
  assert.equal(screen.model.dirty,true);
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
    grid:async(id,design,edit,revision)=>{
      await typed.promise;
      return {ok:true,data:{design:{...design,columnHeadings:['typed']},revision:revision+1}};
    },
    compile:async(id,query,revision)=>({ok:true,data:{columnHeadings:query.columnHeadings.length ? undefined : ['read'],revision}})
  });
  send('edit','options',{outputAllFields:true});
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
  });
  send('edit','options',{outputAllFields:true});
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
    });
    take(files);
    send('edit','options',{outputAllFields:true});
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
  const {session,send,screen,cancelled}=await connected({editor:()=>({current:()=>null,checkpoint:async()=>({ok:true,data:{}})})});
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
    parse:async()=>({ok:true,data:{reason:'SQL only'}}),
    editor:()=>({prompt:()=>null,send:async command=>{
      if(renaming && command.action==='OPEN') { reading.resolve(); await answer.promise; }
      return {ok:true,data:{queryId:'doc',draft:{sql:row.sql},version:row.version,name:row.name,drift:[]}};
    }})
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
    editor:()=>({prompt:()=>null,current:()=>null,
      async checkpoint() { sent.push('keep'); return kept(); },
      async run(request) { sent.push(request); return {ok:true,data:{runId:request.runId,columns:[],rows:[[1]]}}; }})
  });
  Object.assign(screen,{setView(){},running(){},displayRows:data=>{ screen.shown=data.rows; },
    askParameter:async p=>{ assert.equal(p.name,'Low'); return '5'; }});
  send('edit','options',{outputAllFields:true});
  await send('run');
  assert.deepEqual(sent,['keep',{runId:'00000000-0000-4000-8000-000000000001',parameterValues:{Low:'5'}}]);
  assert.deepEqual(screen.shown,[[1]]);
});

test('Run stops if the server refuses the latest change',async()=>{
  const {send,screen,notices}=await connected({
    editor:()=>({prompt:()=>null,current:()=>null,checkpoint:async()=>({ok:false,data:{message:'Too long'}}),
      run:()=>assert.fail('ran an older query')})
  });
  Object.assign(screen,{setView(){},running(){}});
  send('edit','options',{sqlOnly:{sql:'select 1'}});
  await send('run');
  assert.equal(notices.at(-1),'Too long');
});
