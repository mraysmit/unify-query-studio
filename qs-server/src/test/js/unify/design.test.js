// Unit tests for the query model: every edit the designer makes to a query, without the page or the server.
import {test} from 'node:test';
import assert from 'node:assert/strict';
import * as design from '../../../main/resources/META-INF/resources/unify/js/design.js';

const CUSTOMERS = {alias: 'Customers', table: ['Customers'], pk: ['customer_id'],
  fields: [{name: 'customer_id', type: 'INTEGER'}, {name: 'name', type: 'VARCHAR'}, {name: 'city', type: 'VARCHAR'}]};
const ORDERS = {alias: 'Orders', table: ['Orders'], pk: ['order_id'],
  fields: [{name: 'order_id', type: 'INTEGER'}, {name: 'customer_id', type: 'INTEGER'}, {name: 'total', type: 'DECIMAL'}]};

/** A blank query with copies of the given sources. */
function query(...sources) {
  const q = design.blank();
  q.sources = sources.map(s => structuredClone(s));
  return q;
}
const fields = q => q.columns.map(design.fieldText);

// ---- A new query

test('a blank query has no sources, columns or joins, two empty criteria rows and no options set', () => {
  const q = design.blank();
  assert.deepEqual([q.sources, q.joins, q.columns, q.criteria], [[], [], [], [{}, {}]]);
  assert.equal(q.name, 'Untitled query');
  assert.deepEqual([q.totals, q.uniqueValues, q.topValues, q.outputAllFields, q.sqlOnly], [false, false, null, false, null]);
});

test('each blank query is a new object', () => {
  assert.notEqual(design.blank().criteria, design.blank().criteria);
});

// ---- Columns

test('addColumns adds a shown, unsorted Group By column for each field, each with its own id', () => {
  const q = query(CUSTOMERS);
  const added = design.addColumns(q, 'Customers', ['name', 'city']);
  assert.deepEqual(fields(q), ['name', 'city']);
  assert.equal(added.length, 2);
  assert.notEqual(added[0].id, added[1].id);
  assert.deepEqual({...added[0], id: null}, {id: null, table: 'Customers', field: 'name', expression: null, alias: '', total: 'GROUP_BY', sort: '', show: true,
    crosstab: ''});
});

test('fieldText shows a field by name, all fields as Table.*, and an expression as typed', () => {
  assert.equal(design.fieldText({table: 'Orders', field: 'total', expression: null}), 'total');
  assert.equal(design.fieldText({table: 'Orders', field: '*', expression: null}), 'Orders.*');
  assert.equal(design.fieldText({table: null, field: null, expression: 'a + b'}), 'a + b');
});

test('removeColumn removes the column and nothing else', () => {
  const q = query(CUSTOMERS);
  const [name] = design.addColumns(q, 'Customers', ['name', 'city']);
  design.removeColumn(q, name.id);
  assert.deepEqual(fields(q), ['city']);
});

test('moveColumnBy swaps a column with its neighbour, and does nothing at either end', () => {
  const q = query(CUSTOMERS);
  const [a, , c] = design.addColumns(q, 'Customers', ['customer_id', 'name', 'city']);
  design.moveColumnBy(q, c.id, -1);
  assert.deepEqual(fields(q), ['customer_id', 'city', 'name']);
  assert.equal(design.moveColumnBy(q, a.id, -1), false);
  assert.deepEqual(fields(q), ['customer_id', 'city', 'name']);
});

test('moveColumn puts a column in the place of the one it is dropped on, either way', () => {
  const q = query(CUSTOMERS);
  const [a, b, c] = design.addColumns(q, 'Customers', ['customer_id', 'name', 'city']);
  assert.equal(design.moveColumn(q, a.id, c.id), true);
  assert.deepEqual(fields(q), ['name', 'city', 'customer_id']);
  design.moveColumn(q, a.id, b.id);
  assert.deepEqual(fields(q), ['customer_id', 'name', 'city']);
});

test('moveColumn sends a column dropped on no column to the end, and reports when nothing moves', () => {
  const q = query(CUSTOMERS);
  const [a, , c] = design.addColumns(q, 'Customers', ['customer_id', 'name', 'city']);
  design.moveColumn(q, a.id, null);
  assert.deepEqual(fields(q), ['name', 'city', 'customer_id']);
  assert.equal(design.moveColumn(q, c.id, c.id), false);
  assert.equal(design.moveColumn(q, 'unknown', c.id), false);
});

test('fieldType is the type of a field column, and nothing for an expression', () => {
  const q = query(ORDERS);
  const [total] = design.addColumns(q, 'Orders', ['total']);
  assert.equal(design.fieldType(q, total), 'DECIMAL');
  assert.equal(design.fieldType(q, {table: null, field: null, expression: '1'}), undefined);
});

// ---- Reading what is typed into a Field cell, as Access reads it

test('readField reads a field name that one source has as that source\'s field', () => {
  assert.deepEqual(design.readField(query(CUSTOMERS, ORDERS), 'city'), {alias: null, table: 'Customers', field: 'city', expression: null});
});

test('readField reads Name: before the field as its alias', () => {
  assert.deepEqual(design.readField(query(ORDERS), 'Amount: total'), {alias: 'Amount', table: 'Orders', field: 'total', expression: null});
});

test('readField reads Table.* and Table.field, quoted or not', () => {
  const q = query(CUSTOMERS, ORDERS);
  assert.deepEqual(design.readField(q, 'Orders.*'), {alias: null, table: 'Orders', field: '*', expression: null});
  assert.deepEqual(design.readField(q, 'Orders.customer_id'), {alias: null, table: 'Orders', field: 'customer_id', expression: null});
  assert.deepEqual(design.readField(q, '"Customers"."customer_id"'), {alias: null, table: 'Customers', field: 'customer_id', expression: null});
});

test('readField reads a name two sources share as an expression, unless the column already belongs to one of them', () => {
  const q = query(CUSTOMERS, ORDERS);
  assert.deepEqual(design.readField(q, 'customer_id'), {alias: null, table: null, field: null, expression: 'customer_id'});
  assert.deepEqual(design.readField(q, 'customer_id', {table: 'Orders'}),
    {alias: null, table: 'Orders', field: 'customer_id', expression: null});
});

test('readField reads anything else as an expression, and a :: cast is not an alias', () => {
  const q = query(ORDERS);
  assert.deepEqual(design.readField(q, 'Doubled: total * 2'), {alias: 'Doubled', table: null, field: null, expression: 'total * 2'});
  assert.deepEqual(design.readField(q, 'total::INTEGER'), {alias: null, table: null, field: null, expression: 'total::INTEGER'});
  assert.deepEqual(design.readField(q, 'Nowhere.*'), {alias: null, table: null, field: null, expression: 'Nowhere.*'});
});

