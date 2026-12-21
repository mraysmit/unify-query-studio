import {designJson} from '../editor/wire.js';
import {layout} from '../editor/layout.js';

const commands = {
  addColumns: (source,fields,column) => ({action:'ADD_FIELDS',source,fields,column}),
  toggleTotals: () => ({action:'TOTALS'}),
  toggleCrosstab: () => ({action:'CROSSTAB'}),
  setUniqueValues: enabled => ({action:'UNIQUE_VALUES',enabled}),
  setUniqueRecords: enabled => ({action:'UNIQUE_RECORDS',enabled}),
  addTypedColumn: text => ({action:'TYPE',text}),
  field: (column,text) => ({action:'FIELD',column,text}),
  table: (column,text) => ({action:'TABLE',column,text}),
  total: (column,text) => ({action:'TOTAL',column,text}),
  column: (column,key,value) => key === 'show' ? {action:'SHOW',column,enabled:value}
    : {action:({sort:'SORT',crosstab:'ROLE',alias:'ALIAS'})[key],column,text:value},
  declareParameter: (source,text) => ({action:'PARAMETER',source,text}),
  addJoin: (left,right,text) => ({action:'JOIN',left,right,text}),
  joinType: (row,text) => ({action:'JOIN_TYPE',row,text}),
  removeJoin: row => ({action:'REMOVE_JOIN',row}),
  removeSource: source => ({action:'REMOVE_SOURCE',source}),
  insertColumn: column => ({action:'INSERT_COLUMN',column}),
  removeColumn: column => ({action:'REMOVE_COLUMN',column}),
  moveColumn: (column,before) => ({action:'MOVE',column,before}),
  moveColumnBy: (column,step) => ({action:'MOVE',column,step}),
  insertCriteriaRow: row => ({action:'INSERT_ROW',row}),
  deleteCriteriaRow: row => ({action:'DELETE_ROW',row}),
  setCriteria: (row,column,text) => ({action:'CRITERIA',row,column,text})
};

// Send a point-in-time grid including blank insertion slots. Keep card positions and presentation
// properties local. A returned revision is only applicable to the originating editor and design.
export function createGrid(session, read, commit, failed) {
  let tail, confirmed;
  function resume(editor) {
    confirmed = {editor,revision:session.snapshot().semantic};
  }
  function seed(query) {
    const columns = query.columns.map(({id,table,field,expression,alias,total,sort,show,crosstab}) =>
      ({id,table,field,expression,alias,total,sort,show,crosstab}));
    return {...designJson(query),columns,criteria:query.criteria};
  }
  async function submitToEditor(editor, query, edit, revision) {
    const reuse = confirmed?.editor === editor && confirmed.revision === revision && editor.current()?.grid;
    // Layout is keyed by column identity, since an edit may insert or reorder columns.
    const positions = {sources:layout(query).sources,
      byId:Object.fromEntries(query.columns.filter(c=>c.width || c.props).map(c=>[c.id,{width:c.width,props:c.props}]))};
    const reply = await editor.edit({edit,layout:positions,description:query.description,...(reuse ? {} : {seed:seed(query)})});
    if (!reply.ok) return reply;
    return {ok:true,data:{revision:revision+Number(reply.changed), changed:reply.changed, design:reply.data.grid?.design}};
  }
  function submit(kind,args) {
    const start = session.snapshot();
    const current = () => {
      const now = session.snapshot();
      return start.editor === now.editor && start.visit === now.visit;
    };
    const task = async () => {
      if (!current()) return;
      const {api,connection,query,editor} = read();
      const rev = session.snapshot().semantic;
      const edit = {...commands[kind](...args),lastColumn:query.nextColumn ?? 0};
      const response = editor?.edit ? await submitToEditor(editor,query,edit,rev)
        : await api.grid(connection,seed(query),edit,rev);
      if (!current()) return;
      if (!response.ok) return failed(response);
      const {revision,design:next} = response.data;
      if (response.data.changed === false && revision === rev) return false;
      if (revision !== rev+1 || !Array.isArray(next?.columns) || !Array.isArray(next.criteria)) {
        return failed({data:{message:'The grid change could not be verified.'}});
      }
      const q = read().query;
      if (session.snapshot().semantic !== rev) {
        // A synchronous editor action landed during the round trip. Rebase this intent on that design.
        return task();
      }
      const places = new Map(q.columns.map(c => [c.id,c]));
      const columns = next.columns.map(c => ({
        ...places.get(c.id), ...c, alias:c.alias ?? '', sort:c.sort ?? '', crosstab:c.crosstab ?? '',
        total:c.total ?? 'GROUP_BY'
      }));
      const nextColumn = columns.reduce((n,c)=>Math.max(n,Number(c.id.slice(1)) || 0),q.nextColumn || 0);
      const cards = new Map(q.sources.map(card=>[card.alias,card]));
      const sources = next.sources.map(source=>cards.get(source.alias));
      if (sources.some(card=>!card)) return failed({data:{message:'The query sources changed.'}});
      commit({...q,columns,nextColumn,sources,joins:next.joins,totals:next.totals,crosstab:next.crosstab,
        criteria:next.criteria,parameterTypes:next.parameterTypes,uniqueValues:next.uniqueValues,
        uniqueRecords:next.uniqueRecords},kind);
      resume(editor);
      return true;
    };
    const result = tail ? tail.then(task,task) : task();
    tail = result;
    const clear = () => { if (tail === result) tail = null; };
    result.then(clear,clear);
    return result;
  }
  return {submit,resume,handles:kind=>Object.hasOwn(commands,kind), pending:()=>tail};
}
