import {designJson,sourceOf} from '../editor/design.js';
import {layout} from '../editor/layout.js';

const commands = {
  addSource: (request,place) => ({action:'ADD_SOURCE',add:{...request,
    ...(place ? {x:Math.round(place.x),y:Math.round(place.y)} : {})}}),
  renameSource: (source,text) => ({action:'RENAME_SOURCE',source,text}),
  addColumns: (source,fields,column) => ({action:'ADD_FIELDS',source,fields,column}),
  setTop: text => ({action:'TOP_VALUES',text}),
  setHeadings: text => ({action:'HEADINGS',text}),
  setOutputAll: enabled => ({action:'OUTPUT_ALL',enabled}),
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

// File, SQL and presentation updates share the same grid queue. Only the originating editor
// can consume a reply, and the next write reads the result of every earlier edit.
export function createGrid(session, read, commit, failed, remembered = () => {}, sync = () => {}) {
  let tail, confirmed, resumeWrite, generation = 0;
  function scoped() {
    const start = session.snapshot(), token = generation;
    return () => {
      const now = session.snapshot();
      return token === generation && start.editor === now.editor && start.visit === now.visit;
    };
  }
  const waiting = new Set();
  // Keep the original request at the front of the queue. A later edit must never
  // advance the workspace revision until an uncertain commit has been reconciled.
  async function deliver(response,current) {
    while (!response.ok && response.retry && current()) {
      const proceed = new Promise(resolve=>{ resumeWrite = resolve; });
      sync('paused');
      for (const pause of waiting) pause(false);
      if (!await proceed || !current()) return;
      response = await response.retry();
    }
    return response;
  }
  function retry() {
    if (!resumeWrite) return;
    const proceed = resumeWrite;
    resumeWrite = null;
    sync('retrying');
    proceed(true);
  }
  function reset() {
    generation++;
    resumeWrite?.(false);
    resumeWrite = null;
    confirmed = undefined;
    sync('idle');
  }
  async function ready() {
    while (tail) {
      if (resumeWrite) return false;
      let rejectWait;
      const paused = new Promise(resolve=>{rejectWait=resolve; waiting.add(resolve);});
      try {
        if (!await Promise.race([tail.then(()=>true),paused])) return false;
      } finally {
        waiting.delete(rejectWait);
      }
    }
    return true;
  }
  function resume(editor) {
    confirmed = {editor,revision:session.snapshot().semantic};
  }
  function seed(query) {
    const columns = query.columns.map(({id,table,field,expression,alias,total,sort,show,crosstab}) =>
      ({id,table,field,expression,alias,total,sort,show,crosstab}));
    return {...designJson(query),columns,criteria:query.criteria};
  }
  function positions(query) {
    return {sources:layout(query).sources,
      byId:Object.fromEntries(query.columns.filter(c=>c.width || c.props).map(c=>[c.id,{width:c.width,props:c.props}]))};
  }
  async function submitToEditor(editor, query, edit, revision, current) {
    const reuse = confirmed?.editor === editor && confirmed.revision === revision && editor.current()?.grid;
    const reply = await deliver(await editor.edit({edit,layout:positions(query),description:query.description,
      ...(reuse ? {} : {seed:seed(query)})}),current);
    if (!reply?.ok) return reply;
    return {ok:true,data:{revision:revision+Number(reply.changed), changed:reply.changed, design:reply.data.grid?.design,added:reply.data.grid?.added}};
  }
  function enqueue(task) {
    const result = tail ? tail.then(task,task) : task();
    tail = result;
    const clear = () => {
      if (tail === result) { tail = null; sync('idle'); }
    };
    result.then(clear,clear);
    return result;
  }
  function checkpoint(pendingSql) {
    const {editor} = read();
    if (!editor?.checkpoint) return;
    const active = scoped();
    const current = () => active() && read().editor === editor;
    return enqueue(async () => {
      if (!current()) return;
      const {query} = read();
      const revision = session.snapshot().semantic;
      const reply = await deliver(await editor.checkpoint({design:seed(query),lastColumn:query.nextColumn ?? 0,
        layout:positions(query),description:query.description,title:query.name,sqlOnly:query.sqlOnly},pendingSql),current);
      if (!reply || !current()) return;
      if (!reply.ok) {
        confirmed = undefined;
        return failed(reply);
      }
      if (session.snapshot().semantic === revision) resume(editor);
      remembered(reply.data.id);
      return true;
    });
  }
  function submit(kind,args) {
    const current = scoped();
    const task = async () => {
      if (!current()) return;
      const {api,connection,query,editor} = read();
      const rev = session.snapshot().semantic;
      const edit = {...commands[kind](...args),lastColumn:query.nextColumn ?? 0};
      const response = editor?.edit ? await submitToEditor(editor,query,edit,rev,current)
        : await api.grid(connection,seed(query),edit,rev);
      if (!response || !current()) return;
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
      const added = response.data.added;
      const sources = next.sources.map((source,index)=>{
        if (added?.alias === source.alias)
          return sourceOf(source,added.fields,index,args[1],read().typeOf?.(source));
        if (kind === 'renameSource' && source.alias === edit.text && cards.has(edit.source))
          return {...cards.get(edit.source),...source};
        return cards.get(source.alias);
      });
      if (sources.some(card=>!card)) return failed({data:{message:'The query sources changed.'}});
      commit({...q,columns,nextColumn,sources,joins:next.joins,totals:next.totals,crosstab:next.crosstab,
        criteria:next.criteria,parameterTypes:next.parameterTypes,uniqueValues:next.uniqueValues,
        uniqueRecords:next.uniqueRecords,outputAllFields:!!next.outputAllFields,
        topValues:next.topValues ?? null,topPercent:next.topPercent ?? null,columnHeadings:next.columnHeadings ?? []},kind);
      resume(editor);
      return true;
    };
    return enqueue(task);
  }
  return {submit,resume,checkpoint,ready,retry,reset,handles:kind=>Object.hasOwn(commands,kind), pending:()=>tail};
}
