import test from 'node:test';
import assert from 'node:assert/strict';
import {createSession} from '../../main/resources/META-INF/resources/js/application/session.js';
import {createWorkspace} from '../../main/resources/META-INF/resources/js/application/workspace.js';

function harness() {
  const writes = [], screen = {
    form:{configure(){}}, showStart(){}, refreshRows(){}, update(model){ screen.model = model; },
    recent(rows){ screen.rows = rows; }, keepVisuals(){}, sqlDraft:()=>false,
    showProject(){}, tidy(){}, restoreVisuals(){}, dispose(){}
  };
  const prefs = {options:()=>({}),lastConnection:()=>null,
    savePanels:()=>writes.push('panels'),saveOptions:()=>writes.push('options'),
    saveRecent:()=>writes.push('recent'),saveZoom:()=>writes.push('zoom')};
  const files = {recentProjects:async ()=>[{id:'p',name:'Private',queries:[{sql:'secret'}]}]};
  const server = () => ({
    connections:async()=>({ok:true,data:[{id:'personal'},{id:'northstar'}]}),
    personal:async()=>({ok:true,data:{historyScope:'owner',enabled:true}})
  });
  const session = createSession();
  const workspace = createWorkspace(session,{preferences:prefs,files,server,cancel(){},signal:{},dispose(){}},screen);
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
