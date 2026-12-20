// Unit tests for the page's text helpers: escaping, SQL colouring and drift messages.
import {test} from 'node:test';
import assert from 'node:assert/strict';
import {esc, colorSql, driftMessage, formatKind, FORMATS, formatValue, overtypeEnd, sqlOfFile, queryNameOfFile} from '../../main/resources/META-INF/resources/js/presenters/text.js';

test('esc escapes the five HTML special characters', () => {
  assert.equal(esc(`<a href="x">'&'</a>`), '&lt;a href=&quot;x&quot;&gt;&#39;&amp;&#39;&lt;/a&gt;');
});

test('esc writes null and undefined as nothing, and other values as text', () => {
  assert.equal(esc(null), '');
  assert.equal(esc(undefined), '');
  assert.equal(esc(42), '42');
});

test('colorSql marks keywords, strings, numbers, parameters and comments', () => {
  assert.equal(colorSql("SELECT 1 -- note"),
    '<span class="sql-keyword">SELECT</span> <span class="sql-number">1</span> <span class="sql-comment">-- note</span>');
  assert.equal(colorSql("WHERE x >= :MinTotal"),
    '<span class="sql-keyword">WHERE</span> x &gt;= <span class="sql-param">:MinTotal</span>');
  assert.equal(colorSql("'it''s <b>'"), '<span class="sql-string">&#39;it&#39;&#39;s &lt;b&gt;&#39;</span>');
});

test('colorSql leaves quoted names plain, even ones spelled like keywords, and digits inside names', () => {
  assert.equal(colorSql('"SELECT"'), '&quot;SELECT&quot;');
  assert.equal(colorSql('col1 2.5'), 'col1 <span class="sql-number">2.5</span>');
  assert.equal(colorSql('select'), '<span class="sql-keyword">select</span>');
});

test('driftMessage says what changed in the database since the query was saved', () => {
  assert.equal(driftMessage({problem: 'TABLE_MISSING', table: ['public', 'Orders']}), 'The table public.Orders no longer exists.');
  assert.equal(driftMessage({problem: 'FIELD_MISSING', table: ['Orders'], column: 'total'}), 'The field Orders.total no longer exists.');
  assert.equal(driftMessage({problem: 'TYPE_CHANGED', table: ['Orders'], column: 'total', savedType: 'INTEGER', currentType: 'VARCHAR'}),
    'The field Orders.total was INTEGER when the query was saved and is now VARCHAR.');
});

// ---- Access's named formats, for a column's Format and Decimal Places properties

test('a column\'s kind decides the formats it is offered, as Access offers them by data type', () => {
  assert.equal(formatKind('DECIMAL'), 'number');
  assert.equal(formatKind('DATE'), 'date');
  assert.equal(formatKind('TIMESTAMP'), 'date');
  assert.equal(formatKind('BOOLEAN'), 'boolean');
  assert.equal(formatKind('VARCHAR'), null);
  assert.equal(formatKind(undefined), null);
  assert.deepEqual(FORMATS.number, ['General Number', 'Currency', 'Fixed', 'Standard', 'Percent', 'Scientific']);
  assert.deepEqual(FORMATS.date, ['General Date', 'Long Date', 'Medium Date', 'Short Date', 'Long Time', 'Medium Time', 'Short Time']);
  assert.deepEqual(FORMATS.boolean, ['Yes/No', 'True/False', 'On/Off']);
});