test('setField changes a column to what its Field cell now says, its output name included, as the cell holds it', () => {
  const q = query(CUSTOMERS, ORDERS);
  const [c] = design.addColumns(q, 'Customers', ['name']);
  design.setField(q, c, 'Twice: total * 2');
  assert.deepEqual([c.table, c.field, c.expression, c.alias], [null, null, 'total * 2', 'Twice']);
  assert.equal(design.cellText(c), 'Twice: total * 2');
  design.setField(q, c, 'total'); // the name taken out of the cell goes
  assert.deepEqual([c.table, c.field, c.expression, c.alias], ['Orders', 'total', null, '']);
  assert.equal(design.cellText(c), 'total');
});

test('setField leaves the column alone when the cell is emptied', () => {
  const q = query(CUSTOMERS);
  const [c] = design.addColumns(q, 'Customers', ['name']);
  design.setField(q, c, '   ');
  assert.equal(design.fieldText(c), 'name');
});

test('addTypedColumn adds what is typed into the empty column, and nothing for blank text', () => {
  const q = query(ORDERS);
  const c = design.addTypedColumn(q, 'Doubled: total * 2');
  assert.deepEqual([c.expression, c.alias, c.show, c.total], ['total * 2', 'Doubled', true, 'GROUP_BY']);
  assert.equal(design.addTypedColumn(q, '  '), null);
  assert.equal(q.columns.length, 1);
});

// ---- Totals and Show

test('totalsFor offers Sum, Avg, StDev and Var only for numbers and expressions', () => {
  const q = query(ORDERS, CUSTOMERS);
  const [total] = design.addColumns(q, 'Orders', ['total']);
  const [name] = design.addColumns(q, 'Customers', ['name']);
  const values = c => design.totalsFor(q, c).map(([v]) => v);
  assert.deepEqual(values(total), ['GROUP_BY', 'SUM', 'AVG', 'MIN', 'MAX', 'COUNT', 'STDEV', 'VAR', 'EXPRESSION', 'WHERE']);
  assert.deepEqual(values(name), ['GROUP_BY', 'MIN', 'MAX', 'COUNT', 'EXPRESSION', 'WHERE']);
  assert.ok(values({table: null, field: null, expression: 'x'}).includes('SUM'));
});

test('toggleTotals turns totals on with every column at Group By, and off again', () => {
  const q = query(ORDERS);
  const [c] = design.addColumns(q, 'Orders', ['total']);
  c.total = 'SUM';
  design.toggleTotals(q);
  assert.deepEqual([q.totals, c.total], [true, 'GROUP_BY']);
  design.toggleTotals(q);
  assert.equal(q.totals, false);
});

