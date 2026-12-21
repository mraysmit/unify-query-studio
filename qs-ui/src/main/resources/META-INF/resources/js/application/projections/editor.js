import {rowLabels,criteriaShown,fieldText,cellText} from '../../editor/design.js';
export {isPicked} from '../../editor/navigation.js';

const labels = {GROUP_BY:'Group By',SUM:'Sum',AVG:'Avg',MIN:'Min',MAX:'Max',COUNT:'Count',
  STDEV:'StDev',VAR:'Var',EXPRESSION:'Expression',WHERE:'Where'};

function totalOptions(menus,column) {
  if (!menus || menus.failed) return [];
  const source = menus.sources.find(s=>s.alias === column.table);
  const options = column.expression != null ? menus.expression
    : source && column.field != null && Object.hasOwn(source.totals,column.field)
      ? source.totals[column.field] : menus.other;
  return options.map(key=>[key,labels[key]]);
}

export function gridModel(q,selectedId,tableNames,menus) {
  return {
    selectedId, tableNames, labels:rowLabels(q,tableNames), rows:criteriaShown(q),
    sources:q.sources.map(({alias}) => ({alias})),
    totalsFailed:!!menus?.failed, totals:q.totals, crosstab:q.crosstab, criteria:q.criteria,
    columns:q.columns.map(c=>({...c, choices:totalOptions(menus,c), text:fieldText(c), cell:cellText(c)}))
  };
}
