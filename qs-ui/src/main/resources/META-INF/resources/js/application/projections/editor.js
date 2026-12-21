import {rowLabels,criteriaShown,totalsFor,fieldText,cellText} from '../../editor/design.js';
export {isPicked} from '../../editor/navigation.js';

export function gridModel(q,selectedId,tableNames) {
  return {
    selectedId, tableNames, labels:rowLabels(q,tableNames), rows:criteriaShown(q),
    sources:q.sources.map(({alias}) => ({alias})),
    totals:q.totals, crosstab:q.crosstab, criteria:q.criteria,
    columns:q.columns.map(c=>({...c, choices:totalsFor(q,c), text:fieldText(c), cell:cellText(c)}))
  };
}
