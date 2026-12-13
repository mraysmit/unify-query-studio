// The query model: a design (sources, joins, grid columns, criteria and query options) and every edit
// the designer makes to it. Each function changes the query it is given and nothing else: no DOM and no
// server, so all of it is unit-tested in src/test/js. main.js keeps the open query and draws it.
import {NUMERIC} from './text.js';

export const TOTALS = [['GROUP_BY', 'Group By'], ['SUM', 'Sum'], ['AVG', 'Avg'], ['MIN', 'Min'], ['MAX', 'Max'], ['COUNT', 'Count'],
  ['STDEV', 'StDev'], ['VAR', 'Var'], ['EXPRESSION', 'Expression'], ['WHERE', 'Where']];
const NUMBERS_ONLY = new Set(['SUM', 'AVG', 'STDEV', 'VAR']);
export const WHERE_SHOWN = "Query Studio can't display the field for which you entered Where in the Total row. To show the field, add it to the grid a second time.";

let nextId = 1;
/** A column id unique on this page; the server's ids are replaced by these when a design comes back. */
function columnId() { return 'k' + (nextId++); }

export function blank() {
  return {id: null, version: null, name: 'Untitled query', description: '', sources: [], joins: [], columns: [], criteria: [{}, {}],
    totals: false, uniqueValues: false, uniqueRecords: false, topValues: null, topPercent: null, outputAllFields: false, sqlOnly: null, drift: [], parameterTypes: {},
    crosstab: false, columnHeadings: []};
}

// ---- Names

/** A table is known by its qualified name: schema and name, or the name alone in a database without schemas. */
export function sameName(a, b) { return a.length === b.length && a.every((part, i) => part === b[i]); }
/** A table's qualified name from its name and schema (the schema may be missing). */
export function tableName(name, schema) { return schema ? [schema, name] : [name]; }
/** Whether a catalog table has a card on the canvas. */
export function onCanvas(q, table) { return q.sources.some(s => sameName(s.table, table.qualifiedName)); }

// ---- Grid columns

function newColumn(props) {
  return {id: columnId(), table: null, field: null, expression: null, alias: '', total: 'GROUP_BY', sort: '', show: true, crosstab: '', ...props};
}
/** Adds a column for each of a source's fields, before a column (as a field dropped on it is) or at the end; returns them. */
export function addColumns(q, alias, fields, beforeId = null) {
  const added = fields.map(field => newColumn({table: alias, field}));
  const at = q.columns.findIndex(c => c.id === beforeId);
  q.columns.splice(at < 0 ? q.columns.length : at, 0, ...added);
  return added;
}
/** Adds an empty column before a column, or at the end, as Access's Insert Columns does; returns it. */
export function insertColumn(q, beforeId) {
  const c = newColumn({}), at = q.columns.findIndex(x => x.id === beforeId);
  q.columns.splice(at < 0 ? q.columns.length : at, 0, c);
  return c;
}
/** A column with nothing in its Field cell yet; Access leaves such columns out of the query. */
export function isEmpty(c) { return !c.field && c.expression == null; }
/** Whether the grid has a column with a field or an expression. */
export function hasFields(q) { return q.columns.some(c => !isEmpty(c)); }
/** A grid column's width, set at its header's edge; between 60 and 1000 px. */
export function setColumnWidth(c, width) { c.width = Math.round(Math.min(1000, Math.max(60, width))); }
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
/** The Field cell's text, as Access shows it: the output name, if one is given, before the field: `Name: expression`. */
export function cellText(c) { return c.alias ? `${c.alias}: ${fieldText(c)}` : fieldText(c); }
/** The field's name, Table.* or the expression. */
export function fieldText(c) { return c.expression != null ? c.expression : c.field === '*' ? c.table + '.*' : c.field ?? ''; }
export function fieldType(q, c) { return q.sources.find(s => s.alias === c.table)?.fields.find(f => f.name === c.field)?.type; }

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
  const c = newColumn({table: f.table, field: f.field, expression: f.expression, alias: f.alias || ''});
  q.columns.push(c);
  return c;
}

// ---- Totals and Show

