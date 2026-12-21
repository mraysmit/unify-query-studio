// Pre-migration semantics for regression comparisons and building view fixtures only.
export * from '../../main/resources/META-INF/resources/js/editor/design.js';
function newColumn(q, props) {
  q.nextColumn = (q.nextColumn ?? 0) + 1;
  return {id: 'k' + q.nextColumn, table: null, field: null, expression: null, alias: '', total: 'GROUP_BY', sort: '', show: true, crosstab: '', ...props};
}

/** Adds a column for each of a source's fields, before a column (as a field dropped on it is) or at the end; returns them. */
export function addColumns(q, alias, fields, beforeId = null) {
  const added = fields.map(field => newColumn(q, {table: alias, field}));
  const at = q.columns.findIndex(c => c.id === beforeId);
  q.columns.splice(at < 0 ? q.columns.length : at, 0, ...added);
  return added;
}
/** Adds an empty column before a column, or at the end, as Access's Insert Columns does; returns it. */
export function insertColumn(q, beforeId) {
  const c = newColumn(q, {}), at = q.columns.findIndex(x => x.id === beforeId);
  q.columns.splice(at < 0 ? q.columns.length : at, 0, c);
  return c;
}
export function removeColumn(q, id) { q.columns = q.columns.filter(c => c.id !== id); }
/** Swaps a column with its neighbour (‹ and ›); false at either end. */
export function moveColumnBy(q, id, step) {
  const i = q.columns.findIndex(c => c.id === id), j = i + step;
  if (i < 0 || j < 0 || j >= q.columns.length) return false;
  [q.columns[i], q.columns[j]] = [q.columns[j], q.columns[i]];
  return true;
}
/** Puts a column in the place of the one it is dropped on, or at the end if none; false if nothing moves. */
export function moveColumn(q, id, targetId) {
  const from = q.columns.findIndex(c => c.id === id); if (from < 0) return false;
  const to = targetId ? q.columns.findIndex(c => c.id === targetId) : q.columns.length - 1;
  if (to < 0 || to === from) return false;
  q.columns.splice(to, 0, ...q.columns.splice(from, 1));
  return true;
}
/**
 * Field-cell text as Access reads it: an optional "Name:" before a field name or an expression. A bare
 * name is a field of the one source that has it, or of `current`'s source if that has it too.
 */
export function readField(q, text, current) {
  const m = text.match(/^\s*([A-Za-z_][A-Za-z0-9_ ]*?)\s*:(?!:)\s*(.+)$/s);
  const alias = m ? m[1] : null, body = (m ? m[2] : text).trim();
  const star = body.match(/^(.+)\.\*$/);
  if (star && q.sources.some(s => s.alias === star[1])) return {alias, table: star[1], field: '*', expression: null};
  const qualified = body.match(/^"?([^".]+)"?\."?([^".]+)"?$/);
  if (qualified && q.sources.find(s => s.alias === qualified[1])?.fields.some(f => f.name === qualified[2])) return {alias, table: qualified[1], field: qualified[2], expression: null};
  const preferred = current?.table && q.sources.find(s => s.alias === current.table)?.fields.some(f => f.name === body) ? current.table : null;
  const owners = q.sources.filter(s => s.fields.some(f => f.name === body));
  if (preferred || owners.length === 1) return {alias, table: preferred || owners[0].alias, field: body, expression: null};
  return {alias, table: null, field: null, expression: body};
}
/** A column's Field cell was edited: it becomes what the text says; an emptied cell changes nothing. */
export function setField(q, c, text) {
  if (!text.trim()) return;
  const f = readField(q, text, c);
  Object.assign(c, {table: f.table, field: f.field, expression: f.expression, alias: f.alias || ''}); // the cell holds the name too
}
/** Adds the column typed into the empty column; null for blank text. */
export function addTypedColumn(q, text) {
  if (!text.trim()) return null;
  const f = readField(q, text);
  const c = newColumn(q, {table: f.table, field: f.field, expression: f.expression, alias: f.alias || ''});
  q.columns.push(c);
  return c;
}
/** Turns the Total row on, with every column at Group By as in Access, or off. */
export function toggleTotals(q) {
  q.totals = !q.totals;
  if (q.totals) q.columns.forEach(c => { c.total = 'GROUP_BY'; });
  q.crosstab = q.crosstab && q.totals; // a crosstab is a totals query
}
/** Crosstab, as in Access: a totals query with the Crosstab row; again, a totals query without it. */
export function toggleCrosstab(q) {
  if (!q.totals) toggleTotals(q);
  q.crosstab = !q.crosstab;
}
/** Where clears Show, as in Access, and takes the column out of a crosstab. */
export function setTotal(c, total) {
  c.total = total;
  if (total === 'WHERE') Object.assign(c, {show: false, crosstab: ''});
}
// ---- Criteria rows

/** Sets a criteria cell; a row below the query's rows makes the rows up to it, the ones between empty. */
export function setCriteria(q, row, id, text) {
  while (q.criteria.length <= row) q.criteria.push({});
  if (text) q.criteria[row][id] = text; else delete q.criteria[row][id];
}
export function insertCriteriaRow(q, at) { q.criteria.splice(at, 0, {}); }
/** Removes a row, or empties it when only two are left; returns the row selected next. */
export function deleteCriteriaRow(q, at) {
  if (at >= q.criteria.length) return at; // an empty row below the query's: nothing to delete
  if (q.criteria.length > 2) q.criteria.splice(at, 1); else q.criteria[at] = {};
  return Math.min(at, q.criteria.length - 1);
}
/** Removes a source with its grid columns and joins. */
export function removeSource(q, alias) {
  q.sources = q.sources.filter(s => s.alias !== alias);
  q.columns = q.columns.filter(c => c.table !== alias);
  q.joins = q.joins.filter(j => j.left.source !== alias && j.right.source !== alias);
}
/** Joins two fields; returns why not when both are of the same source, otherwise null. */
export function addJoin(q, left, right, type = 'INNER') {
  if (left.source === right.source) return 'Join two different sources. Add a second copy of a table to join it to itself.';
  q.joins.push({type, left, right});
  return null;
}
export function removeJoin(q, index) { q.joins.splice(index, 1); }
export function declareParameter(q, name, type) {
  if (type) q.parameterTypes[name] = type; else delete q.parameterTypes[name];
}
/** The Table row chose a source: the column keeps its field if that source has it, otherwise waits for one. */
export function setTable(q, c, alias) {
  const keeps = c.field === '*' || q.sources.find(s => s.alias === alias).fields.some(f => f.name === c.field);
  Object.assign(c, {table: alias, field: keeps ? c.field : null});
}

// ---- To and from the server

/** Unique Values; setting it clears Unique Records, as in Access. */
export function setUniqueValues(q, on) {
  q.uniqueValues = on;
  if (on) q.uniqueRecords = false;
}
/** Unique Records; setting it clears Unique Values, as in Access. */
export function setUniqueRecords(q, on) {
  q.uniqueRecords = on;
  if (on) q.uniqueValues = false;
}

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
/** Column Headings as typed: SQL literals separated by commas, a comma inside quotes being part of its literal. */
export function readColumnHeadings(text) {
  return text.match(/(?:'(?:[^']|'')*'|[^,'])+/g)?.map(h => h.trim()).filter(Boolean) ?? [];
}
