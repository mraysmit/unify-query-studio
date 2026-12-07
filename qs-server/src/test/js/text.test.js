// Unit tests for the page's text helpers: escaping, type badges, SQL colouring and drift messages.
import {test} from 'node:test';
import assert from 'node:assert/strict';
import {esc, badge, colorSql, driftMessage} from '../../main/resources/META-INF/resources/js/text.js';

test('esc escapes the five HTML special characters', () => {
  assert.equal(esc(`<a href="x">'&'</a>`), '&lt;a href=&quot;x&quot;&gt;&#39;&amp;&#39;&lt;/a&gt;');
});

test('esc writes null and undefined as nothing, and other values as text', () => {
  assert.equal(esc(null), '');
  assert.equal(esc(undefined), '');
  assert.equal(esc(42), '42');
});

test('badge names each family of types', () => {
  const cases = [['INTEGER', '123'], ['BIGINT', '123'], ['DECIMAL', '123'], ['DOUBLE', '123'], ['VARCHAR', 'abc'], ['CHAR', 'abc'],
    ['DATE', 'date'], ['TIMESTAMP', 'date'], ['TIME', 'time'], ['BOOLEAN', 'bool'], ['VARBINARY', 'bin'], ['BLOB', 'bin']];
  for (const [type, expected] of cases) assert.equal(badge(type), expected, type);
});

test('badge shows any other type in lower case, and ? for none', () => {
  assert.equal(badge('ANY'), 'any');
  assert.equal(badge(null), '?');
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