/** The Total options for a column: Sum, Avg, StDev and Var only for numbers and expressions. */
export function totalsFor(q, c) {
  const numeric = c.expression != null || NUMERIC.has(fieldType(q, c));
  return TOTALS.filter(([v]) => numeric || !NUMBERS_ONLY.has(v));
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
/** A crosstab with its parts: a Row Heading or more, one Column Heading and one Value. */
export function crosstabComplete(q) {
  const roles = q.columns.filter(c => !isEmpty(c)).map(c => c.crosstab);
  const count = role => roles.filter(r => r === role).length;
  return q.crosstab && count('ROW_HEADING') > 0 && count('COLUMN_HEADING') === 1 && count('VALUE') === 1;
}
/** Column Headings as typed: SQL literals separated by commas, a comma inside quotes being part of its literal. */
export function readColumnHeadings(text) {
  return text.match(/(?:'(?:[^']|'')*'|[^,'])+/g)?.map(h => h.trim()).filter(Boolean) ?? [];
}
export function columnHeadingsText(q) {
  return q.columnHeadings.join(', ');
}
/** Where clears Show, as in Access, and takes the column out of a crosstab. */
export function setTotal(c, total) {
  c.total = total;
  if (total === 'WHERE') Object.assign(c, {show: false, crosstab: ''});
}
/** A Where column cannot be shown while totals are on ({@link WHERE_SHOWN} says why). */
export function canShow(q, c) { return !(q.totals && c.total === 'WHERE'); }
/** The criteria rows the grid shows: the query's, and empty ones below them to nine in all, as Access's grid shows. */
export const GRID_CRITERIA_ROWS = 9;
export function criteriaShown(q) { return Math.max(q.criteria.length, GRID_CRITERIA_ROWS); }
/**
 * The grid's row labels, as Access's: the Table row only while Table Names is on, no Alias row (the output name goes
 * in the Field cell), and only the first two criteria rows labelled, Criteria and or.
 */
export function rowLabels(q, tableNames = true) {
  return ['', 'Field', ...(tableNames ? ['Table'] : []), ...(q.totals ? ['Total'] : []), ...(q.crosstab ? ['Crosstab', 'Sort'] : ['Sort', 'Show']),
    ...Array.from({length: criteriaShown(q)}, (_, r) => r === 0 ? 'Criteria' : r === 1 ? 'or' : '')];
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

// ---- Sources, joins and card places

function defaultPlace(i) { return {x: 40 + (i % 3) * 300, y: 30 + Math.floor(i / 3) * 250}; }
/**
 * A card for a source the server added: `index` places it in rows of three unless `position` (where it
 * was dropped) says otherwise; `type` is the catalog's (VIEW for a view).
 */
export function sourceOf(source, fields, index, position, type) {
  const place = defaultPlace(index);
  return {alias: source.alias, table: source.table, x: Math.round(position?.x ?? place.x), y: Math.round(position?.y ?? place.y),
    kind: source.table[0] === 'queries' && source.table.length === 2 ? 'query' : type === 'VIEW' ? 'view' : 'table',
    pk: fields.filter(f => f.key).map(f => f.name), fields: fields.map(f => ({name: f.name, type: f.type, nullable: f.nullable, references: f.references ?? null}))};
}
/** Adds a source the server added, with the joins it found (foreign keys, AutoJoin). */
export function addSource(q, source, fields, joins, position, type) {
  q.sources.push(sourceOf(source, fields, q.sources.length, position, type));
  q.joins.push(...joins);
}
/**
 * Which end of a join a foreign key makes the "one" end: 'left' or 'right', the end whose field the other end's
 * field refers to; null for a join no foreign key backs. Access marks these ends 1 and ∞.
 */
export function oneEnd(q, j) {
  const source = alias => q.sources.find(s => s.alias === alias);
  const refers = (from, to) => {
    const ref = source(from.source)?.fields.find(f => f.name === from.column)?.references, target = source(to.source);
    return !!ref && !!target && target.kind !== 'query' && sameName(ref.table, target.table) && ref.column === to.column;
  };
  return refers(j.right, j.left) ? 'left' : refers(j.left, j.right) ? 'right' : null;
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
/** Lays the cards out in rows of three. */
export function arrange(q) { q.sources.forEach((s, i) => Object.assign(s, defaultPlace(i))); }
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
  return saved;
}
/** Puts cards back where a saved layout has them, at their saved size, and the grid's columns at their widths. */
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
}
/** The Parameters dialog declared a type for a parameter, as Access's Query Parameters does; '' is as used. */
export function declareParameter(q, name, type) {
  if (type) q.parameterTypes[name] = type; else delete q.parameterTypes[name];
}
/** Resizes a card, as Access's field lists are resized: never smaller than a header and a field, nor off the canvas. */
export function resizeCard(q, alias, w, h) {
  const clamp = (v, min) => Math.min(2000, Math.max(min, Math.round(v)));
  Object.assign(q.sources.find(s => s.alias === alias), {w: clamp(w, 160), h: clamp(h, 80)});
}
/** Size to Fit, as on Access's field list menu: the card takes the size that shows all its fields again. */
export function sizeToFit(q, alias) {
  const s = q.sources.find(x => x.alias === alias);
  delete s.w; delete s.h;
}

