import {sameName, designJson, sourceOf, hasFields} from '../editor/design.js';
import {transition} from '../editor/transition.js';

export function createSql(read, schedule, cancel) {
  let revision = 0, draft = 0, compileTimer, liveTimer, generation = 0;
  function scope() {
    const snapshot = {...read()}, token = generation;
    return {...snapshot, current:() => token === generation && snapshot.owner === read().owner};
  }
  function scheduleCompile(action) {
    revision++;
    cancel(compileTimer);
    compileTimer = schedule(action,0); // changes made together compile once
  }
  function stopTyping() { draft++; cancel(liveTimer); }
  function typing(action) { stopTyping(); liveTimer = schedule(action,400); }
  function reset() {
    generation++;
    stopTyping();
    revision++;
    cancel(compileTimer);
    compileTimer = null;
  }
  async function compile(grid) {
    cancel(compileTimer);
    compileTimer = null;
    const asked = ++revision, {query,connection,api,current} = scope();
    if (query.sqlOnly || (!hasFields(query) && !query.outputAllFields)) return {empty:true};
    const answer = await api.compile(connection,designJson(query),asked);
    // A submitted edit advances the revision only when the server accepts it.
    // Wait before checking the revision so a rejected or unchanged edit still keeps valid SQL.
    if (grid?.pending() && !await grid.ready()) return null;
    return current() && asked === revision && (answer.data?.revision ?? asked) === asked ? answer : null;
  }

  async function hydrate(view, target, wanted, {api,connection,typeOf}, fields, lastColumn) {
    const places = new Map(target.sources.map(s => [s.alias,s]));
    const sources = [];
    for (const s of view.sources) {
      if (fields && Object.hasOwn(fields,s.alias)) {
        const old = places.get(s.alias);
        sources.push(sourceOf(s,fields[s.alias],sources.length,old && {x:old.x,y:old.y},typeOf?.(s)));
        continue;
      }
      const table = s.table;
      const request = table.length === 2 && table[0] === 'queries' ? {query:table[1]} : {table};
      const r = await api.addSource(connection,null,request);
      if (!wanted()) return {status:'stale'};
      if (!r.ok && r.status < 500 && !target.drift.some(d => d.problem === 'TABLE_MISSING' && sameName(d.table,table))) {
        return {status:'failed',response:r};
      }
      const old = places.get(s.alias);
      sources.push(sourceOf(s,r.ok ? r.data.fields : [],sources.length,old ? {x:old.x,y:old.y} : null,typeOf?.(s)));
    }
    return {status:'design',query:transition(target,'applyDesign',view,sources,lastColumn).query};
  }
  async function parse(sql,live = false,target = read().query) {
    stopTyping();
    const seq = draft, snapshot = scope();
    const current = () => snapshot.current() && draft === seq && snapshot.semantic === read().semantic;
    const response = await snapshot.api.parse(snapshot.connection,sql,target.nextColumn ?? 0);
    if (!current()) return {status:'stale'};
    if (!response.ok && (live || !response.data?.design)) return {status:'failed',response};
    if (response.data.representable || response.data.design) {
      const result = await hydrate(response.data.design,target,current,snapshot,response.data.fields,response.data.lastColumn);
      return current() ? result : {status:'stale'};
    }
    const sqlOnly = {sql,reason:response.data.reason};
    return {status:live ? 'advice':'only',query:transition(target,'options',{sqlOnly}).query};
  }
  return {scheduleCompile, compile, typing, stopTyping, reset, parse, hydrate, scope,
    pending:() => !!compileTimer};
}

export function exportText(query,compiled) {
  const text = query.sqlOnly?.sql ?? compiled?.targetSql;
  if (!text) return null;
  const name = query.name.replace(/[^A-Za-z0-9_-]+/g,'-').replace(/^-|-$/g,'') || 'query';
  return {name:name + '.sql', text};
}
