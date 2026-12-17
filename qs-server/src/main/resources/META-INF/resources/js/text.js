// Text for the designer page: HTML escaping, SQL colouring and the messages about a
// database that changed since a query was saved. No DOM and no server: unit-tested in src/test/js.

export const esc = value => String(value ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
export const NUMERIC = new Set(['TINYINT','SMALLINT','INTEGER','BIGINT','DECIMAL','NUMERIC','FLOAT','REAL','DOUBLE']);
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

// ---- Access's named formats, for a column's Format and Decimal Places properties (G31)

/** The named formats Access offers for each kind of column. */
export const FORMATS = {
  number: ['General Number', 'Currency', 'Fixed', 'Standard', 'Percent', 'Scientific'],
  date: ['General Date', 'Long Date', 'Medium Date', 'Short Date', 'Long Time', 'Medium Time', 'Short Time'],
  boolean: ['Yes/No', 'True/False', 'On/Off']
};
const DATES = new Set(['DATE', 'TIME', 'TIMESTAMP']);
/** A column's kind for its Format: number, date or boolean; null for text and the rest, which have none. */
export function formatKind(type) {
  return NUMERIC.has(type) ? 'number' : DATES.has(type) ? 'date' : type === 'BOOLEAN' ? 'boolean' : null;
}
// Currency, as Access takes it from the regional settings: from the locale's region; dollars if it is not known.
const EURO = 'AT BE CY DE EE ES FI FR GR HR IE IT LT LU LV MT NL PT SI SK'.split(' ');
const CURRENCIES = {US: 'USD', GB: 'GBP', CA: 'CAD', AU: 'AUD', NZ: 'NZD', IN: 'INR', JP: 'JPY', CN: 'CNY', CH: 'CHF', SE: 'SEK',
  NO: 'NOK', DK: 'DKK', PL: 'PLN', ...Object.fromEntries(EURO.map(r => [r, 'EUR']))};
function currency(locale) { return CURRENCIES[new Intl.Locale(locale).maximize().region] ?? 'USD'; }
const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
const two = n => String(n).padStart(2, '0');
/** A date, time or timestamp as the database gives it (ISO text), with its parts read as they are, in no time zone. */
function dateOf(text) {
  const m = /^(\d{4})-(\d\d)-(\d\d)(?:[ T](\d\d):(\d\d):(\d\d))?/.exec(text);
  return m && new Date(+m[1], m[2] - 1, +m[3], +(m[4] ?? 0), +(m[5] ?? 0), +(m[6] ?? 0));
}
/**
 * A result value in a column's named format, as Access shows it in a datasheet; Decimal Places sets the
 * places of the number formats that have them (two otherwise). NULL, and a value with no format, stay as they are.
 */
export function formatValue(value, {format, decimals} = {}, locale = navigator.language) {
  if (value == null || !format) return value;
  const places = decimals ?? 2;
  const number = options => new Intl.NumberFormat(locale, {minimumFractionDigits: places, maximumFractionDigits: places, ...options}).format(Number(value));
  const date = dateOf(String(value));
  switch (format) {
    case 'Currency': return number({style: 'currency', currency: currency(locale)});
    case 'Fixed': return number({useGrouping: false});
    case 'Standard': return number({});
    case 'Percent': return number({style: 'percent'});
    case 'Scientific': return Number(value).toExponential(places).toUpperCase().replace(/E([+-])(\d)$/, 'E$10$2');
    case 'Yes/No': return value === true || value === 1 ? 'Yes' : 'No';
    case 'True/False': return value === true || value === 1 ? 'True' : 'False';
    case 'On/Off': return value === true || value === 1 ? 'On' : 'Off';
    case 'Long Date': return date ? date.toLocaleDateString(locale, {weekday: 'long', year: 'numeric', month: 'long', day: 'numeric'}) : value;
    case 'Medium Date': return date ? `${two(date.getDate())}-${MONTHS[date.getMonth()]}-${two(date.getFullYear() % 100)}` : value;
    case 'Short Date': return date ? date.toLocaleDateString(locale) : value;
    case 'Long Time': return date ? date.toLocaleTimeString(locale) : value;
    case 'Medium Time': return date ? `${two((date.getHours() + 11) % 12 + 1)}:${two(date.getMinutes())} ${date.getHours() < 12 ? 'AM' : 'PM'}` : value;
    case 'Short Time': return date ? `${two(date.getHours())}:${two(date.getMinutes())}` : value;
    default: return String(value); // General Number and General Date show the value as the database gives it
  }
}
/**
 * Where overtype's replacement ends, as Access's overtype mode replaces: as many characters after the cursor as
 * are typed, never past the end of the line; a selection is replaced as it is.
 */
export function overtypeEnd(value, start, end, length) {
  if (start !== end) return end;
  const line = value.indexOf('\n', start);
  return Math.min(start + length, line < 0 ? value.length : line);
}

// ---- Import SQL (S10)

/** A .sql file's text as one query: without the semicolons and blank lines that end it, as a file's statement usually is. */
export function sqlOfFile(text) {
  return text.replace(/[\s;]+$/, '').trim();
}
/** The name of a query imported from a file: the file's, without .sql. */
export function queryNameOfFile(fileName) {
  return fileName.replace(/\.sql$/i, '').trim() || 'Untitled query';
}