test('numbers in Access\'s number formats, Decimal Places overriding their two places', () => {
  const f = (v, format, decimals, locale = 'en-US') => formatValue(v, {format, decimals}, locale);
  assert.equal(f(3456.789, 'General Number'), '3456.789');
  assert.equal(f(3456.789, 'Currency'), '$3,456.79');
  assert.equal(f(3456.789, 'Currency', null, 'en-GB'), '£3,456.79');
  assert.equal(f(3456.789, 'Currency', null, 'de-DE'), '3.456,79\u00a0€');
  assert.equal(f(3456.789, 'Currency', null, 'zz'), 'US$3,456.79'); // a locale with no region known: dollars
  assert.equal(f(3456.789, 'Fixed'), '3456.79');
  assert.equal(f(3456.789, 'Fixed', 0), '3457');
  assert.equal(f(3456.789, 'Standard'), '3,456.79');
  assert.equal(f(1.23, 'Percent'), '123.00%');
  assert.equal(f(1.23, 'Percent', 0), '123%');
  assert.equal(f(3456.789, 'Scientific'), '3.46E+03');
  assert.equal(f(0.000123, 'Scientific', 1), '1.2E-04');
  assert.equal(f(3456.789, undefined, 1), 3456.789); // Decimal Places alone changes nothing, as in Access
});

test('dates and times in Access\'s date formats, read as the database gives them', () => {
  const f = (v, format) => formatValue(v, {format}, 'en-US');
  assert.equal(f('2026-10-03', 'General Date'), '2026-10-03');
  assert.equal(f('2026-10-03', 'Long Date'), 'Saturday, October 3, 2026');
  assert.equal(f('2026-10-03', 'Medium Date'), '03-Oct-26');
  assert.equal(f('2026-10-03', 'Short Date'), '10/3/2026');
  assert.equal(f('2026-10-03 13:45:07', 'Long Time'), '1:45:07 PM');
  assert.equal(f('2026-10-03 13:45:07', 'Medium Time'), '01:45 PM');
  assert.equal(f('2026-10-03 13:45:07', 'Short Time'), '13:45');
  assert.equal(f('not a date', 'Short Date'), 'not a date');
});

test('yes and no in Access\'s Yes/No formats; NULL and an unformatted value stay as they are', () => {
  const f = (v, format) => formatValue(v, {format}, 'en-US');
  assert.deepEqual([f(true, 'Yes/No'), f(false, 'Yes/No'), f(1, 'True/False'), f(0, 'On/Off')], ['Yes', 'No', 'True', 'Off']);
  assert.equal(f(null, 'Currency'), null);
  assert.equal(formatValue('text', undefined, 'en-US'), 'text');
});

test('overtype replaces as many characters after the cursor as are typed, never past the end of a line, and a selection as it is', () => {
  assert.equal(overtypeEnd('>= 500', 3, 3, 1), 4);
  assert.equal(overtypeEnd('>= 500', 3, 3, 2), 5);
  assert.equal(overtypeEnd('>= 500', 6, 6, 1), 6);
  assert.equal(overtypeEnd('>= 500', 5, 5, 3), 6);
  assert.equal(overtypeEnd('SELECT 1\nFROM t', 8, 8, 1), 8);
  assert.equal(overtypeEnd('SELECT 1\nFROM t', 6, 6, 4), 8);
  assert.equal(overtypeEnd('>= 500', 0, 2, 1), 2);
});

test('a .sql file is read as one query, without the semicolons and blank lines that end it (S10)', () => {
  assert.equal(sqlOfFile('SELECT 1;\n'), 'SELECT 1');
  assert.equal(sqlOfFile('\uFEFF\n  SELECT "a"\nFROM "t" ;; \r\n\r\n'), 'SELECT "a"\nFROM "t"');
  assert.equal(sqlOfFile("SELECT ';'"), "SELECT ';'");
  assert.equal(sqlOfFile('SELECT 1; SELECT 2;'), 'SELECT 1; SELECT 2'); // the server says why it is not one query
  assert.equal(sqlOfFile(' ;\n'), '');
});

test('a query imported from a file is named after the file, without .sql (S10)', () => {
  assert.equal(queryNameOfFile('Big orders.sql'), 'Big orders');
  assert.equal(queryNameOfFile('report.SQL'), 'report');
  assert.equal(queryNameOfFile('notes.txt'), 'notes.txt');
  assert.equal(queryNameOfFile('.sql'), 'Untitled query');
});
