import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {mountWorkbench} from '../../main/resources/META-INF/resources/js/ui/workbench.js';

// Minimal host for the start and progress events. Require every bound ID to exist in the actual page.
function shell(page) {
  const html = readFileSync(new URL('../../main/resources/META-INF/resources/'+page,import.meta.url),'utf8');
  class Control extends EventTarget {
    dataset = {};
    classList = {toggle(){}};
    setAttribute(name,value){ this[name] = value; }
    querySelector(selector){
      if(selector==='form') return this.form ??= new Control();
    }
  }
  const elements = new Map(Array.from(html.matchAll(/\bid="([^"]+)"/g),m=>[m[1],new Control()]));
  return Object.assign(new EventTarget(),{
    getElementById(id){ assert.ok(elements.has(id),id);return elements.get(id); },
    querySelectorAll(){ return []; },
    querySelector(selector){ if(selector==='.nav-pane') return new Control(); },
    createElement(name){ assert.equal(name,'canvas');return {getContext:()=>null}; }
  });
}

for(const page of ['index.html','unify.html']) {
  test(page+' start controls emit scoped intents and honour the cancellation decision',t=>{
    const previous = globalThis.document;
    globalThis.document = shell(page);
    t.after(()=>{if(previous) globalThis.document=previous;else delete globalThis.document;});
    const seen = [];
    let canCancel = true;
    function dispatch(intent) {
      seen.push(intent);
      if(intent.type==='cancelOpening') return canCancel;
      if(intent.type==='databaseList') return Object.freeze({rows:[],recent:[]});
    }
    const component = ()=>({update(){},dispose(){}});
    const screen = mountWorkbench(dispatch,(host,event,fn)=>host.addEventListener(event,fn),{},
      {panels:{},collapsed:false},()=>{},component,component);
    screen.update(Object.freeze({conn:null}));
    screen.refreshRows();
    assert.match(document.getElementById('connectionList').innerHTML,/No recent files/);
    assert.equal(document.getElementById('openDatabases').innerHTML,undefined);
    document.getElementById('cancelProject').onclick();
    const progress = document.getElementById('openingDatabase');
    const allowed = new Event('submit',{cancelable:true});
    progress.querySelector('form').onsubmit(allowed);
    assert.equal(allowed.defaultPrevented,false);
    canCancel = false;
    const locked = new Event('cancel',{cancelable:true});
    progress.oncancel(locked);
    assert.equal(locked.defaultPrevented,true);
    assert.deepEqual(seen,[
      {type:'databaseList',args:[undefined]}, {type:'closeProject',args:[]},
      {type:'cancelOpening',args:[]}, {type:'cancelOpening',args:[]}
    ]);
    screen.dispose();
  });
}
