import {test} from 'node:test';
import assert from 'node:assert/strict';
import {mountGrid, mountNavigation, mountInspector, mountSql, mountCanvas, mountResults, mountBuilder} from '../../main/resources/META-INF/resources/js/ui/surfaces.js';
import {gridModel} from '../../main/resources/META-INF/resources/js/application/projections/editor.js';
import {gridMarkup} from '../../main/resources/META-INF/resources/js/presenters/view.js';
import {blank,addColumns} from './grid-reference.js';

function fixture(mount) {
  const handlers = {}, actions = [];
  const host = {addEventListener:(type,fn) => handlers[type] = fn, style:{},focus(){},dataset:{}};
  const surface = mount(host, a=>actions.push(a));
  return {surface,actions,host,handlers};
}

test('the grid renders restricted totals for a numeric field and sends only the addressed edit',()=>{
  const q = {...blank(),totals:true,sources:[{alias:'t',fields:[{name:'Price',type:'INTEGER'}]}]};
  const [column] = addColumns(q,'t',['Price']);
  const menus = {sources:[{alias:'t',totals:{Price:['COUNT','MIN']}}],expression:['AVG'],other:['WHERE']};
  const model = gridModel(q,null,true,menus);
  assert.deepEqual(model.columns[0].choices,[['COUNT','Count'],['MIN','Min']]);
  assert.deepEqual(gridModel(q,null,true).columns[0].choices,[]);
  const extra = {...q,columns:[{expression:'1+1'},{field:'missing',table:'t'}]};
  assert.deepEqual(gridModel(extra,null,true,menus).columns.map(c=>c.choices),[[['AVG','Avg']],[['WHERE','Where']]]);
  const restricted = Object.freeze({...model,columns:[Object.freeze({...model.columns[0],choices:[['COUNT','Only Count']]})]});
  const {host,surface,handlers,actions} = fixture(mountGrid);
  surface.update(gridMarkup(restricted));
  assert.match(host.innerHTML,/Only Count/);
  assert.doesNotMatch(host.innerHTML,/SUM/);
  handlers.change({target:{dataset:{prop:'total'},value:'COUNT',closest:()=>({dataset:{column:column.id}})}});
  assert.deepEqual(actions,[{type:'total',id:column.id,value:'COUNT'}]);
  assert.equal(column.total,'GROUP_BY');
});

test('a tick the grid refuses goes back to how it was, and one it accepts stays',()=>{
  const handlers = {}, answers = [false,true];
  mountGrid({addEventListener:(type,fn)=>handlers[type] = fn,style:{}},()=>answers.shift());
  const box = {type:'checkbox',checked:true,dataset:{prop:'show'},closest:()=>({dataset:{column:'c'}})};
  handlers.change({target:box});
  assert.equal(box.checked,false);
  box.checked = true;
  handlers.change({target:box});
  assert.equal(box.checked,true);
});

test('navigation, SQL, properties and builder forward data and respect disabled choices',()=>{
  for (const [mount,key,kind] of [[mountNavigation,'table','table'],[mountBuilder,'choice','choice']]) {
    const {handlers,actions} = fixture(mount);
    const target = {closest:()=>({dataset:{[key]:'a'},disabled:true})};
    handlers.click({target});
    assert.equal(actions.length,0);
    target.closest = () => ({dataset:{[key]:'a'}});
    handlers.click({target});
    assert.deepEqual(actions,[{type:kind,key:'a'}]);
  }
  const sql = fixture(mountSql);
  sql.host.value = 'select 1';
  sql.handlers.input();
  assert.deepEqual(sql.actions,[{type:'draft',text:'select 1'}]);
  const properties = fixture(mountInspector);
  properties.handlers.change({target:{value:'Currency',dataset:{property:'format'}}});
  assert.deepEqual(properties.actions,[{type:'property',key:'format',value:'Currency'}]);
});

test('card drag uses transient geometry and commits one position on release',()=>{
  const {host,handlers,actions} = fixture(mountCanvas);
  const card = {dataset:{alias:'t'},style:{},offsetLeft:10,offsetTop:20};
  const head = {parentElement:card,setPointerCapture(){}};
  handlers.pointerdown({target:{closest:q => q === '.table-head' ? head : null},button:0,clientX:30,clientY:40});
  handlers.pointermove({clientX:50,clientY:50});
  handlers.pointermove({clientX:55,clientY:60});
  assert.equal(actions.length,0);
  handlers.pointerup();
  assert.deepEqual(actions,[{type:'position',alias:'t',x:35,y:40}]);
  assert.equal(host.dataset.alias,undefined);
});

test('result widths are local and unrelated arrow keys keep their default behavior',()=>{
  const {handlers,actions} = fixture(mountResults);
  handlers.keydown({target:{closest:()=>null},key:'ArrowRight'});
  assert.deepEqual(actions,[]);
});
