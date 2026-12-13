// The page's markup: each function returns the HTML for one part of the page from the data it shows,
// without touching the page itself, so all of it is unit-tested in src/test/js. main.js puts it in place.
import {esc, NUMERIC, badge, formatValue} from './text.js';
import * as Design from './design.js';

export const ico = name => `<svg class="icon" aria-hidden="true"><use href="#i-${name}"/></svg>`;

// ---- Start card and sidebar

export function connectionsHtml(connections) {
  return connections.map(c => `<button class="connection" data-connection="${esc(c.id)}">${ico('database')}<span><strong>${esc(c.name)}</strong><small>${esc(c.dialect)}</small></span></button>`).join('')
    || '<p>You may not use any connection yet. Ask an administrator for access.</p>';
}
/** The schema as a muted prefix, then the name; the list is searched on the same text. */
function tableLabel(t) { return (t.qualifiedName.length > 1 ? `<span class="schema">${esc(t.qualifiedName.slice(0, -1).join('.'))}.</span>` : '') + esc(t.name); }
/** Whether a catalog table matches a (lower-case) search, on its schema and name. */
export function tableMatches(t, search) { return t.qualifiedName.join('.').toLowerCase().includes(search); }
function schemaAttribute(t, attribute) { return t.qualifiedName.length > 1 ? ` ${attribute}="${esc(t.qualifiedName.slice(0, -1).join('.'))}"` : ''; }

/**
 * The sidebar's table list for a (lower-case) search, as Access's Navigation Pane: a click selects a table and a
 * double-click opens it; its button adds it to the canvas, ✓ for a table with a card, + otherwise.
 */
export function catalogHtml(tables, q, search) {
  return tables.filter(t => tableMatches(t, search)).map(t => {
    const added = Design.onCanvas(q, t);
    const name = esc(t.qualifiedName.join('.'));
    return `<div class="catalog-table ${added ? 'added' : ''}" role="option" aria-selected="false" tabindex="0" data-table="${esc(t.name)}"${schemaAttribute(t, 'data-schema')} draggable="true" title="Double-click to open ${name}; drag it onto the canvas, or click +, to add it">${ico('table')}<span>${tableLabel(t)}</span>${t.type === 'VIEW' ? '<small>view</small>' : '<small></small>'}<button class="plus" aria-label="Add ${esc(t.name)}" title="Add ${name} to the canvas">${added ? '✓' : '+'}</button></div>`;
  }).join('') || '<p class="sidebar-empty">No tables found</p>';
}
/** The sidebar's saved queries, the open one marked. */
export function savedQueriesHtml(saved, openId) {
  return saved.map(s => `<div class="saved-query ${s.id === openId ? 'active' : ''}" data-query="${esc(s.id)}" title="${esc(s.description || '')}"><button class="open-query">${ico('query')}<span>${esc(s.name)}</span></button><button class="icon-button add-source" title="Add ${esc(s.name)} to the canvas as a source" aria-label="Add ${esc(s.name)} as a source">${ico('plus')}</button></div>`).join('')
    || '<div class="sidebar-empty">Saved queries appear here.</div>';
}

// ---- Table cards

const COLORS = ['violet', 'blue', 'teal', 'amber'];
/**
 * A card per source: `*` and each field, with a key on the primary key, a type badge and the declared type
 * on hover; a dot on fields in the grid; `picked` the selected fields.
 */
