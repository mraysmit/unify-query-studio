// The page's markup: each function returns the HTML for one part of the page from the data it shows,
// without touching the page itself, so all of it is unit-tested in src/test/js. main.js puts it in place.
import {esc, NUMERIC, formatValue} from './text.js';
import * as Design from './design.js';

export const ico = name => `<svg class="icon" aria-hidden="true"><use href="#i-${name}"/></svg>`;

// ---- Start card and sidebar

export const isSample = c => c.id === 'northstar' || c.id === 'northstar-secondary';

/** Both shortcut lists leave the reserved samples to the Open database dialog. */
export function connectionsHtml(connections, current, canOpen = false, recentIds = null) {
  const available = connections.filter(c => !isSample(c));
  if (!available.length && !canOpen) return '<p>You may not use any connection yet. Ask an administrator for access.</p>';
  const buttons = list => list.map(c => {
    const button = `<button class="connection" data-connection="${esc(c.id)}"${c.id === current ? ' aria-current="true"' : ''}>${ico('database')}<span><strong>${esc(c.name)}</strong><small>${esc(c.dialect)}${c.id === current ? ' · open now' : ''}</small></span></button>`;
    if (!c.personal || c.id === current) return button;
    return `<div class="personal-row">${button}<button class="forget" data-forget="${esc(c.id)}" aria-label="Forget ${esc(c.name)}">Forget</button></div>`;
  }).join('');
  if (!recentIds) return buttons(available);
  const ids = new Set(recentIds);
  const recent = [...ids].map(id => available.find(c => c.id === id)).filter(Boolean);
  const others = available.filter(c => !ids.has(c.id));
  const clear = recent.length ? '<button type="button" data-clear-recent title="Clear history and keep all connections">Clear list</button>' : '';
  return `<section class="recent-files" aria-label="Recent files"><div class="recent-head"><h3>Recent files</h3>${clear}</div>
    ${buttons(recent) || '<p>No recent files</p>'}</section>`
    + (others.length ? '<h3 class="other-databases">Other databases</h3>' + buttons(others) : '');
}
/** The schema as a muted prefix, then the name; the list is searched on the same text. */
function tableLabel(t) { return (t.qualifiedName.length > 1 ? `<span class="schema">${esc(t.qualifiedName.slice(0, -1).join('.'))}.</span>` : '') + esc(t.name); }
/** Whether a catalog table matches a (lower-case) search, on its schema and name. */
export function tableMatches(t, search) { return t.qualifiedName.join('.').toLowerCase().includes(search); }
function schemaAttribute(t, attribute) { return t.qualifiedName.length > 1 ? ` ${attribute}="${esc(t.qualifiedName.slice(0, -1).join('.'))}"` : ''; }

/** The Navigation Pane's tables for a (lower-case) search: an icon and a name each, as Access's. */
export function catalogHtml(tables, q, search) {
  return tables.filter(t => tableMatches(t, search)).map(t => {
    return `<button class="catalog-table" data-table="${esc(t.name)}"${schemaAttribute(t, 'data-schema')} draggable="true" title="Double-click to open ${esc(t.qualifiedName.join('.'))}; drag it onto the upper pane to add it to the query">${ico('table')}<span>${tableLabel(t)}</span>${t.type === 'VIEW' ? '<small>view</small>' : '<small></small>'}</button>`;
  }).join('') || '<p class="sidebar-empty">No tables found</p>';
}
/** The Navigation Pane's saved queries, the open one marked; each is dragged into the upper pane to be a source. */
export function savedQueriesHtml(saved, openId) {
  return saved.map(s => `<div class="saved-query ${s.id === openId ? 'active' : ''}" draggable="true" data-query="${esc(s.id)}" title="${esc(s.description || '')}"><button class="open-query">${ico('query')}<span>${esc(s.name)}</span></button></div>`).join('')
    || '<div class="sidebar-empty">Saved queries appear here.</div>';
}

// ---- Table cards

/**
 * A card per source, as Access's field list: a title bar with its name, then `*` and each field, with a key on
 * the primary key and the declared type on hover; `picked` the selected fields.
 */
