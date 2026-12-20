export function newColumn(q, props) {
  q.nextColumn = (q.nextColumn ?? 0) + 1;
  return {id: 'k' + q.nextColumn, table: null, field: null, expression: null, alias: '', total: 'GROUP_BY', sort: '', show: true, crosstab: '', ...props};
}
export function isEmpty(c) { return !c.field && c.expression == null; }
/** Whether the grid has a column with a field or an expression. */
