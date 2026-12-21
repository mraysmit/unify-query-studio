import {isEmpty} from './columns.js';

/**
 * Each card's place, and its size once resized, by alias; and the grid's column widths once one is set, by
 * position among the columns that are saved (empty ones are not), as saved with the query.
 */
export function layout(q, view) {
  const saved = {sources: Object.fromEntries(q.sources.map(s => [s.alias, s.w ? {x: s.x, y: s.y, w: s.w, h: s.h} : {x: s.x, y: s.y}]))};
  const columns = q.columns.filter(c => !isEmpty(c));
  if (columns.some(c => c.width)) saved.columns = columns.map(c => c.width ?? null);
  if (Object.keys(q.parameterTypes).length) saved.parameters = {...q.parameterTypes};
  if (columns.some(c => c.props)) saved.columnProps = columns.map(c => c.props ?? null);
  if (view === 'sql') saved.view = view; // saved in SQL view, it opens in SQL view, as in Access
  // Its SQL names the headings read when it was saved; opened, the crosstab reads them from the data again.
  if (q.crosstab && !q.columnHeadings.length) saved.headingsFromData = true;
  return saved;
}
/**
 * Puts cards back where a saved layout has them, at their saved size, and the grid's columns at their widths. A crosstab
 * saved with its headings read from the data has them read again: the ones its SQL names are cleared.
 */
export function placeCards(q, saved) {
  // A layout is data the page did not make: only finite numbers are taken, as they go into the markup.
  const number = v => v !== null && v !== '' && Number.isFinite(Number(v)) ? Number(v) : undefined;
  for (const s of q.sources) {
    const p = saved?.sources?.[s.alias]; if (!p) continue;
    const [x, y, w, h] = [p.x, p.y, p.w, p.h].map(number);
    if (x !== undefined) s.x = x;
    if (y !== undefined) s.y = y;
    if (w !== undefined && h !== undefined) Object.assign(s, {w, h});
  }
  q.columns.forEach((c, i) => { const w = number(saved?.columns?.[i]); if (w) c.width = w; const p = saved?.columnProps?.[i]; if (p) c.props = {...p}; });
  if (saved?.parameters) q.parameterTypes = {...saved.parameters};
  if (saved?.headingsFromData === true && q.crosstab) q.columnHeadings = [];
}
/** The Parameters dialog declared a type for a parameter, as Access's Query Parameters does; '' is as used. */
