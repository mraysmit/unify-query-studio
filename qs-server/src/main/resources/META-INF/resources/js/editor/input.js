// ---- Top Values: a number of rows or, as in Access, a percentage (G30)

/**
 * Top Values as typed, as Access reads its Return box: a whole number of rows; a percentage such as 25%; a
 * decimal between 0 and 1, which is a percentage too; or nothing, 0 or All for every row. null if it is none of these.
 */
export function readTopValues(text) {
  const t = text.trim(), all = {topValues: null, topPercent: null};
  if (t === '' || t === '0' || t === 'All') return all;
  if (/^\d+$/.test(t)) return {topValues: Number(t), topPercent: null};
  const percent = /^(\d+(?:\.\d+)?)\s*%$/.exec(t)?.[1] ?? (/^0?\.\d+$/.test(t) ? String(Number((Number(t) * 100).toPrecision(12))) : null);
  return percent && Number(percent) > 0 && Number(percent) <= 100 ? {topValues: null, topPercent: Number(percent)} : null;
}
/** Top Values as the Return box shows it. */
export function topValuesText(q) { return q.topPercent != null ? q.topPercent + '%' : q.topValues == null ? '' : String(q.topValues); }

