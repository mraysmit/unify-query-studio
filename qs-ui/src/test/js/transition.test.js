import {test} from 'node:test';
import assert from 'node:assert/strict';
import {transition} from '../../main/resources/META-INF/resources/js/editor/transition.js';
import {blank, designJson} from '../../main/resources/META-INF/resources/js/editor/design.js';

function freeze(value) {
  if (value && typeof value === 'object') {
    Object.values(value).forEach(freeze);
    Object.freeze(value);
  }
  return value;
}

test('hydrating a server design preserves criteria and isolates editor identifiers', () => {
  const view=freeze({sources:[],joins:[],columns:[{id:'c1',expression:'42'}],criteria:[{c1:'> 20'}]});
  const apply = q => transition(freeze(q),'applyDesign',view,[]).query;
  const a=apply(blank()), b=apply(blank());
  assert.deepEqual(a,b);
  assert.equal(a.criteria[0][a.columns[0].id],'> 20');
  const next=apply(a);
  assert.equal(a.columns[0].id,'c1');
  assert.equal(a.columns[0].id,next.columns[0].id);
  assert.equal(designJson(next).criteria[0][next.columns[0].id],'> 20');
});

test('semantic changes invalidate results while persisted presentation changes only dirty the document', () => {
  let q = {...blank(), sources:[{alias:'t',x:0,y:0,fields:[]}], joins:[{type:'INNER'}]};
  const apply = (semantic, kind,...args) => {
    const result = transition(freeze(q),kind,...args);
    assert.equal(result.compile,semantic);
    assert.equal(result.invalidate,semantic);
    assert.equal(result.dirty,true);
    q = result.query;
  };
  apply(true,'applyDesign',{joins:[],columns:[{id:'c1',alias:'Price',expression:'1'}]},q.sources);
  const id = q.columns[0].id;
  apply(true,'options',{topValues:12});
  apply(false,'width',id,125);
  apply(false,'property',id,'format','Currency');
  apply(false,'position','t',30,40);
  apply(false,'metadata',{name:'Example'});
  assert.deepEqual(q.columns[0].props,{format:'Currency'});
  assert.equal(q.name,'Example');
  assert.equal(q.topValues,12);
  assert.equal(q.sources[0].x,30);
  assert.equal(q.columns[0].alias,'Price');
  assert.equal(q.columns[0].show,true);
  assert.equal(q.columns[0].width,125);
  assert.equal(q.uniqueValues,false);
  assert.throws(() => transition(q,'column',id,'__proto__',{}));
  assert.throws(() => transition(q,'metadata',{columns:[]}));
});

test('migrated grid commands have no second browser implementation',()=>{
  for (const [kind,...args] of [['toggleTotals'],['addColumns','c',['price']],['setCriteria',0,'k1','x'],
    ['declareParameter','price','INTEGER'],['joinType',0,'INNER'],['addTypedColumn','1']]) {
    assert.throws(()=>transition(blank(),kind,...args),/Unknown editor operation/);
  }
});
