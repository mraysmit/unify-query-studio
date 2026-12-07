// Text for the designer page: HTML escaping, type badges, SQL colouring and the messages about a
// database that changed since a query was saved. No DOM and no server: unit-tested in src/test/js.

export const esc = value => String(value ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
export const NUMERIC = new Set(['TINYINT','SMALLINT','INTEGER','BIGINT','DECIMAL','NUMERIC','FLOAT','REAL','DOUBLE']);
export function badge(type) {
  if (NUMERIC.has(type)) return '123';
  if (/CHAR/.test(type)) return 'abc';
  if (type === 'DATE' || /TIMESTAMP/.test(type)) return 'date';
  if (/^TIME/.test(type)) return 'time';
  if (type === 'BOOLEAN') return 'bool';
  if (/BINARY|BLOB/.test(type)) return 'bin';
  return (type || '?').toLowerCase();
}
const KEYWORDS = 'SELECT|DISTINCT|AS|FROM|INNER|LEFT|RIGHT|FULL|OUTER|CROSS|JOIN|ON|WHERE|AND|OR|NOT|IS|NULL|LIKE|BETWEEN|ASYMMETRIC|SYMMETRIC|IN|EXISTS|GROUP|BY|HAVING|ORDER|ASC|DESC|NULLS|FIRST|LAST|LIMIT|OFFSET|FETCH|NEXT|ROWS|ROW|ONLY|UNION|ALL|EXCEPT|INTERSECT|CASE|WHEN|THEN|ELSE|END|CAST|DATE|TIME|TIMESTAMP|INTERVAL|SUM|COUNT|AVG|MIN|MAX|STDDEV_SAMP|VAR_SAMP|TRUE|FALSE';
const TOKENS = new RegExp(`('(?:[^']|'')*'|"(?:[^"]|"")*"|--[^\\n]*|:[A-Za-z_][A-Za-z0-9_]*|\\b(?:${KEYWORDS})\\b|\\b\\d+(?:\\.\\d+)?\\b)`, 'gi');
export function colorSql(sql) {
  return sql.split(TOKENS).map((t, i) => {
    if (i % 2 === 0 || !t) return esc(t);
    if (t.startsWith("'")) return `<span class="sql-string">${esc(t)}</span>`;
    if (t.startsWith('"')) return esc(t);
    if (t.startsWith('--')) return `<span class="sql-comment">${esc(t)}</span>`;
    if (t.startsWith(':')) return `<span class="sql-param">${esc(t)}</span>`;
    if (/^\d/.test(t)) return `<span class="sql-number">${esc(t)}</span>`;
    return `<span class="sql-keyword">${esc(t)}</span>`;
  }).join('');
}
export function driftMessage(d) {
  const table = d.table.join('.');
  if (d.problem === 'TABLE_MISSING') return `The table ${table} no longer exists.`;
  if (d.problem === 'FIELD_MISSING') return `The field ${table}.${d.column} no longer exists.`;
  return `The field ${table}.${d.column} was ${d.savedType} when the query was saved and is now ${d.currentType}.`;
}