// ---- Selecting fields on a card

/** Every field of a source, as double-clicking its header selects them. */
export function selectAll(q, alias) { return {source: alias, fields: q.sources.find(s => s.alias === alias).fields.map(f => f.name)}; }
export function isPicked(picked, alias, field) { return picked?.source === alias && picked.fields.includes(field); }
/** What a field brings to the grid: the whole selection if it is part of it, otherwise the field alone. */
export function pickedWith(picked, alias, field) { return isPicked(picked, alias, field) ? picked.fields : [field]; }

/**
 * The selection after a click on a field, as in Access's field lists: a click selects the field alone,
 * Ctrl-click adds it or takes it out, and Shift-click selects the range from the last field clicked
 * (the anchor). A selection belongs to one source and keeps the card's order; none is left as null.
 */
export function clickField(q, picked, alias, field, {ctrl = false, shift = false} = {}) {
  const order = q.sources.find(s => s.alias === alias).fields.map(f => f.name);
  const same = picked?.source === alias;
  if (shift && same && picked.anchor) {
    const [a, b] = [order.indexOf(picked.anchor), order.indexOf(field)].sort((x, y) => x - y);
    return {source: alias, fields: order.slice(a, b + 1), anchor: picked.anchor};
  }
  if (ctrl && same) {
    const fields = picked.fields.includes(field) ? picked.fields.filter(f => f !== field) : [...picked.fields, field];
    return fields.length ? {source: alias, fields: order.filter(f => fields.includes(f)), anchor: field} : null;
  }
  return {source: alias, fields: [field], anchor: field};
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
/** Top Values as the Return box shows it. */
export function topValuesText(q) { return q.topPercent != null ? q.topPercent + '%' : q.topValues == null ? '' : String(q.topValues); }

// ---- A column's properties, as Access's field properties in a query: Description, Format, Decimal Places, Caption

/** Sets one of a column's properties; an empty value removes it. They change how the preview shows it, not the SQL. */
export function setColumnProp(c, key, value) {
  c.props = {...c.props};
  if (value === '' || value == null) delete c.props[key]; else c.props[key] = value;
}
/**
 * The properties of each of a run's result columns: those of the grid's shown columns, in order, after the
 * fields Output All Fields puts first.
 */
export function resultProps(q, count) {
  const shown = q.columns.filter(c => !isEmpty(c) && c.show);
  return Array.from({length: count}, (_, i) => shown[i - (count - shown.length)]?.props ?? {});
}

// ---- Expression Builder, as Access's: elements, their categories, and the values in a category

export const BUILDER_OPERATORS = [['Arithmetic', ['+', '-', '*', '/']], ['Comparison', ['=', '<>', '<', '>', '<=', '>=']],
  ['Logical', ['AND', 'OR', 'NOT']], ['String', ['||', 'LIKE']]];
/** The Builder's elements: the query's sources (saved queries among them), then Functions, Constants and Operators. */
export function builderElements(q) { return [...q.sources.map(s => s.alias), 'Functions', 'Constants', 'Operators']; }
/** What an element holds: a source's fields, the function groups, the constants, or the operator groups. */
export function builderCategories(q, functions, element) {
  if (element === 'Functions') return functions.map(g => g.name);
  if (element === 'Constants') return ['Constants'];
  if (element === 'Operators') return BUILDER_OPERATORS.map(([group]) => group);
  return q.sources.find(s => s.alias === element).fields.map(f => f.name);
}
/** The items in a category; a source's fields are inserted from the categories themselves. */
export function builderValues(functions, element, category) {
  if (element === 'Functions') return functions.find(g => g.name === category).functions.map(f => f.name);
  if (element === 'Constants') return ['TRUE', 'FALSE', 'NULL'];
  if (element === 'Operators') return BUILDER_OPERATORS.find(([group]) => group === category)[1];
  return [];
}
/** What a double-click inserts: a field named with its source, a function's template, an operator or a constant. */
export function builderInsert(functions, element, category, value) {
  if (element === 'Functions') return functions.find(g => g.name === category).functions.find(f => f.name === value).template;
  if (element === 'Operators') return ` ${value} `;
  if (element === 'Constants') return value;
  return `"${element.replaceAll('"', '""')}"."${category.replaceAll('"', '""')}"`;
}
/** The «placeholder» around a position, as [start, end), for the Builder to select it; null if there is none. */
export function placeholderAt(text, at) {
  const open = text.lastIndexOf('«', at); if (open < 0) return null;
  const close = text.indexOf('»', open);
  return close >= at ? [open, close + 1] : null;
}

// ---- Renaming a source

/**
 * A source renamed through its Alias property: the card keeps its place, and the columns (by position among
 * those sent, as the server numbers them c1, c2…) and criteria take the server's rewritten text.
 */
export function renameSource(q, from, to, view) {
  for (const s of q.sources) if (s.alias === from) s.alias = to;
  for (const j of q.joins) for (const end of [j.left, j.right]) if (end.source === from) end.source = to;
  const sent = q.columns.filter(c => !isEmpty(c));
  sent.forEach((c, i) => { c.table = view.columns[i].table; c.expression = view.columns[i].expression ?? null; });
  q.criteria.forEach((row, r) => sent.forEach((c, i) => { const text = view.criteria[r]?.['c' + (i + 1)]; if (text != null) row[c.id] = text; }));
  for (const c of q.columns) if (c.table === from) c.table = to; // an empty column waiting for one of its fields
}

// ---- The Field and Table drop-downs

/**
 * The Field drop-down's list, as in Access: Table.* and the fields of the column's source when its Table row
 * names one; otherwise (the empty column, an expression) every source's, each field named with its source.
 */
export function fieldChoices(q, c) {
  const source = c?.table && q.sources.find(s => s.alias === c.table);
  if (source) return [source.alias + '.*', ...source.fields.map(f => f.name)];
  return q.sources.flatMap(s => [s.alias + '.*', ...s.fields.map(f => s.alias + '.' + f.name)]);
}
/** The Table row chose a source: the column keeps its field if that source has it, otherwise waits for one. */
export function setTable(q, c, alias) {
  const keeps = c.field === '*' || q.sources.find(s => s.alias === alias).fields.some(f => f.name === c.field);
  Object.assign(c, {table: alias, field: keeps ? c.field : null});
}

// ---- Moving between grid cells

const STEPS = {ArrowRight: [1, 0], ArrowLeft: [-1, 0], ArrowDown: [0, 1], ArrowUp: [0, -1]};
/**
 * The grid cell a key moves to, as in Access's design grid: an arrow key to the next cell that way, Tab along
 * the row and on to the next row, Shift+Tab back. `cells[col][row]` says whether a cell can take the focus;
 * null when there is nowhere to go.
 */
/** The item a letter chooses in a grid list: the next that starts with it, round from the last, as in a Windows list; -1 for none. */
export function itemByLetter(labels, current, letter) {
  for (let i = 1; i <= labels.length; i++) {
    const at = (current + i) % labels.length;
    if (labels[at].toLowerCase().startsWith(letter.toLowerCase())) return at;
  }
  return -1;
}
export function moveInGrid(cells, at, key) {
  if (key === 'Tab' || key === 'Shift+Tab') {
    const rows = cells[0].length, order = [];
    for (let row = 0; row < rows; row++) for (let col = 0; col < cells.length; col++) order.push({col, row});
    const step = key === 'Tab' ? 1 : -1;
    for (let i = order.findIndex(p => p.col === at.col && p.row === at.row) + step; i >= 0 && i < order.length; i += step) {
      if (cells[order[i].col][order[i].row]) return order[i];
    }
    return null;
  }
  if (key === 'Ctrl+ArrowUp' || key === 'Ctrl+ArrowDown') {
    const rows = cells[at.col].map((cell, row) => cell ? row : -1).filter(row => row >= 0);
    const row = key === 'Ctrl+ArrowUp' ? rows[0] : rows.at(-1);
    return row === at.row ? null : {col: at.col, row};
  }
  const [dc, dr] = STEPS[key] ?? [0, 0];
  if (!dc && !dr) return null;
  for (let col = at.col + dc, row = at.row + dr; cells[col]?.[row] !== undefined; col += dc, row += dr) {
    if (cells[col][row]) return {col, row};
  }
  return null;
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
    const column = newColumn({table: c.table, field: c.field, expression: c.expression ?? null, alias: c.alias || '', total: c.total || 'GROUP_BY',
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
