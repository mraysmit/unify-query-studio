// Unit tests for the page's markup: what each part of the page shows for a given query, without a browser.
import {test} from 'node:test';
import assert from 'node:assert/strict';
import * as view from '../../../main/resources/META-INF/resources/unify/js/view.js';
import * as design from '../../../main/resources/META-INF/resources/unify/js/design.js';

/** How many times `pattern` (a string or a regular expression) occurs in `html`. */
const count = (html, pattern) => (html.match(pattern instanceof RegExp ? new RegExp(pattern, 'g') : new RegExp(pattern.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'), 'g')) || []).length;
/** The markup of the element whose opening tag contains `marker`, up to the next element of `tag`. */
const part = (html, marker, tag) => { const at = html.indexOf(marker); assert.ok(at >= 0, `no ${marker}`); const start = html.lastIndexOf('<', at); return html.slice(start, html.indexOf(`<${tag}`, at + 1) === -1 ? undefined : html.indexOf(`<${tag}`, at + 1)); };

const ORDERS = {alias: 'Orders', table: ['Orders'], x: 40, y: 30, kind: 'table', pk: ['order_id'],
  fields: [{name: 'order_id', type: 'INTEGER', nullable: false}, {name: 'status', type: 'VARCHAR', nullable: true}, {name: 'total', type: 'DECIMAL', nullable: true}]};
const SAVED = {alias: 'Big orders', table: ['queries', 'q1'], x: 340, y: 30, kind: 'query', pk: [], fields: [{name: 'total', type: 'DECIMAL'}]};
function query(...sources) { const q = design.blank(); q.sources = structuredClone(sources); return q; }

// ---- Start card and sidebar

test('the start card lists each connection with its name and database, escaped', () => {
  const html = view.connectionsHtml([{id: 'n', name: 'North <star>', dialect: 'sqlite'}]);
  assert.match(html, /data-connection="n"/);
  assert.match(html, /<strong>North &lt;star&gt;<\/strong><small>sqlite<\/small>/);
  assert.match(view.connectionsHtml([]), /You may not use any connection yet/);
});

test('the table list shows each table as an option, with a button that adds it: + or, when it has a card, ✓', () => {
  const tables = [{name: 'Orders', qualifiedName: ['Orders'], type: 'TABLE'}, {name: 'Customers', qualifiedName: ['Customers'], type: 'TABLE'}];
  const html = view.catalogHtml(tables, query(ORDERS), '');
  assert.match(part(html, 'data-table="Orders"', 'div'), /<div class="catalog-table added" role="option" aria-selected="false" tabindex="0" data-table="Orders".*<button class="plus" aria-label="Add Orders" title="Add Orders to the canvas">✓<\/button><\/div>$/s);
  assert.match(part(html, 'data-table="Customers"', 'div'), /class="catalog-table ".*<button class="plus" aria-label="Add Customers"[^>]*>\+<\/button>/s);
});

test('the table list puts a schema before the name, finds on schema and name, and marks views', () => {
  const tables = [{name: 'Orders', qualifiedName: ['sales', 'Orders'], type: 'VIEW'}, {name: 'People', qualifiedName: ['hr', 'People'], type: 'TABLE'}];
  const html = view.catalogHtml(tables, query(), 'sales.ord');
  assert.equal(count(html, 'class="catalog-table'), 1);
  assert.match(html, /data-table="Orders" data-schema="sales"/);
  assert.match(html, /<span class="schema">sales\.<\/span>Orders/);
  assert.match(html, /<small>view<\/small>/);
  assert.match(view.catalogHtml(tables, query(), 'nothing'), /No tables found/);
});

test('the saved query list marks the open query', () => {
  const html = view.savedQueriesHtml([{id: 'a', name: 'First'}, {id: 'b', name: 'Second', description: 'Why'}], 'b');
  assert.match(part(html, 'data-query="b"', 'div'), /class="saved-query active".*title="Why"/s);
  assert.match(part(html, 'data-query="a"', 'div'), /class="saved-query "/);
  assert.match(view.savedQueriesHtml([], null), /Saved queries appear here/);
});

// ---- Table cards

test('a card shows * first, then each field with a key on the primary key, a type badge and the declared type', () => {
  const html = view.cardsHtml(query(ORDERS), {});
  assert.match(html, /data-alias="Orders" style="left: 40px; top: 30px;"/);
  assert.deepEqual([...html.matchAll(/data-field="([^"]+)"/g)].map(m => m[1]), ['*', 'order_id', 'status', 'total']);
  assert.match(part(html, 'data-field="*"', 'div'), /title="All fields"/);
  assert.match(part(html, 'data-field="order_id"', 'div'), /title="INTEGER · required".*#i-key.*<span class="datatype">123<\/span>/s);
  assert.match(part(html, 'data-field="status"', 'div'), /title="VARCHAR".*<span class="field-key" aria-hidden="true">·<\/span>.*abc/s);
});

test('a card has handles on its right edge, bottom edge and corner, and a resized card its size', () => {
  const q = query(ORDERS);
  assert.match(view.cardsHtml(q, {}), /<div class="resize-e"[^>]*><\/div><div class="resize-s"[^>]*><\/div><div class="resize-se"[^>]*><\/div><\/article>/);
  assert.doesNotMatch(view.cardsHtml(q, {}), /width:/);
  Object.assign(q.sources[0], {w: 300, h: 200});
  assert.match(view.cardsHtml(q, {}), /style="left: 40px; top: 30px; width: 300px; height: 200px;"/);
});

test('the selected card is marked', () => {
  const html = view.cardsHtml(query(ORDERS), {selectedSource: 'Orders'});
  assert.match(html, /class="table-card selected" data-alias="Orders"/);
  assert.match(view.cardsHtml(query(ORDERS), {}), /class="table-card" data-alias="Orders"/);
});

test('a field in the grid has a dot, and a selected field is pressed', () => {
  const q = query(ORDERS);
  design.addColumns(q, 'Orders', ['total']);
  const html = view.cardsHtml(q, {picked: {source: 'Orders', fields: ['status']}});
  assert.match(part(html, 'data-field="total"', 'div'), /class="table-field selected .*selected-dot/s);
  assert.match(part(html, 'data-field="status"', 'div'), /picked.*aria-pressed="true"/s);
  assert.match(part(html, 'data-field="order_id"', 'div'), /aria-pressed="false"/s);
  assert.doesNotMatch(html, /join-source/);
});

test('headers take turns in four colours, a saved query\'s is amber with its own icon, and a view says so', () => {
  const html = view.cardsHtml(query(ORDERS, SAVED, {...ORDERS, alias: 'V', kind: 'view'}), {});
  assert.match(part(html, 'data-alias="Orders"', 'div class="table-field'), /table-head violet/);
  assert.match(part(html, 'data-alias="Big orders"', 'div class="table-field'), /table-head amber.*#i-query/s);
  assert.match(part(html, 'data-alias="V"', 'div class="table-field'), /table-head teal.*<small class="kind">view<\/small>/s);
});

// ---- The design grid

test('without Table Names the grid has no Table row, and the empty column a cell for every row', () => {
  const q = query(ORDERS);
  design.addColumns(q, 'Orders', ['status']);
  const shown = view.gridHtml(q, null).html, hidden = view.gridHtml(q, null, {tableNames: false}).html;
  assert.equal(count(shown, 'data-row="table"'), 1);
  assert.equal(count(hidden, 'data-row="table"'), 0);
  assert.equal(count(hidden, '<div class="grid-label">Table</div>'), 0);
  for (const html of [shown, hidden]) {
    const blank = html.slice(html.indexOf('grid-column blank'));
    assert.equal(count(blank, 'class="grid-cell'), count(html, 'class="grid-label"'));
  }
});

test('the grid has a label column, a column per grid column, the empty column and Add field', () => {
  const q = query(ORDERS);
  design.addColumns(q, 'Orders', ['status', 'total']);
  const {html, template} = view.gridHtml(q, null);
  assert.equal(template, '102px var(--column-width) var(--column-width) var(--column-width) 106px');
  q.columns[1].width = 240;
  assert.equal(view.gridHtml(q, null).template, '102px var(--column-width) 240px var(--column-width) 106px');
  assert.match(part(html, 'data-row="head"', 'div'), /<span class="col-resize" role="separator" aria-orientation="vertical" tabindex="0" aria-label="Resize the column status"><\/span>/);
  // As Access's grid: no Alias row (the name goes in the Field cell), and nine criteria rows, only the first two labelled.
  assert.deepEqual([...html.matchAll(/<div class="grid-label">([^<]*)<\/div>/g)].map(m => m[1]), ['', 'Field', 'Table', 'Sort', 'Show', 'Criteria', 'or', '', '', '', '', '', '', '']);
  assert.equal(count(part(html, `data-column="${q.columns[0].id}"`, 'div class="grid-column'), 'criteria-cell'), 9);
  assert.match(html, /data-criteria="0" value="" aria-label="Criteria for status" placeholder="Add a condition…"/);
  assert.match(html, /data-criteria="1" value="" aria-label="or for status" placeholder="Or condition…"/);
  assert.match(html, /data-criteria="2" value="" aria-label="or for status" autocomplete/); // an unlabelled row has no prompt either
  assert.equal(count(html, /class="grid-column (selected)? ?"/), 2);
  assert.equal(count(html, 'class="grid-column blank"'), 1);
  assert.match(html, /id="addFieldButton"/);
});

test('the first column cannot move left nor the last right, and the selected column is marked', () => {
  const q = query(ORDERS);
  const [status, total] = design.addColumns(q, 'Orders', ['status', 'total']);
  const {html} = view.gridHtml(q, total.id);
  assert.match(part(html, `data-column="${status.id}"`, 'div class="grid-cell" data-row="field"'), /data-move="-1" aria-label="Move status left" disabled/);
  assert.match(part(html, `data-column="${total.id}"`, 'div class="grid-cell" data-row="field"'), /class="grid-column selected".*data-move="1" aria-label="Move total right" disabled/s);
});

test('a column shows its field after its output name, as Access\'s Field cell does, then its table, sort, Show and criteria', () => {
  const q = query(ORDERS);
  const [c] = design.addColumns(q, 'Orders', ['total']);
  Object.assign(c, {alias: 'Amount', sort: 'DESC', show: false});
  design.setCriteria(q, 1, c.id, "> 'a&b'");
  const {html} = view.gridHtml(q, null);
  assert.match(html, /<span class="column-name"[^>]*>Amount<\/span>/);
  assert.match(html, /data-prop="field" value="Amount: total"/);
  assert.doesNotMatch(html, /data-prop="alias"/);
  assert.match(html, /<select data-prop="table" aria-label="Table of total" ><option value="Orders" selected>Orders<\/option><\/select>/);
  assert.match(html, /<button class="field-drop" tabindex="-1" aria-label="List the fields" title="List the fields \(Alt\+Down\)">▾<\/button>/);
  assert.match(html, /<option value="DESC" selected>Descending/);
  assert.match(html, /data-prop="show" aria-label="Show total" >/);
  assert.match(html, /data-criteria="1" value="&gt; &#39;a&amp;b&#39;"/);
});

test('the Total row appears only in a totals query, with number totals only for numbers', () => {
  const q = query(ORDERS);
  design.addColumns(q, 'Orders', ['status', 'total']);
  assert.equal(count(view.gridHtml(q, null).html, 'data-row="total"'), 0);
  design.toggleTotals(q);
  const {html} = view.gridHtml(q, null);
  assert.equal(count(html, 'data-prop="total"'), 2);
  assert.equal(count(html, '<option value="SUM"'), 1);
});

test('a crosstab has the Crosstab row below Total and no Show row, as in Access', () => {
  const q = query(ORDERS);
  const [status] = design.addColumns(q, 'Orders', ['status', 'total']);
  design.toggleCrosstab(q);
  status.crosstab = 'COLUMN_HEADING';
  const {html} = view.gridHtml(q, null);
  assert.equal(count(html, 'data-row="crosstab"'), 2);
  assert.equal(count(html, 'data-row="show"'), 0);
  assert.ok(html.indexOf('data-row="total"') < html.indexOf('data-row="crosstab"'));
  assert.ok(html.indexOf('data-row="crosstab"') < html.indexOf('data-row="sort"'));
  assert.match(html, /<option value="" >\(not shown\)<\/option><option value="ROW_HEADING" >Row Heading<\/option><option value="COLUMN_HEADING" selected>Column Heading<\/option><option value="VALUE" >Value<\/option>/);
  // The empty column has a cell for each row the others have.
  assert.equal(count(html.slice(html.indexOf('grid-column blank')), 'grid-cell'), design.rowLabels(q).length);
  design.toggleCrosstab(q);
  assert.equal(count(view.gridHtml(q, null).html, 'data-row="crosstab"'), 0);
});

test('a Table.* column has no sort, total or criteria', () => {
  const q = query(ORDERS);
  design.addColumns(q, 'Orders', ['*']);
  design.toggleTotals(q);
  const {html} = view.gridHtml(q, null);
  assert.match(html, /data-prop="field" value="Orders.\*"/);
  for (const prop of ['data-prop="total"', 'data-prop="sort"', 'data-criteria="0"', 'data-criteria="1"']) {
    assert.match(part(html, prop, 'div'), / disabled/, prop);
  }
  assert.equal(count(html, 'placeholder="Add the field separately"'), 1); // on the first criteria row alone
});

test('an expression column has no table, and an empty column can choose one', () => {
  const q = query(ORDERS);
  design.addTypedColumn(q, 'total * 2');
  assert.match(view.gridHtml(q, null).html, /<select data-prop="table" aria-label="Table of total \* 2" disabled><option value="" selected><\/option><option value="Orders" >Orders<\/option><\/select>/);
  design.insertColumn(q, null);
  assert.match(view.gridHtml(q, null).html, /<select data-prop="table" aria-label="Table of " ><option value="" selected><\/option><option value="Orders" >Orders<\/option><\/select>/);
});

// ---- Results

test('results have a row number, the columns by name, numbers right-aligned and NULL in grey', () => {
  const html = view.resultsHtml({columns: [{name: 'name', type: 'VARCHAR'}, {name: 'total', type: 'DECIMAL'}], rows: [['A <b>', 10], [null, null]]});
  assert.match(html, /<th class="row-index" scope="col">#<\/th><th class="" scope="col" data-name="name" title="">name<span class="col-resize"/);
  assert.match(html, /<th class="num" scope="col" data-name="total" title="">/);
  assert.match(html, /<td class="row-index">1<\/td><td class="">A &lt;b&gt;<\/td><td class="num">10<\/td>/);
  assert.equal(count(html, '<span class="null-value">NULL</span>'), 2);
});

test('a column\'s Caption heads it, its Description is shown on pointing, and its Format and Decimal Places show its values', () => {
  const result = {columns: [{name: 'status', type: 'VARCHAR'}, {name: 'total', type: 'DECIMAL'}], rows: [['Completed', 248.5], ['Shipped', null]]};
  const html = view.resultsHtml(result, [{}, {caption: 'Amount', description: 'What they paid', format: 'Standard', decimals: 0}], 'en-US');
  assert.match(html, /<th class="num" scope="col" data-name="total" title="What they paid">Amount<span class="col-resize"/);
  assert.match(html, /<th class="" scope="col" data-name="status" title="">status<span class="col-resize"/);
  assert.match(html, /<td class="num">249<\/td>/);
  assert.match(html, /<span class="null-value">NULL<\/span>/);
});

test('results with no rows say so', () => {
  assert.match(view.resultsHtml({columns: [{name: 'x', type: 'INTEGER'}], rows: []}), /No matching rows/);
});

// ---- The Add Tables pane

test('the Add Tables list shows tables, saved queries (not the open one) or both, as its tab says', () => {
  const tables = [{name: 'Orders', qualifiedName: ['Orders'], type: 'TABLE'}];
  const saved = [{id: 'a', name: 'Order totals'}, {id: 'open', name: 'This one'}];
  const kinds = tab => [...view.picksHtml(tables, saved, 'open', tab, '').matchAll(/data-(pick|pick-query)="([^"]+)"/g)].map(m => m[2]);
  assert.deepEqual(kinds('tables'), ['Orders']);
  assert.deepEqual(kinds('queries'), ['a']);
  assert.deepEqual(kinds('all'), ['Orders', 'a']);
  assert.deepEqual([...view.picksHtml(tables, saved, 'open', 'all', 'total').matchAll(/data-pick-query="([^"]+)"/g)].map(m => m[1]), ['a']);
  assert.match(view.picksHtml(tables, saved, 'open', 'queries', 'zzz'), /Nothing to add here/);
});