export function cardsHtml(q, {picked = null, selectedSource = null} = {}) {
  return q.sources.map((s, i) => {
    const used = new Set(q.columns.filter(c => c.table === s.alias).map(c => c.field));
    const rows = [{name: '*', type: null}, ...s.fields].map(f => {
      const title = f.name === '*' ? 'All fields' : `${f.type}${f.nullable === false ? ' · required' : ''}`;
      const on = Design.isPicked(picked, s.alias, f.name);
      return `<div class="table-field ${used.has(f.name) ? 'selected' : ''} ${on ? 'picked' : ''}" draggable="true" tabindex="0" role="button" aria-pressed="${on}" data-field="${esc(f.name)}" title="${esc(title)}" aria-label="${esc(s.alias + '.' + f.name)}"><span class="field-key" aria-hidden="true">${s.pk.includes(f.name) ? ico('key') : '·'}</span><span>${esc(f.name)}</span>${f.type ? `<span class="datatype">${esc(badge(f.type))}</span>` : ''}${used.has(f.name) ? '<span class="selected-dot"></span>' : ''}</div>`;
    }).join('');
    const size = s.w ? ` width: ${s.w}px; height: ${s.h}px;` : '';
    return `<article class="table-card${s.alias === selectedSource ? ' selected' : ''}" data-alias="${esc(s.alias)}" style="left: ${s.x}px; top: ${s.y}px;${size}"><div class="table-head ${s.kind === 'query' ? 'amber' : COLORS[i % 4]}" tabindex="0" role="button" title="Drag to move; arrow keys move it 10 px" aria-label="Move ${esc(s.alias)}">${ico(s.kind === 'query' ? 'query' : 'table')}<strong>${esc(s.alias)}</strong>${s.kind === 'view' ? '<small class="kind">view</small>' : ''}</div><button class="icon-button remove-table" title="Remove ${esc(s.alias)} with its grid columns and joins" aria-label="Remove ${esc(s.alias)}">${ico('close')}</button><div class="card-fields">${rows}</div><div class="resize-e" title="Drag to resize"></div><div class="resize-s" title="Drag to resize"></div><div class="resize-se" title="Drag to resize"></div></article>`;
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
  return `102px ${[...q.columns.map(c => c.width ? c.width + 'px' : 'var(--column-width)'), 'var(--column-width)'].join(' ')} 106px`;
}
/** A criteria cell's prompt: on the two labelled rows alone, and for Table.* on the first, saying why it takes none. */
function criteriaPrompt(all, r) {
  const prompt = all ? (r === 0 ? 'Add the field separately' : '') : ['Add a condition…', 'Or condition…'][r] ?? '';
  return prompt ? ` placeholder="${prompt}"` : '';
}
export function gridHtml(q, selectedId, {tableNames = true} = {}) {
  const labels = Design.rowLabels(q, tableNames);
  const select = (row, c, options, disabled) => `<select data-prop="${row}" aria-label="${esc(Design.fieldText(c))} ${row}" ${disabled ? 'disabled' : ''}>${options.map(([v, l]) => `<option value="${v}" ${(c[row] || '') === v ? 'selected' : ''}>${l}</option>`).join('')}</select>`;
  const columns = q.columns.map((c, i) => {
    const all = c.field === '*', totals = Design.totalsFor(q, c), text = Design.fieldText(c);
    return `<div class="grid-column ${selectedId === c.id ? 'selected' : ''}" data-column="${esc(c.id)}">
      <div class="grid-cell head" data-row="head" draggable="true" title="Drag to move the column"><span class="column-name" tabindex="0" title="Select the column; Delete removes it">${esc(c.alias || text)}</span><span class="col-resize" role="separator" aria-orientation="vertical" tabindex="0" aria-label="Resize the column ${esc(text)}"></span><div class="column-controls"><button data-move="-1" aria-label="Move ${esc(text)} left" ${i === 0 ? 'disabled' : ''}>‹</button><button data-move="1" aria-label="Move ${esc(text)} right" ${i === q.columns.length - 1 ? 'disabled' : ''}>›</button><button data-remove aria-label="Remove ${esc(text)}">×</button></div></div>
      <div class="grid-cell" data-row="field"><input data-prop="field" value="${esc(Design.cellText(c))}" aria-label="Field" autocomplete="off" spellcheck="false">${FIELD_DROP}</div>
      ${tableNames ? `<div class="grid-cell" data-row="table">${tableSelect(q, c)}</div>` : ''}
      ${q.totals ? `<div class="grid-cell" data-row="total">${select('total', c, totals, all)}</div>` : ''}
      ${q.crosstab ? `<div class="grid-cell" data-row="crosstab">${select('crosstab', c, CROSSTAB, all)}</div>` : ''}
      <div class="grid-cell" data-row="sort">${select('sort', c, [['', 'Not sorted'], ['ASC', 'Ascending'], ['DESC', 'Descending']], all)}</div>
      ${q.crosstab ? '' : `<div class="grid-cell" data-row="show"><input type="checkbox" data-prop="show" aria-label="Show ${esc(text)}" ${c.show ? 'checked' : ''}></div>`}
      ${Array.from({length: Design.criteriaShown(q)}, (_, r) => q.criteria[r] ?? {}).map((row, r) => `<div class="grid-cell criteria-cell" data-row="c${r}"><input data-criteria="${r}" value="${esc(row[c.id] || '')}" aria-label="${r === 0 ? 'Criteria' : 'or'} for ${esc(text)}"${criteriaPrompt(all, r)} autocomplete="off" spellcheck="false" ${all ? 'disabled' : ''}></div>`).join('')}
    </div>`;
  }).join('');
  const blankColumn = `<div class="grid-column blank"><div class="grid-cell head" data-row="head"></div><div class="grid-cell" data-row="field"><input data-blank aria-label="New field or expression" placeholder="Field or expression" autocomplete="off" spellcheck="false">${FIELD_DROP}</div>${labels.slice(2).map(() => '<div class="grid-cell"></div>').join('')}</div>`;
  return {
    template: gridTemplate(q),
    html: `<div class="grid-labels">${labels.map(l => `<div class="grid-label">${l}</div>`).join('')}</div>${columns}${blankColumn}<div class="grid-add"><button id="addFieldButton" title="Pick a source and field">+ Add field</button></div>`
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
  const shownTables = tab === 'queries' ? [] : tables.filter(t => tableMatches(t, search));
  const queries = tab === 'tables' ? [] : saved.filter(s => s.name.toLowerCase().includes(search) && s.id !== openId);
  return shownTables.map(t => `<label class="pick">${ico('table')}<input type="checkbox" data-pick="${esc(t.name)}"${schemaAttribute(t, 'data-pick-schema')}><span>${tableLabel(t)}</span><small>${t.type === 'VIEW' ? 'view' : ''}</small></label>`).join('')
    + queries.map(s => `<label class="pick">${ico('query')}<input type="checkbox" data-pick-query="${esc(s.id)}"><span>${esc(s.name)}</span><small>query</small></label>`).join('')
    || '<p>Nothing to add here.</p>';
}
