import * as Design from './design.js';

const operations = new Set([
  'addSource','removeSource','addJoin','removeJoin','addColumns','insertColumn','removeColumn','moveColumn',
  'moveColumnBy','toggleTotals','toggleCrosstab','setUniqueValues','setUniqueRecords','declareParameter',
  'insertCriteriaRow','deleteCriteriaRow','setCriteria','addTypedColumn','renameSource','applyDesign',
  'arrange','resizeCard','sizeToFit','placeCards'
]);
const layout = new Set(['width','property','position','metadata','arrange','resizeCard','sizeToFit','placeCards']);
const columnKeys = new Set(['sort','alias','show','crosstab']);
const descriptive = new Set(['name','description','version','id']);
const semantic = new Set(['topValues','topPercent','columnHeadings','outputAllFields','sqlOnly']);

function patch(q, changes, keys) {
  for (const [key,value] of Object.entries(changes)) {
    if (!keys.has(key)) throw Error('Invalid editor property');
    q[key] = value;
  }
}

function apply(q, kind, args) {
  const [id,key,value] = args;
  const column = () => q.columns.find(c => c.id === id);
  switch (kind) {
    case 'position': return Object.assign(q.sources.find(s => s.alias === id),
      {x:Math.max(0,Math.min(10000,key)), y:Math.max(0,Math.min(10000,value))});
    case 'joinType': return q.joins[id].type = key;
    case 'field': return Design.setField(q,column(),key);
    case 'table': return Design.setTable(q,column(),key);
    case 'total': return Design.setTotal(column(),key);
    case 'width': return Design.setColumnWidth(column(),key);
    case 'property': return Design.setColumnProp(column(),key,value);
    case 'column': return patch(column(),{[key]:value},columnKeys);
    case 'metadata': return patch(q,id,descriptive);
    case 'options': return patch(q,id,semantic);
    default:
      if (!operations.has(kind)) throw Error('Unknown editor operation');
      return Design[kind](q,...args);
  }
}

// The caller owns effects. Replaying an edit cannot change the inputs or another editor's identifiers.
export function transition(previous, kind, ...args) {
  const query = structuredClone(previous);
  const value = apply(query,kind,structuredClone(args));
  const compile = !layout.has(kind);
  return {query, value, dirty:true, compile, invalidate:compile};
}
