/** The complete working grid, without presentation state or catalog metadata. */
export function designJson(q) {
  return {
    sources: q.sources.map(({alias,table})=>({alias,table})),
    joins: q.joins.map(({type,left,right})=>({type,left,right})),
    columns: q.columns.map(({id,table,field,expression,alias,total,sort,show,crosstab})=>
      ({id,table,field,expression,alias,total,sort,show,crosstab})),
    criteria:q.criteria, totals:q.totals, uniqueValues:q.uniqueValues, uniqueRecords:q.uniqueRecords,
    topValues:q.topValues, topPercent:q.topPercent, outputAllFields:q.outputAllFields,
    parameterTypes:q.parameterTypes, crosstab:q.crosstab, columnHeadings:q.columnHeadings
  };
}

/** Bind server cells to controls. Only a continuing grid edit keeps column layout by ID. */
export function applyDesign(q, view, sources, lastColumn = 0, places) {
  q.sources = sources;
  q.joins = view.joins.map(({type,left,right})=>({type,left,right}));
  q.columns = view.columns.map(c=>({
    ...places?.get(c.id),...c,expression:c.expression ?? null,alias:c.alias || '',total:c.total || 'GROUP_BY',
    sort:c.sort || '',show:c.show !== false,crosstab:c.crosstab || ''
  }));
  q.nextColumn = lastColumn;
  q.criteria = view.criteria ?? [{},{}];
  q.parameterTypes = view.parameterTypes ?? q.parameterTypes;
  q.totals = !!view.totals; q.uniqueValues = !!view.uniqueValues; q.uniqueRecords = !!view.uniqueRecords; q.crosstab = !!view.crosstab;
  q.columnHeadings = view.columnHeadings || []; q.topValues = view.topValues ?? null; q.topPercent = view.topPercent ?? null; q.outputAllFields = !!view.outputAllFields;
  q.sqlOnly = null;
}