const KIND = {table: 'Table', view: 'View', query: 'Saved query'};
export function cardsHtml(q, {picked = null, selectedSource = null} = {}) {
  return q.sources.map((s, i) => {
    const rows = [{name: '*', type: null}, ...s.fields].map(f => {
      const title = f.name === '*' ? 'All fields' : `${f.type}${f.nullable === false ? ' · required' : ''}`;
      const on = Design.isPicked(picked, s.alias, f.name);
      return `<div class="table-field ${on ? 'picked' : ''}" draggable="true" tabindex="0" role="button" aria-pressed="${on}" data-field="${esc(f.name)}" title="${esc(title)}" aria-label="${esc(s.alias + '.' + f.name)}"><span class="field-key" aria-hidden="true">${s.pk.includes(f.name) ? ico('key') : ''}</span><span>${esc(f.name)}</span></div>`;
    }).join('');
    const size = s.w ? ` width: ${s.w}px; height: ${s.h}px;` : '';
    return `<article class="table-card${s.alias === selectedSource ? ' selected' : ''}" data-alias="${esc(s.alias)}" style="left: ${s.x}px; top: ${s.y}px;${size}"><div class="table-head" tabindex="0" role="button" title="${esc(KIND[s.kind])}: drag to move; arrow keys move it 10 px" aria-label="Move ${esc(s.alias)}"><strong>${esc(s.alias)}</strong></div><div class="card-fields">${rows}</div><div class="resize-e" title="Drag to resize"></div><div class="resize-s" title="Drag to resize"></div><div class="resize-se" title="Drag to resize"></div></article>`;
  }).join('');
}

// ---- The design grid

/**
 * The design grid: the row labels, a column per grid column (`selectedId` marked), the empty column and
 * Add field; `template` is its grid-template-columns.
 */
/** The Crosstab row's choices, as in Access. */
const CROSSTAB = [['', '(not shown)'], ['ROW_HEADING', 'Row Heading'], ['COLUMN_HEADING', 'Column Heading'], ['VALUE', 'Value']];
const FIELD_DROP = '<button class="field-drop" tabindex="-1" aria-label="List the fields" title="List the fields (Alt+Down)">▾</button>';
/** The Table row: a drop-down of the sources, as in Access; blank and fixed for an expression. */
function tableSelect(q, c) {
  const options = [...(c.table ? [] : [['', '']]), ...q.sources.map(s => [s.alias, s.alias])];
  return `<select data-prop="table" aria-label="Table of ${esc(Design.fieldText(c))}" ${c.expression != null ? 'disabled' : ''}>${options.map(([v, l]) => `<option value="${esc(v)}" ${v === (c.table ?? '') ? 'selected' : ''}>${esc(l)}</option>`).join('')}</select>`;
}
/** The grid's columns: the labels, each column at its own width or the default, the empty column and Add field. */
export function gridTemplate(q) {
  return `102px ${[...q.columns.map(c => c.width ? c.width + 'px' : 'var(--column-width)'), 'var(--column-width)'].join(' ')} minmax(var(--column-width), 1fr)`;
}
export function gridHtml(q, selectedId, {tableNames = true} = {}) {
  const labels = Design.rowLabels(q, tableNames);
  const select = (row, c, options, disabled) => `<select data-prop="${row}" aria-label="${esc(Design.fieldText(c))} ${row}" ${disabled ? 'disabled' : ''}>${options.map(([v, l]) => `<option value="${v}" ${(c[row] || '') === v ? 'selected' : ''}>${l}</option>`).join('')}</select>`;
  const columns = q.columns.map((c, i) => {
    const all = c.field === '*', totals = Design.totalsFor(q, c), text = Design.fieldText(c);
    return `<div class="grid-column ${selectedId === c.id ? 'selected' : ''}" data-column="${esc(c.id)}">
      <div class="grid-cell head" data-row="head" draggable="true" title="Click to select the column; drag to move it"><span class="column-name" role="button" tabindex="0" aria-label="Select the column ${esc(c.alias || text)}"></span><span class="col-resize" role="separator" aria-orientation="vertical" tabindex="0" aria-label="Resize the column ${esc(text)}"></span></div>
      <div class="grid-cell" data-row="field"><input data-prop="field" value="${esc(Design.cellText(c))}" aria-label="Field" autocomplete="off" spellcheck="false">${FIELD_DROP}</div>
      ${tableNames ? `<div class="grid-cell" data-row="table">${tableSelect(q, c)}</div>` : ''}
      ${q.totals ? `<div class="grid-cell" data-row="total">${select('total', c, totals, all)}</div>` : ''}
      ${q.crosstab ? `<div class="grid-cell" data-row="crosstab">${select('crosstab', c, CROSSTAB, all)}</div>` : ''}
      <div class="grid-cell" data-row="sort">${select('sort', c, [['', ''], ['ASC', 'Ascending'], ['DESC', 'Descending']], all)}</div>
      ${q.crosstab ? '' : `<div class="grid-cell" data-row="show"><input type="checkbox" data-prop="show" aria-label="Show ${esc(text)}" ${c.show ? 'checked' : ''}></div>`}
      ${Array.from({length: Design.criteriaShown(q)}, (_, r) => q.criteria[r] ?? {}).map((row, r) => `<div class="grid-cell criteria-cell" data-row="c${r}"><input data-criteria="${r}" value="${esc(row[c.id] || '')}" aria-label="${r === 0 ? 'Criteria' : 'or'} for ${esc(text)}" ${all ? 'title="Add the field separately, with Show cleared, to sort or filter on it"' : ''} autocomplete="off" spellcheck="false" ${all ? 'disabled' : ''}></div>`).join('')}
    </div>`;
  }).join('');
  const blankColumn = `<div class="grid-column blank"><div class="grid-cell head" data-row="head"></div><div class="grid-cell" data-row="field"><input data-blank aria-label="New field or expression" autocomplete="off" spellcheck="false">${FIELD_DROP}</div>${labels.slice(2).map(() => '<div class="grid-cell"></div>').join('')}</div>`;
  return {
    template: gridTemplate(q),
    html: `<div class="grid-labels">${labels.map(l => `<div class="grid-label">${l && l + ':'}</div>`).join('')}</div>${columns}${blankColumn}<div class="grid-filler" aria-hidden="true"></div>`
  };
}

