import {test} from 'node:test';
import assert from 'node:assert/strict';
import {browserLifetime} from '../../main/resources/META-INF/resources/js/adapters/browser.js';

test('when the browser is back online, the page retries the edit that is waiting',()=>{
  const page = {window:globalThis.window,document:globalThis.document};
  Object.assign(globalThis,{window:{},document:{body:{cloneNode:()=>({})}}});
  try {
    const heard = {}, sent = [];
    const lifetime = browserLifetime({listen:(target,event,handler)=>{ heard[event] = handler; }});
    lifetime.bind(action=>{ sent.push(action); },()=>{});
    assert.deepEqual(sent,[]);
    heard.online();
    assert.deepEqual(sent,[{type:'retryDraft',args:[]}]);
  } finally {
    Object.assign(globalThis,page);
  }
});