test('setTotal to Where clears Show, and a Where column cannot be shown while totals are on', () => {
  const q = query(ORDERS);
  const [c] = design.addColumns(q, 'Orders', ['total']);
  design.toggleTotals(q);
  design.setTotal(c, 'WHERE');
  assert.equal(c.show, false);
  assert.equal(design.canShow(q, c), false);
  assert.match(design.WHERE_SHOWN, /can't display the field for which you entered Where/);
  design.toggleTotals(q);
  assert.equal(design.canShow(q, c), true);
});

test('rowLabels lists the grid rows, with Total only when totals are on and one or row per extra criteria row', () => {
  const q = query(ORDERS);
  assert.deepEqual(design.rowLabels(q), ['', 'Field', 'Table', 'Sort', 'Show', 'Criteria', 'or', '', '', '', '', '', '', '']);
  design.toggleTotals(q);
  q.criteria.push({});
  assert.deepEqual(design.rowLabels(q), ['', 'Field', 'Table', 'Total', 'Sort', 'Show', 'Criteria', 'or', '', '', '', '', '', '', '']);
  assert.deepEqual(design.rowLabels(q, false), ['', 'Field', 'Total', 'Sort', 'Show', 'Criteria', 'or', '', '', '', '', '', '', '']);
});

// ---- Criteria

test('setCriteria keeps a cell\'s text by column, and an emptied cell is removed', () => {
  const q = query(ORDERS);
  const [c] = design.addColumns(q, 'Orders', ['total']);
  design.setCriteria(q, 1, c.id, '>= 100');
  assert.deepEqual(q.criteria, [{}, {[c.id]: '>= 100'}]);
  design.setCriteria(q, 1, c.id, '');
  assert.deepEqual(q.criteria, [{}, {}]);
});

test('insertCriteriaRow adds an empty row above the given one', () => {
  const q = query();
  q.criteria = [{a: '1'}, {a: '2'}];
  design.insertCriteriaRow(q, 1);
  assert.deepEqual(q.criteria, [{a: '1'}, {}, {a: '2'}]);
});

test('deleteCriteriaRow removes a row but always keeps two, and says which row is selected next', () => {
  const q = query();
  q.criteria = [{a: '1'}, {a: '2'}, {a: '3'}];
  assert.equal(design.deleteCriteriaRow(q, 2), 1);
  assert.deepEqual(q.criteria, [{a: '1'}, {a: '2'}]);
  assert.equal(design.deleteCriteriaRow(q, 0), 0);
  assert.deepEqual(q.criteria, [{}, {a: '2'}]);
});

// ---- Sources and joins

test('sourceOf places a new card in rows of three unless dropped somewhere, and knows views and saved queries', () => {
  const fieldsIn = [{name: 'id', type: 'INTEGER', key: true, nullable: false}, {name: 'x', type: 'VARCHAR', key: false, nullable: true, references: {table: ['U'], column: 'id'}}];
  const s = design.sourceOf({alias: 'T', table: ['T']}, fieldsIn, 4, null, 'TABLE');
  assert.deepEqual([s.x, s.y, s.kind, s.pk], [340, 280, 'table', ['id']]);
  assert.deepEqual(s.fields, [{name: 'id', type: 'INTEGER', nullable: false, references: null}, {name: 'x', type: 'VARCHAR', nullable: true, references: {table: ['U'], column: 'id'}}]);
  assert.deepEqual(design.sourceOf({alias: 'V', table: ['V']}, [], 0, {x: 10.4, y: 20.6}, 'VIEW'), {alias: 'V', table: ['V'], x: 10, y: 21, kind: 'view', pk: [], fields: []});
  assert.equal(design.sourceOf({alias: 'Q', table: ['queries', 'abc']}, [], 0, null, null).kind, 'query');
});

test('addSource adds the card and the joins the server found', () => {
  const q = query(CUSTOMERS);
  const join = {type: 'INNER', left: {source: 'Customers', column: 'customer_id'}, right: {source: 'Orders', column: 'customer_id'}};
  design.addSource(q, {alias: 'Orders', table: ['Orders']}, [{name: 'order_id', type: 'INTEGER', key: true}], [join], null, 'TABLE');
  assert.deepEqual(q.sources.map(s => s.alias), ['Customers', 'Orders']);
  assert.deepEqual(q.joins, [join]);
  assert.deepEqual([q.sources[1].x, q.sources[1].y], [340, 30]);
});

test('removeSource removes the card with its grid columns and joins, and keeps the criteria of the rest', () => {
  const q = query(CUSTOMERS, ORDERS);
  design.addColumns(q, 'Customers', ['name']);
  const [total] = design.addColumns(q, 'Orders', ['total']);
  design.addJoin(q, {source: 'Customers', column: 'customer_id'}, {source: 'Orders', column: 'customer_id'});
  design.removeSource(q, 'Customers');
  assert.deepEqual(q.sources.map(s => s.alias), ['Orders']);
  assert.deepEqual(q.columns.map(c => c.id), [total.id]);
  assert.deepEqual(q.joins, []);
});

test('addJoin adds an inner join, and refuses to join a source to itself', () => {
  const q = query(CUSTOMERS, ORDERS);
  assert.equal(design.addJoin(q, {source: 'Customers', column: 'customer_id'}, {source: 'Orders', column: 'customer_id'}), null);
  assert.equal(q.joins[0].type, 'INNER');
  assert.match(design.addJoin(q, {source: 'Orders', column: 'order_id'}, {source: 'Orders', column: 'customer_id'}), /Join two different sources/);
  assert.equal(q.joins.length, 1);
});

test('addJoin takes the join type when one is given, and removeJoin removes by position', () => {
  const q = query(CUSTOMERS, ORDERS);
  design.addJoin(q, {source: 'Customers', column: 'customer_id'}, {source: 'Orders', column: 'customer_id'}, 'LEFT');
  assert.equal(q.joins[0].type, 'LEFT');
  design.removeJoin(q, 0);
  assert.deepEqual(q.joins, []);
});

test('arrange lays the cards out in rows of three', () => {
  const q = query(CUSTOMERS, ORDERS, {...ORDERS, alias: 'Orders_1'}, {...ORDERS, alias: 'Orders_2'});
  design.arrange(q);
  assert.deepEqual(q.sources.map(s => [s.x, s.y]), [[40, 30], [340, 30], [640, 30], [40, 280]]);
});

test('layout keeps each card\'s place by alias, and placeCards puts them back', () => {
  const q = query(CUSTOMERS, ORDERS);
  q.sources[0].x = 5; q.sources[0].y = 6; q.sources[1].x = 7; q.sources[1].y = 8;
  const saved = design.layout(q);
  assert.deepEqual(saved, {sources: {Customers: {x: 5, y: 6}, Orders: {x: 7, y: 8}}});
  design.arrange(q);
  design.placeCards(q, saved);
  assert.deepEqual(q.sources.map(s => [s.x, s.y]), [[5, 6], [7, 8]]);
  design.placeCards(q, undefined);
});

test('a resized card keeps its size in the layout, and placeCards puts it back', () => {
  const q = query(CUSTOMERS, ORDERS);
  design.arrange(q);
  design.resizeCard(q, 'Customers', 300, 200);
  assert.deepEqual(design.layout(q).sources.Customers, {x: 40, y: 30, w: 300, h: 200});
  assert.deepEqual(design.layout(q).sources.Orders, {x: 340, y: 30});
  const saved = design.layout(q);
  const other = query(CUSTOMERS, ORDERS);
  design.placeCards(other, saved);
  assert.deepEqual([other.sources[0].w, other.sources[0].h, other.sources[1].w], [300, 200, undefined]);
});

test('placeCards takes only numbers from a saved layout: a place, size or width that is anything else is left out', () => {
  const q = query(CUSTOMERS, ORDERS);
  design.arrange(q);
  const fields = q.sources[0].fields;
  q.columns.push({id: 'c1', table: 'Customers', field: 'name'});
  design.placeCards(q, {
    sources: {
      Customers: {x: '0"><img src=x onerror=alert(1)>', y: 12, w: 'wide', h: 200, alias: 'Hacked', fields: []},
      Orders: {x: '15', y: Infinity}},
    columns: ['1px"><script>'], parameters: {}});
  assert.deepEqual([q.sources[0].alias, q.sources[0].fields, q.sources[0].x, q.sources[0].y, q.sources[0].w, q.sources[0].h], ['Customers', fields, 40, 12, undefined, undefined]);
  assert.deepEqual([q.sources[1].x, q.sources[1].y], [15, 30]);
  assert.equal(q.columns[0].width, undefined);
});

test('Size to Fit gives a resized card back the size that shows all its fields, as Access does', () => {
  const q = query(CUSTOMERS);
  design.arrange(q);
  design.resizeCard(q, 'Customers', 300, 90);
  design.sizeToFit(q, 'Customers');
  assert.deepEqual(design.layout(q).sources.Customers, {x: 40, y: 30});
  assert.deepEqual(['w' in q.sources[0], 'h' in q.sources[0]], [false, false]);
});

test('resizeCard keeps a card big enough to show its header and a field, and on the canvas', () => {
  const q = query(CUSTOMERS);
  design.resizeCard(q, 'Customers', 20, 10);
  assert.deepEqual([q.sources[0].w, q.sources[0].h], [160, 80]);
  design.resizeCard(q, 'Customers', 9000, 9000);
  assert.deepEqual([q.sources[0].w, q.sources[0].h], [2000, 2000]);
});

test('sameName compares qualified names part by part, and tableName builds one from a schema and a name', () => {
  assert.equal(design.sameName(['public', 'Orders'], ['public', 'Orders']), true);
  assert.equal(design.sameName(['public', 'Orders'], ['Orders']), false);
  assert.deepEqual(design.tableName('Orders', 'public'), ['public', 'Orders']);
  assert.deepEqual(design.tableName('Orders', undefined), ['Orders']);
});

// ---- Selecting fields on a card

test('selectAll selects every field of a source, without *', () => {
  assert.deepEqual(design.selectAll(query(CUSTOMERS), 'Customers'), {source: 'Customers', fields: ['customer_id', 'name', 'city']});
});

test('a field brings the whole selection to the grid if it is part of it, otherwise only itself', () => {
  const picked = {source: 'Customers', fields: ['name', 'city']};
  assert.equal(design.isPicked(picked, 'Customers', 'city'), true);
  assert.equal(design.isPicked(picked, 'Orders', 'city'), false);
  assert.equal(design.isPicked(null, 'Customers', 'city'), false);
  assert.deepEqual(design.pickedWith(picked, 'Customers', 'city'), ['name', 'city']);
  assert.deepEqual(design.pickedWith(picked, 'Customers', 'customer_id'), ['customer_id']);
  assert.deepEqual(design.pickedWith(null, 'Customers', 'name'), ['name']);
});

test('a click selects the field alone and makes it the anchor of a range', () => {
  const q = query(CUSTOMERS);
  assert.deepEqual(design.clickField(q, null, 'Customers', 'name'), {source: 'Customers', fields: ['name'], anchor: 'name'});
  const picked = {source: 'Customers', fields: ['customer_id', 'name'], anchor: 'customer_id'};
  assert.deepEqual(design.clickField(q, picked, 'Customers', 'city'), {source: 'Customers', fields: ['city'], anchor: 'city'});
});

test('Ctrl-click adds a field to the selection or takes it out, keeping card order, as in Access', () => {
  const q = query(CUSTOMERS), ctrl = {ctrl: true};
  let picked = design.clickField(q, null, 'Customers', 'city');
  picked = design.clickField(q, picked, 'Customers', 'customer_id', ctrl);
  assert.deepEqual(picked, {source: 'Customers', fields: ['customer_id', 'city'], anchor: 'customer_id'});
  picked = design.clickField(q, picked, 'Customers', 'city', ctrl);
  assert.deepEqual(picked, {source: 'Customers', fields: ['customer_id'], anchor: 'city'});
  assert.equal(design.clickField(q, picked, 'Customers', 'customer_id', ctrl), null);
  // A field of another source starts a new selection.
  assert.deepEqual(design.clickField(query(CUSTOMERS, ORDERS), picked, 'Orders', 'total', ctrl),
    {source: 'Orders', fields: ['total'], anchor: 'total'});
});

test('Shift-click selects the range from the anchor, which stays, as in Access', () => {
  const q = query(CUSTOMERS), shift = {shift: true};
  let picked = design.clickField(q, null, 'Customers', 'name');
  picked = design.clickField(q, picked, 'Customers', 'city', shift);
  assert.deepEqual(picked, {source: 'Customers', fields: ['name', 'city'], anchor: 'name'});
  picked = design.clickField(q, picked, 'Customers', 'customer_id', shift);
  assert.deepEqual(picked, {source: 'Customers', fields: ['customer_id', 'name'], anchor: 'name'});
  // With no anchor on this source, Shift-click selects the field alone: so after double-clicking the header too.
  assert.deepEqual(design.clickField(q, null, 'Customers', 'city', shift), {source: 'Customers', fields: ['city'], anchor: 'city'});
  assert.deepEqual(design.clickField(q, design.selectAll(q, 'Customers'), 'Customers', 'city', shift),
    {source: 'Customers', fields: ['city'], anchor: 'city'});
  assert.deepEqual(design.clickField(query(CUSTOMERS, ORDERS), picked, 'Orders', 'total', shift),
    {source: 'Orders', fields: ['total'], anchor: 'total'});
});

test('declared parameter types go with the design and are saved in the layout', () => {
  const q = query(ORDERS);
  design.arrange(q);
  assert.deepEqual(q.parameterTypes, {});
  assert.equal(design.layout(q).parameters, undefined);
  design.declareParameter(q, 'MinTotal', 'DECIMAL');
  design.declareParameter(q, 'From', 'DATE');
  design.declareParameter(q, 'From', ''); // as used again
  assert.deepEqual(design.designJson(q).parameterTypes, {MinTotal: 'DECIMAL'});
  assert.deepEqual(design.layout(q).parameters, {MinTotal: 'DECIMAL'});
  const other = query(ORDERS);
  design.placeCards(other, design.layout(q));
  assert.deepEqual(other.parameterTypes, {MinTotal: 'DECIMAL'});
  design.placeCards(other, {sources: {}});
  assert.deepEqual(other.parameterTypes, {MinTotal: 'DECIMAL'}); // a layout without types changes nothing
});

// ---- Top Values (G11, G30)

test('Top Values reads a number of rows, a percentage, or a decimal between 0 and 1 as a percentage, as Access does', () => {
  assert.deepEqual(design.readTopValues('3'), {topValues: 3, topPercent: null});
  assert.deepEqual(design.readTopValues('25%'), {topValues: null, topPercent: 25});
  assert.deepEqual(design.readTopValues(' 12.5 % '), {topValues: null, topPercent: 12.5});
  assert.deepEqual(design.readTopValues('0.2'), {topValues: null, topPercent: 20});
  assert.deepEqual(design.readTopValues('.07'), {topValues: null, topPercent: 7});
  for (const all of ['', '0', 'All']) assert.deepEqual(design.readTopValues(all), {topValues: null, topPercent: null});
  for (const bad of ['lots', '-3', '150%', '0%', '1.5']) assert.equal(design.readTopValues(bad), null, bad);
});

test('Crosstab makes a totals query with the Crosstab row, and again a totals query without it; Totals off ends it', () => {
  const q = query(ORDERS);
  const [id, total] = design.addColumns(q, 'Orders', ['order_id', 'total']);
  design.toggleCrosstab(q);
  assert.deepEqual([q.crosstab, q.totals, id.total, id.crosstab], [true, true, 'GROUP_BY', '']);
  assert.deepEqual(design.rowLabels(q), ['', 'Field', 'Table', 'Total', 'Crosstab', 'Sort', 'Criteria', 'or', '', '', '', '', '', '', '']);
  total.total = 'SUM';
  design.toggleCrosstab(q);
  assert.deepEqual([q.crosstab, q.totals, total.total], [false, true, 'SUM']);
  assert.deepEqual(design.rowLabels(q), ['', 'Field', 'Table', 'Total', 'Sort', 'Show', 'Criteria', 'or', '', '', '', '', '', '', '']);
  design.toggleCrosstab(q);
  design.toggleTotals(q);
  assert.deepEqual([q.crosstab, q.totals], [false, false]);
});

test('Where takes a column out of a crosstab, as it clears Show', () => {
  const q = query(ORDERS);
  const [c] = design.addColumns(q, 'Orders', ['total']);
  design.toggleCrosstab(q);
  c.crosstab = 'ROW_HEADING';
  design.setTotal(c, 'WHERE');
  assert.deepEqual([c.show, c.crosstab], [false, '']);
});

test('Column Headings are read as literals separated by commas, and written back so', () => {
  assert.deepEqual(design.readColumnHeadings(" 'Completed', 'It''s, here',3 ,, DATE '2026-11-01' "),
    ["'Completed'", "'It''s, here'", '3', "DATE '2026-11-01'"]);
  assert.deepEqual(design.readColumnHeadings('  '), []);
  assert.deepEqual(design.readColumnHeadings(''), []);
  const q = query(ORDERS);
  q.columnHeadings = ["'A'", '3'];
  assert.equal(design.columnHeadingsText(q), "'A', 3");
});

test('a crosstab whose Column Headings are read from the data is saved so: opened again, its headings are read again', () => {
  const q = query(ORDERS);
  design.addColumns(q, 'Orders', ['status']);
  design.toggleCrosstab(q);
  assert.equal(design.layout(q).headingsFromData, true);
  // Its saved SQL names the headings read when it was saved; the parsed design has them, and the layout clears them.
  const opened = query(ORDERS);
  opened.crosstab = true; opened.columnHeadings = ["'Shipped'"];
  design.placeCards(opened, design.layout(q));
  assert.deepEqual(opened.columnHeadings, []);
  // Typed headings are kept, and so is a layout saved before this was recorded.
  q.columnHeadings = ["'Shipped'"];
  assert.equal(design.layout(q).headingsFromData, undefined);
  design.placeCards(opened, {sources: {}});
  opened.columnHeadings = ["'Shipped'"];
  design.placeCards(opened, {sources: {}});
  assert.deepEqual(opened.columnHeadings, ["'Shipped'"]);
  // Not a crosstab: nothing to record.
  assert.equal(design.layout(query(ORDERS)).headingsFromData, undefined);
});

test('a crosstab is sent with its Crosstab row and Column Headings, and read back', () => {
  const q = query(ORDERS);
  const [c] = design.addColumns(q, 'Orders', ['status']);
  c.crosstab = 'ROW_HEADING';
  assert.equal(design.designJson(q).columns[0].crosstab, null); // not a crosstab: no roles
  design.toggleCrosstab(q);
  q.columnHeadings = ["'A'"];
  const json = design.designJson(q);
  assert.deepEqual([json.crosstab, json.columnHeadings, json.columns[0].crosstab], [true, ["'A'"], 'ROW_HEADING']);
  design.applyDesign(q, {joins: [], columns: [{id: 'c1', table: 'Orders', field: 'status', crosstab: 'VALUE'}, {id: 'c2', table: 'Orders', field: 'total'}],
    totals: true, crosstab: true, columnHeadings: ['1']}, q.sources);
  assert.deepEqual([q.crosstab, q.columnHeadings, q.columns.map(x => x.crosstab)], [true, ['1'], ['VALUE', '']]);
  design.applyDesign(q, {joins: [], columns: []}, q.sources);
  assert.deepEqual([q.crosstab, q.columnHeadings], [false, []]);
});

test('Unique Values and Unique Records clear each other, as in Access; Unique Records is sent and read back', () => {
  const q = query(ORDERS);
  assert.equal(q.uniqueRecords, false);
  design.setUniqueValues(q, true);
  design.setUniqueRecords(q, true);
  assert.deepEqual([q.uniqueValues, q.uniqueRecords], [false, true]);
  assert.equal(design.designJson(q).uniqueRecords, true);
  design.setUniqueValues(q, false);
  assert.deepEqual([q.uniqueValues, q.uniqueRecords], [false, true]);
  design.setUniqueValues(q, true);
  assert.deepEqual([q.uniqueValues, q.uniqueRecords], [true, false]);
  design.setUniqueRecords(q, false);
  assert.deepEqual([q.uniqueValues, q.uniqueRecords], [true, false]);
  design.applyDesign(q, {joins: [], columns: [], uniqueRecords: true}, q.sources);
  assert.deepEqual([q.uniqueValues, q.uniqueRecords], [false, true]);
  design.applyDesign(q, {joins: [], columns: []}, q.sources);
  assert.equal(q.uniqueRecords, false);
});

test('Top Values is written back as it reads: rows, a percentage, or nothing for All', () => {
  const q = query(ORDERS);
  assert.equal(design.topValuesText(q), '');
  Object.assign(q, design.readTopValues('3'));
  assert.equal(design.topValuesText(q), '3');
  Object.assign(q, design.readTopValues('0.125'));
  assert.equal(design.topValuesText(q), '12.5%');
  assert.equal(design.designJson(q).topPercent, 12.5);
  design.applyDesign(q, {joins: [], columns: [], topPercent: 25}, q.sources);
  assert.deepEqual([q.topValues, q.topPercent], [null, 25]);
  design.applyDesign(q, {joins: [], columns: []}, q.sources);
  assert.deepEqual([q.topValues, q.topPercent], [null, null]);
});

// ---- A column's properties (G31)

test('a column\'s properties are set one at a time, an empty one removed, and saved in the layout by position', () => {
  const q = query(ORDERS);
  design.arrange(q);
  const [status, total] = design.addColumns(q, 'Orders', ['status', 'total']);
  assert.equal(design.layout(q).columnProps, undefined);
  design.setColumnProp(total, 'caption', 'Amount');
  design.setColumnProp(total, 'format', 'Currency');
  design.setColumnProp(total, 'decimals', 0);
  design.setColumnProp(total, 'format', '');
  assert.deepEqual(total.props, {caption: 'Amount', decimals: 0});
  design.insertColumn(q, status.id); // empty columns are not saved
  assert.deepEqual(design.layout(q).columnProps, [null, {caption: 'Amount', decimals: 0}]);
  const other = query(ORDERS);
  design.addColumns(other, 'Orders', ['status', 'total']);
  design.placeCards(other, design.layout(q));
  assert.deepEqual(other.columns.map(c => c.props), [undefined, {caption: 'Amount', decimals: 0}]);
});

test('the result\'s columns take the properties of the grid\'s shown columns, after Output All Fields\' own', () => {
  const q = query(ORDERS);
  const [status, hidden, total] = design.addColumns(q, 'Orders', ['status', 'order_id', 'total']);
  hidden.show = false;
  design.insertColumn(q, null);
  design.setColumnProp(total, 'caption', 'Amount');
  assert.deepEqual(design.resultProps(q, 2), [{}, {caption: 'Amount'}]);
  assert.deepEqual(design.resultProps(q, 4), [{}, {}, {}, {caption: 'Amount'}]); // two fields of Output All Fields first
  status.props = undefined;
});

// ---- Expression Builder

const FUNCTIONS = [{name: 'Text', functions: [{name: 'UPPER', template: 'UPPER(«text»)'}]},
  {name: 'Numbers', functions: [{name: 'ROUND', template: 'ROUND(«number», «places»)'}]}];

test('Expression Builder lists the sources, then Functions, Constants and Operators, as Access\'s Builder does', () => {
  const q = query(CUSTOMERS, ORDERS);
  assert.deepEqual(design.builderElements(q), ['Customers', 'Orders', 'Functions', 'Constants', 'Operators']);
  assert.deepEqual(design.builderCategories(q, FUNCTIONS, 'Orders'), ['order_id', 'customer_id', 'total']);
  assert.deepEqual(design.builderCategories(q, FUNCTIONS, 'Functions'), ['Text', 'Numbers']);
  assert.deepEqual(design.builderCategories(q, FUNCTIONS, 'Constants'), ['Constants']);
  assert.deepEqual(design.builderCategories(q, FUNCTIONS, 'Operators'), ['Arithmetic', 'Comparison', 'Logical', 'String']);
  assert.deepEqual(design.builderValues(FUNCTIONS, 'Functions', 'Numbers'), ['ROUND']);
  assert.deepEqual(design.builderValues(FUNCTIONS, 'Constants', 'Constants'), ['TRUE', 'FALSE', 'NULL']);
  assert.deepEqual(design.builderValues(FUNCTIONS, 'Operators', 'Comparison'), ['=', '<>', '<', '>', '<=', '>=']);
  assert.deepEqual(design.builderValues(FUNCTIONS, 'Orders', 'total'), []);
});

test('what Expression Builder inserts: a field named with its source, a function\'s template, an operator or a constant', () => {
  assert.equal(design.builderInsert(FUNCTIONS, 'Orders', 'total'), '"Orders"."total"');
  assert.equal(design.builderInsert(FUNCTIONS, 'Functions', 'Numbers', 'ROUND'), 'ROUND(«number», «places»)');
  assert.equal(design.builderInsert(FUNCTIONS, 'Operators', 'Logical', 'AND'), ' AND ');
  assert.equal(design.builderInsert(FUNCTIONS, 'Constants', 'Constants', 'NULL'), 'NULL');
});

test('placeholderAt finds the «placeholder» a position is in, for the Builder to select it', () => {
  assert.deepEqual(design.placeholderAt('ROUND(«number», «places»)', 9), [6, 14]);
  assert.deepEqual(design.placeholderAt('ROUND(«number», «places»)', 20), [16, 24]);
  assert.equal(design.placeholderAt('ROUND(«number», «places»)', 2), null);
  assert.equal(design.placeholderAt('ROUND(«number», «places»)', 15), null); // after one, before the next
  assert.equal(design.placeholderAt('ROUND(1, 2)', 7), null);
});

// ---- Renaming a source

test('renameSource applies the server\'s renamed design, keeping the columns, their ids and the card', () => {
  const q = query(CUSTOMERS, ORDERS);
  design.arrange(q);
  q.joins.push({type: 'INNER', left: {source: 'Customers', column: 'customer_id'}, right: {source: 'Orders', column: 'customer_id'}});
  const [name] = design.addColumns(q, 'Customers', ['name']);
  const expr = design.addTypedColumn(q, 'UPPER("Customers"."city")');
  const [total] = design.addColumns(q, 'Orders', ['total']);
  const empty = design.insertColumn(q, null);
  design.setTable(q, empty, 'Customers');
  design.setCriteria(q, 0, name.id, '<> "Customers"."city"');
  design.setCriteria(q, 1, total.id, '> 1');
  const view = {columns: [{table: 'Buyers'}, {table: null, expression: 'UPPER("Buyers"."city")'}, {table: 'Orders'}],
    criteria: [{c1: '<> "Buyers"."city"'}]};
  design.renameSource(q, 'Customers', 'Buyers', view);
  assert.deepEqual(q.sources.map(s => [s.alias, s.x]), [['Buyers', 40], ['Orders', 340]]);
  assert.deepEqual(q.joins[0].left, {source: 'Buyers', column: 'customer_id'});
  assert.deepEqual(q.columns.map(c => c.id), [name.id, expr.id, total.id, empty.id]);
  assert.deepEqual(q.columns.map(c => c.table), ['Buyers', null, 'Orders', 'Buyers']);
  assert.equal(expr.expression, 'UPPER("Buyers"."city")');
  assert.deepEqual(q.criteria, [{[name.id]: '<> "Buyers"."city"'}, {[total.id]: '> 1'}]);
});

// ---- The Field and Table drop-downs

test('the Field list is Table.* and the fields of the column\'s source, or of every source, each named with it', () => {
  const q = query(CUSTOMERS, ORDERS);
  const [name] = design.addColumns(q, 'Customers', ['name']);
  assert.deepEqual(design.fieldChoices(q, name), ['Customers.*', 'customer_id', 'name', 'city']);
  assert.deepEqual(design.fieldChoices(q, null), ['Customers.*', 'Customers.customer_id', 'Customers.name', 'Customers.city',
    'Orders.*', 'Orders.order_id', 'Orders.customer_id', 'Orders.total']);
  assert.deepEqual(design.fieldChoices(q, design.addTypedColumn(q, 'total * 2')), design.fieldChoices(q, null));
});

test('the Table row changes a column\'s source, keeping its field if the source has it, as in Access', () => {
  const q = query(CUSTOMERS, ORDERS, {...ORDERS, alias: 'Orders_1'});
  const [id, total, all] = [...design.addColumns(q, 'Customers', ['customer_id']), ...design.addColumns(q, 'Orders', ['total', '*'])];
  design.setTable(q, id, 'Orders');
  assert.deepEqual([id.table, id.field], ['Orders', 'customer_id']);
  design.setTable(q, total, 'Customers');
  assert.deepEqual([total.table, total.field, design.isEmpty(total)], ['Customers', null, true]);
  assert.deepEqual(design.fieldChoices(q, total)[0], 'Customers.*');
  design.setTable(q, all, 'Orders_1');
  assert.deepEqual([all.table, all.field], ['Orders_1', '*']);
});

// ---- Moving between grid cells

// Three columns of four rows; the middle column has no cell in row 1, and the last has only row 0 (the empty column).
const CELLS = [[true, true, true, true], [true, false, true, true], [true, false, false, false]];

test('the arrow keys move to the next cell that way, skipping rows and columns without one', () => {
  assert.deepEqual(design.moveInGrid(CELLS, {col: 0, row: 0}, 'ArrowRight'), {col: 1, row: 0});
  assert.deepEqual(design.moveInGrid(CELLS, {col: 0, row: 1}, 'ArrowRight'), null);
  assert.deepEqual(design.moveInGrid(CELLS, {col: 0, row: 2}, 'ArrowRight'), {col: 1, row: 2});
  assert.deepEqual(design.moveInGrid(CELLS, {col: 1, row: 2}, 'ArrowLeft'), {col: 0, row: 2});
  assert.deepEqual(design.moveInGrid(CELLS, {col: 0, row: 2}, 'ArrowLeft'), null);
  assert.deepEqual(design.moveInGrid(CELLS, {col: 1, row: 0}, 'ArrowDown'), {col: 1, row: 2});
  assert.deepEqual(design.moveInGrid(CELLS, {col: 1, row: 2}, 'ArrowUp'), {col: 1, row: 0});
  assert.deepEqual(design.moveInGrid(CELLS, {col: 1, row: 0}, 'ArrowUp'), null);
  assert.deepEqual(design.moveInGrid(CELLS, {col: 2, row: 0}, 'ArrowDown'), null);
  assert.deepEqual(design.moveInGrid(CELLS, {col: 0, row: 0}, 'Enter'), null);
});

test('Ctrl+Up and Ctrl+Down go to the first and the last row of the column that has a cell, as in Access', () => {
  assert.deepEqual(design.moveInGrid(CELLS, {col: 0, row: 2}, 'Ctrl+ArrowUp'), {col: 0, row: 0});
  assert.deepEqual(design.moveInGrid(CELLS, {col: 0, row: 1}, 'Ctrl+ArrowDown'), {col: 0, row: 3});
  assert.deepEqual(design.moveInGrid(CELLS, {col: 1, row: 3}, 'Ctrl+ArrowUp'), {col: 1, row: 0});
  assert.deepEqual(design.moveInGrid(CELLS, {col: 1, row: 0}, 'Ctrl+ArrowDown'), {col: 1, row: 3});
  assert.deepEqual(design.moveInGrid(CELLS, {col: 0, row: 0}, 'Ctrl+ArrowUp'), null);
  assert.deepEqual(design.moveInGrid(CELLS, {col: 2, row: 0}, 'Ctrl+ArrowDown'), null);
});

test('a letter in a grid list chooses the next item that starts with it, round from the last, as a Windows list does', () => {
  const sorts = ['Not sorted', 'Ascending', 'Descending'];
  assert.equal(design.itemByLetter(sorts, 0, 'd'), 2);
  assert.equal(design.itemByLetter(sorts, 2, 'a'), 1);
  assert.equal(design.itemByLetter(sorts, 1, 'A'), 1);
  const totals = ['Group By', 'Sum', 'Avg', 'Min', 'Max', 'Count', 'StDev', 'Var', 'Expression', 'Where'];
  assert.equal(design.itemByLetter(totals, 0, 's'), 1);
  assert.equal(design.itemByLetter(totals, 1, 's'), 6);
  assert.equal(design.itemByLetter(totals, 6, 's'), 1);
  assert.equal(design.itemByLetter(totals, 0, 'q'), -1);
});

test('Tab moves along a row and on to the next row, Shift+Tab back, as in Access', () => {
  assert.deepEqual(design.moveInGrid(CELLS, {col: 0, row: 0}, 'Tab'), {col: 1, row: 0});
  assert.deepEqual(design.moveInGrid(CELLS, {col: 2, row: 0}, 'Tab'), {col: 0, row: 1});
  assert.deepEqual(design.moveInGrid(CELLS, {col: 0, row: 1}, 'Tab'), {col: 0, row: 2});
  assert.deepEqual(design.moveInGrid(CELLS, {col: 1, row: 3}, 'Tab'), null);
  assert.deepEqual(design.moveInGrid(CELLS, {col: 0, row: 2}, 'Shift+Tab'), {col: 0, row: 1});
  assert.deepEqual(design.moveInGrid(CELLS, {col: 0, row: 1}, 'Shift+Tab'), {col: 2, row: 0});
  assert.deepEqual(design.moveInGrid(CELLS, {col: 0, row: 0}, 'Shift+Tab'), null);
});

// ---- To and from the server

test('addColumns puts new columns before a column, or at the end', () => {
  const q = query(CUSTOMERS);
  const [name] = design.addColumns(q, 'Customers', ['name']);
  design.addColumns(q, 'Customers', ['customer_id', 'city'], name.id);
  assert.deepEqual(q.columns.map(c => c.field), ['customer_id', 'city', 'name']);
  design.addColumns(q, 'Customers', ['name'], 'no-such-column');
  assert.deepEqual(q.columns.map(c => c.field), ['customer_id', 'city', 'name', 'name']);
});

test('insertColumn adds an empty column before a column, or at the end, as Access\'s Insert Columns does', () => {
  const q = query(CUSTOMERS);
  const [name] = design.addColumns(q, 'Customers', ['name']);
  const before = design.insertColumn(q, name.id), last = design.insertColumn(q, null);
  assert.deepEqual(q.columns.map(c => c.id), [before.id, name.id, last.id]);
  assert.equal(design.isEmpty(before), true);
  assert.equal(design.isEmpty(name), false);
  assert.equal(design.fieldText(before), '');
  assert.equal(design.hasFields(q), true);
  assert.equal(design.hasFields({columns: [before]}), false);
  design.setField(q, before, 'city');
  assert.deepEqual([before.table, before.field], ['Customers', 'city']);
});

test('designJson leaves empty columns and their criteria out, as Access leaves them out of the SQL', () => {
  const q = query(CUSTOMERS);
  const [name] = design.addColumns(q, 'Customers', ['name']);
  const empty = design.insertColumn(q, null);
  design.setCriteria(q, 0, empty.id, "'x'");
  design.setCriteria(q, 0, name.id, "'y'");
  const gone = design.addColumns(q, 'Customers', ['city'])[0];
  design.setCriteria(q, 1, gone.id, "'z'");
  design.removeColumn(q, gone.id); // a removed column's criteria stay behind in the rows
  const json = design.designJson(q);
  assert.deepEqual(json.columns.map(c => c.id), [name.id]);
  assert.deepEqual(json.criteria, [{[name.id]: "'y'"}, {}]);
});

test('setColumnWidth keeps a grid column between 60 and 1000 px, and the layout keeps the widths by position', () => {
  const q = query(CUSTOMERS);
  design.arrange(q);
  const [name, city] = design.addColumns(q, 'Customers', ['name', 'city']);
  assert.equal(design.layout(q).columns, undefined);
  design.setColumnWidth(name, 20.4);
  design.setColumnWidth(city, 5000);
  assert.deepEqual([name.width, city.width], [60, 1000]);
  design.insertColumn(q, city.id); // empty columns are not saved, so they take no place
  assert.deepEqual(design.layout(q).columns, [60, 1000]);
  const other = query(CUSTOMERS);
  design.addColumns(other, 'Customers', ['name', 'city', 'name']);
  design.placeCards(other, design.layout(q));
  assert.deepEqual(other.columns.map(c => c.width), [60, 1000, undefined]);
  name.width = undefined;
  assert.deepEqual(design.layout(q).columns, [null, 1000]);
});

test('designJson sends the design without card positions, with Total only in a totals query and empty aliases as null', () => {
  const q = query(ORDERS);
  const [c] = design.addColumns(q, 'Orders', ['total']);
  design.setCriteria(q, 0, c.id, '>= 100');
  assert.deepEqual(design.designJson(q), {
    sources: [{alias: 'Orders', table: ['Orders']}], joins: [],
    columns: [{id: c.id, table: 'Orders', field: 'total', expression: null, alias: null, total: null, sort: null, show: true, crosstab: null}],
    criteria: [{[c.id]: '>= 100'}, {}], totals: false, uniqueValues: false, uniqueRecords: false, topValues: null, topPercent: null,
    outputAllFields: false, parameterTypes: {}, crosstab: false, columnHeadings: []});
  design.toggleTotals(q);
  c.total = 'SUM';
  assert.equal(design.designJson(q).columns[0].total, 'SUM');
});

test('applyDesign takes a design from the server, with new column ids and the criteria moved to them', () => {
  const q = query(CUSTOMERS);
  q.sqlOnly = {sql: 'x', reason: 'y'};
  design.applyDesign(q, {
    joins: [{type: 'LEFT', left: {source: 'Orders', column: 'order_id'}, right: {source: 'Orders', column: 'order_id'}, extra: 1}],
    columns: [{id: 'c1', table: 'Orders', field: 'total', expression: null, alias: null, total: null, sort: 'DESC', show: false}],
    criteria: [{c1: '>= 100'}], totals: true, uniqueValues: true, topValues: 5, outputAllFields: false}, [ORDERS]);
  assert.deepEqual(q.sources, [ORDERS]);
  assert.deepEqual(q.joins, [{type: 'LEFT', left: {source: 'Orders', column: 'order_id'}, right: {source: 'Orders', column: 'order_id'}}]);
  const [c] = q.columns;
  assert.notEqual(c.id, 'c1');
  assert.deepEqual({...c, id: null}, {id: null, table: 'Orders', field: 'total', expression: null, alias: '', total: 'GROUP_BY', sort: 'DESC', show: false,
    crosstab: ''});
  assert.deepEqual(q.criteria, [{[c.id]: '>= 100'}, {}]);
  assert.deepEqual([q.totals, q.uniqueValues, q.topValues, q.outputAllFields, q.sqlOnly], [true, true, 5, false, null]);
});

test('applyDesign shows a column unless the design says it is hidden', () => {
  const q = query(ORDERS);
  design.applyDesign(q, {joins: [], columns: [{id: 'c1', table: 'Orders', field: 'total'}]}, [ORDERS]);
  assert.equal(q.columns[0].show, true);
  assert.deepEqual(q.criteria, [{}, {}]);
});

test('oneEnd finds the end of a join a foreign key makes the one end, as Access marks it 1, and none for a join no key backs', () => {
  const customers = {alias: 'Customers', table: ['Customers'], kind: 'table', pk: ['customer_id'], fields: [{name: 'customer_id', references: null}, {name: 'city', references: null}]};
  const orders = {alias: 'Orders', table: ['Orders'], kind: 'table', pk: ['order_id'],
    fields: [{name: 'order_id', references: null}, {name: 'customer_id', references: {table: ['Customers'], column: 'customer_id'}}, {name: 'status', references: null}]};
  const q = {sources: [customers, orders], joins: [], columns: []};
  const join = (l, lc, r, rc) => ({type: 'INNER', left: {source: l, column: lc}, right: {source: r, column: rc}});
  assert.equal(design.oneEnd(q, join('Customers', 'customer_id', 'Orders', 'customer_id')), 'left');
  assert.equal(design.oneEnd(q, join('Orders', 'customer_id', 'Customers', 'customer_id')), 'right');
  assert.equal(design.oneEnd(q, join('Customers', 'city', 'Orders', 'status')), null);
  assert.equal(design.oneEnd(q, join('Orders', 'customer_id', 'Customers', 'city')), null); // the key names another column
  const copy = {...customers, alias: 'Customers_1'}; // a second copy of the table is the same table
  q.sources.push(copy, {...customers, alias: 'Q', table: ['queries', 'q1'], kind: 'query'});
  assert.equal(design.oneEnd(q, join('Customers_1', 'customer_id', 'Orders', 'customer_id')), 'left');
  assert.equal(design.oneEnd(q, join('Q', 'customer_id', 'Orders', 'customer_id')), null); // a saved query is no table
  assert.equal(design.oneEnd(q, join('Gone', 'customer_id', 'Orders', 'customer_id')), null);
});

test('the grid shows nine criteria rows, or the query\'s if more; a cell typed in an empty one makes the rows up to it', () => {
  const q = query(ORDERS);
  const [c] = design.addColumns(q, 'Orders', ['status']);
  assert.equal(design.criteriaShown(q), 9);
  design.setCriteria(q, 5, c.id, "'Open'");
  assert.equal(q.criteria.length, 6);
  assert.deepEqual(q.criteria.slice(2, 5), [{}, {}, {}]);
  assert.equal(design.deleteCriteriaRow(q, 7), 7); // below the query's rows: nothing to delete
  assert.equal(q.criteria.length, 6);
  for (let r = 0; r < 6; r++) design.insertCriteriaRow(q, 0);
  assert.equal(design.criteriaShown(q), 12);
  assert.equal(design.rowLabels(q).filter(l => l === 'or').length, 1); // only the second criteria row is labelled or
});