// ---- Results

/**
 * A run's rows: a row-number column, numbers right-aligned, NULL in grey; or a note that nothing matched. Each
 * column's properties (`props`, as the grid has them) give its heading (Caption), its tooltip (Description) and
 * how its values look (Format, Decimal Places), as Access's datasheet shows them.
 */
export function resultsHtml(result, props = [], locale = undefined) {
  const numeric = result.columns.map(c => NUMERIC.has(c.type)), p = i => props[i] ?? {};
  return result.rows.length
    ? `<table class="result-table"><thead><tr><th class="row-index" scope="col">#</th>${result.columns.map((c, i) => `<th class="${numeric[i] ? 'num' : ''}" scope="col" data-name="${esc(c.name)}" title="${esc(p(i).description)}">${esc(p(i).caption || c.name)}<span class="col-resize" role="separator" aria-orientation="vertical" tabindex="0" aria-label="Resize the column ${esc(c.name)}" aria-valuemin="40" aria-valuemax="2000"></span></th>`).join('')}</tr></thead><tbody>${result.rows.map((row, n) => `<tr><td class="row-index">${n + 1}</td>${row.map((v, i) => `<td class="${numeric[i] ? 'num' : ''}">${v == null ? '<span class="null-value">NULL</span>' : esc(formatValue(v, p(i), locale))}</td>`).join('')}</tr>`).join('')}</tbody></table>`
    : `<div class="empty-state">${ico('search')}<strong>No matching rows</strong><span>Try changing the criteria or a join.</span></div>`;
}

// ---- The Add Tables pane

/** The pane's list for its tab (tables, queries or all) and a (lower-case) search; never the open query itself. */
export function picksHtml(tables, saved, openId, tab, search) {
  if (tab === 'links') return '<p>This connection has no linked tables: Query Studio reads one database.</p>'; // Access's Links tab
  const shownTables = tab === 'queries' ? [] : tables.filter(t => tableMatches(t, search));
  const queries = tab === 'tables' ? [] : saved.filter(s => s.name.toLowerCase().includes(search) && s.id !== openId);
  return shownTables.map(t => `<label class="pick" draggable="true">${ico('table')}<input type="checkbox" data-pick="${esc(t.name)}"${schemaAttribute(t, 'data-pick-schema')}><span>${tableLabel(t)}</span><small>${t.type === 'VIEW' ? 'view' : ''}</small></label>`).join('')
    + queries.map(s => `<label class="pick">${ico('query')}<input type="checkbox" data-pick-query="${esc(s.id)}"><span>${esc(s.name)}</span><small>query</small></label>`).join('')
    || '<p>Nothing to add here.</p>';
}
