import {newColumn, isEmpty} from './columns.js';

/** The design as the API takes it: no card places, Total only in a totals query, empty aliases as null. */
export function designJson(q) {
  return {
    sources: q.sources.map(s => ({alias: s.alias, table: s.table})),
    joins: q.joins.map(j => ({type: j.type, left: j.left, right: j.right})),
    columns: q.columns.filter(c => !isEmpty(c)).map(c => ({id: c.id, table: c.table ?? null, field: c.field ?? null, expression: c.expression ?? null,
      alias: c.alias || null, total: q.totals ? (c.total || 'GROUP_BY') : null, sort: c.sort || null, show: c.show,
      crosstab: q.crosstab && c.crosstab || null})),
    criteria: q.criteria.map(row => Object.fromEntries(Object.entries(row).filter(([id]) => !isEmpty(q.columns.find(c => c.id === id) ?? {})))),
    totals: q.totals, uniqueValues: q.uniqueValues, uniqueRecords: q.uniqueRecords, topValues: q.topValues, topPercent: q.topPercent, outputAllFields: q.outputAllFields,
    parameterTypes: q.parameterTypes, crosstab: q.crosstab, columnHeadings: q.columnHeadings
  };
}
/**
 * Replaces the query's design with one from the server, its sources already made into cards. Columns get
 * new ids and the criteria follow them; there are always at least two criteria rows.
 */
export function applyDesign(q, view, sources) {
  q.sources = sources;
  q.joins = view.joins.map(j => ({type: j.type, left: j.left, right: j.right}));
  const ids = new Map();
  q.columns = view.columns.map(c => {
    const column = newColumn(q, {table: c.table, field: c.field, expression: c.expression ?? null, alias: c.alias || '', total: c.total || 'GROUP_BY',
      sort: c.sort || '', show: c.show !== false, crosstab: c.crosstab || ''});
    ids.set(c.id, column.id);
    return column;
  });
  q.criteria = (view.criteria || []).map(row => Object.fromEntries(Object.entries(row).map(([k, v]) => [ids.get(k), v])));
  while (q.criteria.length < 2) q.criteria.push({});
  q.totals = !!view.totals; q.uniqueValues = !!view.uniqueValues; q.uniqueRecords = !!view.uniqueRecords; q.crosstab = !!view.crosstab;
  q.columnHeadings = view.columnHeadings || []; q.topValues = view.topValues ?? null; q.topPercent = view.topPercent ?? null; q.outputAllFields = !!view.outputAllFields;
  q.sqlOnly = null;
}
