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

test('isolated editors replay a trace without allocating IDs in another editor', () => {
  const edit = q => transition(freeze(q),'addColumns','t',['n','cost']).query;
  const a = edit(blank()), b = edit(blank());
  assert.deepEqual(a,b);
  const id = a.columns[1].id;
  const next = transition(freeze(a),'setCriteria',1,id,'> 20').query;
  const restored = transition(blank(),'applyDesign',designJson(next),[]).query;
  assert.equal(restored.criteria[1][restored.columns[1].id],'> 20');
  const removed = transition(next,'removeColumn',id).query;
  assert.notEqual(edit(removed).columns[1].id,id);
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
  apply(true,'addColumns','t',['n']);
  const id = q.columns[0].id;
  apply(true,'joinType',0,'LEFT');
  apply(true,'column',id,'show',false);
  apply(true,'column',id,'sort','ASC');
  apply(true,'column',id,'alias','Price');
  apply(true,'toggleTotals');
  apply(true,'toggleCrosstab');
  apply(true,'setUniqueValues',true);
  apply(true,'setUniqueRecords',true);
  apply(true,'setCriteria',0,id,'< 42');
  apply(false,'width',id,125);
  apply(false,'property',id,'format','Currency');
  apply(false,'position','t',30,40);
  apply(false,'metadata',{name:'Example'});
  assert.deepEqual(q.columns[0].props,{format:'Currency'});
  assert.equal(q.name,'Example');
  assert.equal(q.joins[0].type,'LEFT');
  assert.equal(q.sources[0].x,30);
  assert.equal(q.columns[0].alias,'Price');
  assert.equal(q.columns[0].show,false);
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
