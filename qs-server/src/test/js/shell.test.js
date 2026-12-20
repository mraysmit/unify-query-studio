import {test} from 'node:test';
import assert from 'node:assert/strict';
import {commands} from '../../main/resources/META-INF/resources/js/application/projections/commands.js';
import {mountCommands} from '../../main/resources/META-INF/resources/js/ui/shell.js';

function setup() {
  const actions = [];
  const elements = ['newQuery','saveQuery','backstageSave','design','save'].map(id => ({id,dataset:{}}));
  elements[3].dataset.command = 'new';
  elements[4].dataset.command = 'save';
  const mount = mountCommands(elements, intent => actions.push(intent));
  return {actions,elements,mount};
}
test('File and the ribbon respect supplied eligibility even when the query has a saved identity',()=>{
  const {actions,elements,mount} = setup();
  mount.update(Object.freeze({...commands({id:'saved',canSave:false}),title:'saved'}));
  for (const i of [1,2,4]) {
    assert.equal(elements[i].disabled,true);
    elements[i].onclick();
  }
  assert.equal(mount.shortcut({key:'s',ctrlKey:true}),false);
  assert.deepEqual(actions,[]);
});

test('File New offers a choice, the ribbon starts a design and Ctrl+S follows the active document',()=>{
  const {actions,elements,mount} = setup();
  mount.update(commands({canSave:true}));
  elements[0].onclick();
  elements[3].onclick();
  mount.shortcut({key:'S',ctrlKey:true});
  mount.update(commands({canSave:true,project:true}));
  mount.shortcut({key:'s',metaKey:true});
  elements[1].onclick();
  elements[2].onclick();
  mount.shortcut({key:'Escape'});
  assert.deepEqual(actions,[{type:'query.choose'},{type:'query.design'},{type:'query.save'},
    {type:'project.save'},{type:'query.save'},{type:'query.saveFromFile'},{type:'file.close'}]);
});
