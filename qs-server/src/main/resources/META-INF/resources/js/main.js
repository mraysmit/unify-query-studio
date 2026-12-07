// Query Studio designer. The server owns the catalog, the design-to-SQL mapping, validation and
// running; this page only edits a design and shows what the server answers. No framework, no build.
const $ = id => document.getElementById(id);
const esc = value => String(value ?? '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
const ico = name => `<svg class="icon" aria-hidden="true"><use href="#i-${name}"/></svg>`;
const uuid = () => globalThis.crypto?.randomUUID?.() || 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, c => { const r = Math.random() * 16 | 0; return (c === 'x' ? r : (r & 3 | 8)).toString(16); });
const NUMERIC = new Set(['TINYINT','SMALLINT','INTEGER','BIGINT','DECIMAL','NUMERIC','FLOAT','REAL','DOUBLE']);
const TOTALS = [['GROUP_BY','Group By'],['SUM','Sum'],['AVG','Avg'],['MIN','Min'],['MAX','Max'],['COUNT','Count'],['STDEV','StDev'],['VAR','Var'],['EXPRESSION','Expression'],['WHERE','Where']];
const NUMBERS_ONLY = new Set(['SUM','AVG','STDEV','VAR']);
const WHERE_SHOWN = "Query Studio can't display the field for which you entered Where in the Total row. To show the field, add it to the grid a second time.";

let connections = [], conn = null, catalog = {tables: []}, saved = [];
let q = blank(), dirty = false, compiled = null, diagnostics = [], compileSeq = 0, compileTimer = null, compiling = Promise.resolve();
let result = null, running = null, selectedJoin = null, selectedColumn = null, joinStart = null, picked = null, criteriaRow = 0, nextId = 1, toastTimer;
const parameterValues = JSON.parse(sessionStorage.getItem('qs.parameters') || '{}');

function blank() {
  return {id: null, version: null, name: 'Untitled query', description: '', sources: [], joins: [], columns: [], criteria: [{}, {}],
    totals: false, uniqueValues: false, topValues: null, outputAllFields: false, sqlOnly: null, drift: []};
}
function columnId() { return 'k' + (nextId++); }
function toast(message) { $('toast').textContent = message; $('toast').classList.add('visible'); clearTimeout(toastTimer); toastTimer = setTimeout(() => $('toast').classList.remove('visible'), 4000); }
function badge(type) {
  if (NUMERIC.has(type)) return '123';
  if (/CHAR/.test(type)) return 'abc';
  if (type === 'DATE' || /TIMESTAMP/.test(type)) return 'date';
  if (/^TIME/.test(type)) return 'time';
  if (type === 'BOOLEAN') return 'bool';
  if (/BINARY|BLOB/.test(type)) return 'bin';
  return (type || '?').toLowerCase();
}

// ---- Talking to the server ----
async function api(method, path, body) {
  let response;
  try {
    response = await fetch(path, {method, credentials: 'same-origin', headers: body === undefined ? {} : {'Content-Type': 'application/json'},
      body: body === undefined ? undefined : JSON.stringify(body)});
  } catch {
    toast('The server could not be reached, or your session has ended. Reload the page to sign in again.');
    return {ok: false, status: 0, data: null};
  }
  const text = await response.text();
  let data = null;
  if (text) { try { data = JSON.parse(text); } catch { data = {message: text}; } }
  return {ok: response.ok, status: response.status, data};
}
const connectionPath = path => `api/connections/${encodeURIComponent(conn.id)}/${path}`;
function messageOf(r) { return r.data?.message || r.data?.diagnostics?.map(d => d.message).join(' ') || `The server answered ${r.status}.`; }

// ---- Connections ----
async function bootstrap() {
  const r = await api('GET', 'api/connections');
  connections = r.ok ? r.data : [];
  const last = localStorage.getItem('qs.connection');
  if (last && connections.some(c => c.id === last)) await useConnection(last, false); else showStart();
}
function showStart() {
  $('connectionList').innerHTML = connections.map(c => `<button class="connection" data-connection="${esc(c.id)}">${ico('database')}<span><strong>${esc(c.name)}</strong><small>${esc(c.dialect)}</small></span></button>`).join('')
    || '<p>You may not use any connection yet. Ask an administrator for access.</p>';
  $('startCard').hidden = false;
}
async function useConnection(id, addTables = true) {
  conn = connections.find(c => c.id === id);
  localStorage.setItem('qs.connection', id);
  $('startCard').hidden = true;
  $('databaseName').textContent = conn.name;
  $('dialectLabel').textContent = conn.dialect;
  $('statusConnection').textContent = conn.name + ' · ' + conn.dialect;
  await Promise.all([loadCatalog(), loadSaved()]);
  load(blank());
  if (addTables) showAddTables();
}
async function loadCatalog() {
  const r = await api('GET', connectionPath('catalog'));
  catalog = r.ok ? r.data : {tables: []};
  $('catalogNotices').innerHTML = (catalog.notices || []).map(n => `<p>${esc(n)}</p>`).join('');
  $('databaseMeta').textContent = `${conn.dialect} · ${catalog.tables.length} tables`;
  renderSidebar();
}
async function loadSaved() {
  const r = await api('GET', 'api/queries');
  saved = r.ok ? r.data.filter(s => s.connectionId === conn.id) : [];
  renderSidebar();
}
// A table is known by its qualified name: schema and name, or the name alone in a database without schemas.
function sameName(a, b) { return a.length === b.length && a.every((part, i) => part === b[i]); }
function catalogTable(source) { return catalog.tables.find(t => sameName(t.qualifiedName, source.table)) || null; }
/** A table's qualified name from its data-table and data-schema (data-pick and data-pick-schema in the pane). */
function tableName(name, schema) { return schema ? [schema, name] : [name]; }
/** The schema as a muted prefix, then the name; the list is searched on the same text. */
function tableLabel(t) { return (t.qualifiedName.length > 1 ? `<span class="schema">${esc(t.qualifiedName.slice(0, -1).join('.'))}.</span>` : '') + esc(t.name); }
function tableMatches(t, search) { return t.qualifiedName.join('.').toLowerCase().includes(search); }
function schemaAttribute(t, attribute) { return t.qualifiedName.length > 1 ? ` ${attribute}="${esc(t.qualifiedName.slice(0, -1).join('.'))}"` : ''; }

// ---- Sidebar ----
function onCanvas(t) { return q.sources.some(s => sameName(s.table, t.qualifiedName)); }
function renderSidebar() {
  const search = $('tableSearch').value.toLowerCase();
  $('tableCount').textContent = catalog.tables.length;
  $('catalog').innerHTML = catalog.tables.filter(t => tableMatches(t, search)).map(t =>
    `<button class="catalog-table ${onCanvas(t) ? 'added' : ''}" data-table="${esc(t.name)}"${schemaAttribute(t, 'data-schema')} draggable="true" title="Add ${esc(t.qualifiedName.join('.'))} to the canvas">${ico('table')}<span>${tableLabel(t)}</span>${t.type === 'VIEW' ? '<small>view</small>' : '<small></small>'}<span class="plus">${onCanvas(t) ? '✓' : '+'}</span></button>`).join('')
    || '<p class="sidebar-empty">No tables found</p>';
  $('queryCount').textContent = saved.length;
  $('savedQueries').innerHTML = saved.map(s => `<div class="saved-query ${s.id === q.id ? 'active' : ''}" data-query="${esc(s.id)}" title="${esc(s.description || '')}"><button class="open-query">${ico('query')}<span>${esc(s.name)}</span></button><button class="icon-button add-source" title="Add ${esc(s.name)} to the canvas as a source" aria-label="Add ${esc(s.name)} as a source">${ico('plus')}</button></div>`).join('')
    || '<div class="sidebar-empty">Saved queries appear here.</div>';
}

// ---- The open query ----
function load(query) {
  q = query; dirty = false; compiled = null; diagnostics = []; result = null; selectedJoin = null; selectedColumn = null; joinStart = null; picked = null;
  setTab('sql'); clearResults('Ready to run');
  closeSqlEditor();
  render(); compileNow();
}
function render() {
  $('queryName').textContent = q.name;
  $('historyButton').disabled = !q.id;
  $('sqlOnlyNotice').hidden = !q.sqlOnly;
  if (q.sqlOnly) $('sqlOnlyNotice').innerHTML = `${ico('info')} <span><strong>SQL only.</strong> ${esc(q.sqlOnly.reason)} The query still runs and saves; edit it in the SQL tab.</span>`;
  $('canvasSection').hidden = !!q.sqlOnly; $('gridSection').hidden = !!q.sqlOnly;
  renderDrift(); renderSidebar(); renderCards(); renderGrid(); syncTools();
}
function syncTools() {
  for (const [id, on] of [['toggleTotals', q.totals], ['toggleUnique', q.uniqueValues]]) { $(id).classList.toggle('on', on); $(id).setAttribute('aria-pressed', String(on)); }
  const top = q.topValues == null ? '' : String(q.topValues);
  if (![...$('topValues').options].some(o => o.value === top)) $('topValues').add(new Option(top, top));
  $('topValues').value = top;
  $('propDescription').value = q.description || '';
  $('propOutputAll').checked = q.outputAllFields; $('propUnique').checked = q.uniqueValues; $('propTopValues').value = q.topValues ?? '';
  $('relationshipCount').textContent = `${q.sources.length} table${q.sources.length === 1 ? '' : 's'} · ${q.joins.length} join${q.joins.length === 1 ? '' : 's'}`;
  $('fieldCount').textContent = `${q.columns.length} field${q.columns.length === 1 ? '' : 's'}`;
}
/** The design changed: results are stale, and the SQL is compiled again. `redraw` re-renders the canvas and grid. */
function changed(redraw = true) {
  dirty = true; result = null; clearResults('Query changed · run to refresh');
  if (redraw) render(); else syncTools();
  scheduleCompile();
}
function designJson() {
  return {
    sources: q.sources.map(s => ({alias: s.alias, table: s.table})),
    joins: q.joins.map(j => ({type: j.type, left: j.left, right: j.right})),
    columns: q.columns.map(c => ({id: c.id, table: c.table ?? null, field: c.field ?? null, expression: c.expression ?? null,
      alias: c.alias || null, total: q.totals ? (c.total || 'GROUP_BY') : null, sort: c.sort || null, show: c.show})),
    criteria: q.criteria, totals: q.totals, uniqueValues: q.uniqueValues, topValues: q.topValues, outputAllFields: q.outputAllFields
  };
}

// ---- Compiling: the SQL tab and the marks on the design ----
function scheduleCompile() { clearTimeout(compileTimer); compileTimer = setTimeout(compileNow, 120); }
function compileNow() { clearTimeout(compileTimer); compiling = compile(); return compiling; }
async function compile() {
  const seq = ++compileSeq;
  if (q.sqlOnly) { compiled = null; diagnostics = []; showSql(q.sqlOnly.sql); mark(); return; }
  if (!q.columns.length && !q.outputAllFields) {
    compiled = null; diagnostics = [];
    showSql(q.sources.length ? '-- Add fields to the grid: double-click a field on a card.' : '-- Add a table to begin your query, or click here and type SQL.');
    mark(); return;
  }
  const r = await api('POST', connectionPath('design:compile'), designJson());
  if (seq !== compileSeq) return;
  compiled = r.ok ? r.data : null;
  diagnostics = r.ok ? [] : (r.data?.diagnostics || [{element: 'design', message: messageOf(r)}]);
  showSql(r.ok ? r.data.targetSql : (r.data?.canonicalSql || '-- The design has a problem: see the marked elements.'));
  mark();
}
function showSql(sql) {
  $('sqlCode').innerHTML = colorSql(sql);
  $('sqlLines').textContent = sql.split('\n').map((_, i) => i + 1).join('\n');
}
const KEYWORDS = 'SELECT|DISTINCT|AS|FROM|INNER|LEFT|RIGHT|FULL|OUTER|CROSS|JOIN|ON|WHERE|AND|OR|NOT|IS|NULL|LIKE|BETWEEN|ASYMMETRIC|SYMMETRIC|IN|EXISTS|GROUP|BY|HAVING|ORDER|ASC|DESC|NULLS|FIRST|LAST|LIMIT|OFFSET|FETCH|NEXT|ROWS|ROW|ONLY|UNION|ALL|EXCEPT|INTERSECT|CASE|WHEN|THEN|ELSE|END|CAST|DATE|TIME|TIMESTAMP|INTERVAL|SUM|COUNT|AVG|MIN|MAX|STDDEV_SAMP|VAR_SAMP|TRUE|FALSE';
const TOKENS = new RegExp(`('(?:[^']|'')*'|"(?:[^"]|"")*"|--[^\\n]*|:[A-Za-z_][A-Za-z0-9_]*|\\b(?:${KEYWORDS})\\b|\\b\\d+(?:\\.\\d+)?\\b)`, 'gi');
function colorSql(sql) {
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
/** Puts each diagnostic on the element at fault: a cell, a column, a source card or a join line; the rest in the SQL tab. */
function mark() {
  document.querySelectorAll('.criteria-error').forEach(el => { el.classList.remove('criteria-error'); el.removeAttribute('aria-invalid'); el.title = ''; });
  document.querySelectorAll('.cell-fault-layer').forEach(el => el.remove());
  document.querySelectorAll('.table-card.error, .grid-column.error, #connections .join.error').forEach(el => { el.classList.remove('error'); if (!el.classList.contains('drift')) el.removeAttribute('title'); });
  const notes = [];
  for (const d of diagnostics) {
    let el = null;
    if (d.element === 'cell') el = document.querySelector(`.grid-column[data-column="${CSS.escape(d.column)}"] [data-row="c${d.row}"] input`);
    if (d.element === 'column') el = document.querySelector(`.grid-column[data-column="${CSS.escape(d.column)}"] [data-row="field"] input`);
    if (el) { el.classList.add('criteria-error'); el.setAttribute('aria-invalid', 'true'); el.title = d.message; if (d.startColumn) underline(el, d.startColumn - 1, d.endColumn); }
    if (d.element === 'source') { const card = cardFor(d.source); if (card) { card.classList.add('error'); card.title = d.message; } }
    if (d.element === 'join') { const line = document.querySelector(`#connections .join[data-join="${d.join}"]`); if (line) line.classList.add('error'); }
    if (!el) notes.push(d.message);
  }
  $('sqlNotice').hidden = !notes.length && !diagnostics.length;
  $('sqlNotice').innerHTML = diagnostics.length ? ico('info') + ' ' + [...new Set(diagnostics.map(d => d.message))].map(esc).join('<br>') : '';
}
/**
 * Underlines the characters at fault in a cell (0-based, end exclusive). An input cannot style part of
 * its text, so a layer laid out like the input, with transparent text, sits over it and follows its scroll.
 */
function underline(input, start, end) {
  const text = input.value;
  if (start < 0 || end > text.length || start >= end) return;
  const cs = getComputedStyle(input), layer = document.createElement('span');
  layer.className = 'cell-fault-layer';
  layer.setAttribute('aria-hidden', 'true');
  for (const p of ['font', 'letterSpacing', 'paddingLeft', 'paddingRight', 'textIndent']) layer.style[p] = cs[p];
  Object.assign(layer.style, {left: input.offsetLeft + 'px', top: input.offsetTop + 'px', width: input.offsetWidth + 'px',
    height: input.offsetHeight + 'px', lineHeight: input.offsetHeight + 'px'});
  layer.innerHTML = esc(text.slice(0, start)) + `<span class="cell-fault">${esc(text.slice(start, end))}</span>` + esc(text.slice(end));
  input.after(layer);
  const follow = () => { layer.scrollLeft = input.scrollLeft; };
  follow();
  input.addEventListener('scroll', follow);
}

// ---- Sources and the canvas ----
let queue = Promise.resolve();
function serial(task) { queue = queue.then(task, task); return queue; }
function addSource(request, position) {
  return serial(async () => {
    const r = await api('POST', connectionPath('design:add-source'), {design: designJson(), ...request});
    if (!r.ok) { toast(messageOf(r)); return; }
    const {source, joins, fields} = r.data;
    q.sources.push(sourceOf(source, fields, position));
    q.joins.push(...joins);
    changed();
  });
}
function sourceOf(source, fields, position) {
  const i = q.sources.length, meta = catalogTable(source);
  return {alias: source.alias, table: source.table, x: Math.round(position?.x ?? 40 + (i % 3) * 300), y: Math.round(position?.y ?? 30 + Math.floor(i / 3) * 250),
    kind: source.table[0] === 'queries' && source.table.length === 2 ? 'query' : meta?.type === 'VIEW' ? 'view' : 'table',
    pk: fields.filter(f => f.key).map(f => f.name), fields: fields.map(f => ({name: f.name, type: f.type, nullable: f.nullable}))};
}
/** The fields of a source that came from SQL, from the server: the table list holds no fields (F2). */
async function fieldsOf(table) {
  const request = table.length === 2 && table[0] === 'queries' ? {query: table[1]} : {table};
  const r = await api('POST', connectionPath('design:add-source'), {design: null, ...request});
  return r.ok ? r.data.fields : [];
}
function removeSource(alias) {
  q.sources = q.sources.filter(s => s.alias !== alias);
  const gone = new Set(q.columns.filter(c => c.table === alias).map(c => c.id));
  q.columns = q.columns.filter(c => !gone.has(c.id));
  q.joins = q.joins.filter(j => j.left.source !== alias && j.right.source !== alias);
  if (picked?.source === alias) picked = null;
  selectedJoin = null; changed();
}
const COLORS = ['violet', 'blue', 'teal', 'amber'];
function renderCards() {
  $('canvasHint').hidden = q.sources.length > 0;
  $('cards').innerHTML = q.sources.map((s, i) => {
    const used = new Set(q.columns.filter(c => c.table === s.alias).map(c => c.field));
    const rows = [{name: '*', type: null}, ...s.fields].map(f => {
      const title = f.name === '*' ? 'All fields' : `${f.type}${f.nullable === false ? ' · required' : ''}`;
      const on = isPicked(s.alias, f.name);
      return `<div class="table-field ${used.has(f.name) ? 'selected' : ''} ${on ? 'picked' : ''} ${joinStart?.source === s.alias && joinStart.column === f.name ? 'join-source' : ''}" draggable="true" tabindex="0" role="button" aria-pressed="${on}" data-field="${esc(f.name)}" title="${esc(title)}" aria-label="${esc(s.alias + '.' + f.name)}"><span class="field-key">${s.pk.includes(f.name) ? ico('key') : '·'}</span><span>${esc(f.name)}</span>${f.type ? `<span class="datatype">${esc(badge(f.type))}</span>` : ''}${used.has(f.name) ? '<span class="selected-dot"></span>' : ''}</div>`;
    }).join('');
    return `<article class="table-card" data-alias="${esc(s.alias)}" style="left: ${s.x}px; top: ${s.y}px;"><div class="table-head ${s.kind === 'query' ? 'amber' : COLORS[i % 4]}" tabindex="0" role="button" title="Drag to move; arrow keys move it 10 px" aria-label="Move ${esc(s.alias)}">${ico(s.kind === 'query' ? 'query' : 'table')}<strong>${esc(s.alias)}</strong>${s.kind === 'view' ? '<small class="kind">view</small>' : ''}<button class="icon-button remove-table" title="Remove ${esc(s.alias)} with its grid columns and joins" aria-label="Remove ${esc(s.alias)}">${ico('close')}</button></div>${rows}</article>`;
  }).join('');
  markDrift(); updateCanvasSize(); drawJoins(); mark();
}
function cardFor(alias) { return [...$('cards').children].find(el => el.dataset.alias === alias); }
/**
 * Fields selected on one card, as Access selects them: a click selects one field, double-clicking the
 * header (or Enter on it) selects all of them, and dragging or Enter on a selected field adds them all.
 */
function isPicked(alias, field) { return picked?.source === alias && picked.fields.includes(field); }
function pick(alias, fields) {
  picked = alias && fields.length ? {source: alias, fields} : null;
  document.querySelectorAll('#cards .table-field').forEach(el => {
    const on = isPicked(el.closest('[data-alias]').dataset.alias, el.dataset.field);
    el.classList.toggle('picked', on); el.setAttribute('aria-pressed', String(on));
  });
}
function pickAll(alias) { pick(alias, q.sources.find(s => s.alias === alias).fields.map(f => f.name)); }
/** What a field brings to the grid: the whole selection if it is part of it, otherwise the field alone. */
function pickedWith(alias, field) { return isPicked(alias, field) ? picked.fields : [field]; }
function updateCanvasSize() {
  const width = Math.max(760, ...q.sources.map(s => s.x + 280)), height = Math.max(282, ...q.sources.map(s => s.y + 72 + (s.fields.length + 1) * 31));
  for (const el of [$('canvas'), $('connections')]) { el.style.width = width + 'px'; el.style.height = height + 'px'; }
}
function fieldPoint(alias, field, side) {
  const card = cardFor(alias); if (!card) return null;
  const row = [...card.querySelectorAll('.table-field')].find(el => el.dataset.field === field); if (!row) return null;
  return {x: card.offsetLeft + (side === 'right' ? card.offsetWidth : 0), y: card.offsetTop + row.offsetTop + row.offsetHeight / 2};
}
/** One line per join; an outer join carries an arrow pointing at the side that shows only matching rows, as in Access. */
function drawJoins() {
  $('connections').innerHTML = q.joins.map((j, i) => {
    const a = cardFor(j.left.source), b = cardFor(j.right.source); if (!a || !b) return '';
    const forward = a.offsetLeft <= b.offsetLeft;
    const p = fieldPoint(j.left.source, j.left.column, forward ? 'right' : 'left'), t = fieldPoint(j.right.source, j.right.column, forward ? 'left' : 'right');
    if (!p || !t) return '';
    const d = Math.max(40, Math.abs(t.x - p.x) * .48), s = forward ? 1 : -1;
    const path = `M ${p.x} ${p.y} C ${p.x + d * s} ${p.y}, ${t.x - d * s} ${t.y}, ${t.x} ${t.y}`;
    const mx = (p.x + t.x) / 2, my = (p.y + t.y) / 2;
    const head = j.type === 'LEFT' ? {at: t, dir: forward ? 1 : -1} : j.type === 'RIGHT' ? {at: p, dir: forward ? -1 : 1} : null;
    const arrow = head ? `<path class="join-arrow" d="M ${head.at.x} ${head.at.y} l ${-9 * head.dir} -5 l 0 10 Z"/>` : '';
    return `<g class="join ${selectedJoin === i ? 'selected' : ''}" data-join="${i}"><path class="join-path" d="${path}"/><path class="join-hit" d="${path}"/><circle cx="${p.x}" cy="${p.y}" r="3.5"/><circle cx="${t.x}" cy="${t.y}" r="3.5"/>${arrow}<g class="join-label" tabindex="0" role="button" aria-label="${esc(j.type)} join between ${esc(j.left.source)} and ${esc(j.right.source)}"><rect x="${mx - 26}" y="${my - 10}" width="52" height="20" rx="4"/><text x="${mx}" y="${my + 3.5}" text-anchor="middle">${esc(j.type)}</text></g></g>`;
  }).join('');
}
function addJoin(left, right) {
  if (left.source === right.source) { toast('Join two different sources. Add a second copy of a table to join it to itself.'); return; }
  q.joins.push({type: 'INNER', left, right});
  joinStart = null; $('cancelJoin').hidden = true; changed();
}
function joinOptions(j, left, right) {
  return [['INNER', 'Only include rows where the joined fields from both tables are equal.'],
    ['LEFT', `Include ALL records from '${left}' and only those records from '${right}' where the joined fields are equal.`],
    ['RIGHT', `Include ALL records from '${right}' and only those records from '${left}' where the joined fields are equal.`]]
    .map(([v, text], n) => `<label class="radio-option"><input type="radio" name="joinType" value="${v}" ${j.type === v ? 'checked' : ''}><span><strong>${n + 1}:</strong> ${esc(text)}</span></label>`).join('');
}
function showJoinProperties(index) {
  const j = q.joins[index];
  dialog('Join Properties', `<div class="form-row"><label>Left table<b>${esc(j.left.source)}</b></label><label>Right table<b>${esc(j.right.source)}</b></label></div><div class="form-row"><label>Left column<b>${esc(j.left.column)}</b></label><label>Right column<b>${esc(j.right.column)}</b></label></div>${joinOptions(j, j.left.source, j.right.source)}`,
    '<button class="btn danger" id="removeJoin">Remove join</button><button class="btn" data-close>Cancel</button><button class="btn primary" id="applyJoin">OK</button>');
  $('applyJoin').onclick = () => { j.type = document.querySelector('#dialog input[name=joinType]:checked').value; closeDialog(); changed(); };
  $('removeJoin').onclick = () => { q.joins.splice(index, 1); selectedJoin = null; closeDialog(); changed(); };
}
/** The toolbar's Join: both fields picked in a dialog, for users who do not drag. */
function showNewJoin() {
  if (q.sources.length < 2) { toast('Add at least two sources to join.'); return; }
  const sourceSelect = (id, n) => `<select id="${id}">${q.sources.map((s, i) => `<option ${i === n ? 'selected' : ''}>${esc(s.alias)}</option>`).join('')}</select>`;
  dialog('New join', `<div class="form-row"><label>Left table${sourceSelect('joinLeft', 0)}</label><label>Right table${sourceSelect('joinRight', 1)}</label></div><div class="form-row"><label>Left column<select id="joinLeftField"></select></label><label>Right column<select id="joinRightField"></select></label></div>${joinOptions({type: 'INNER'}, 'the left table', 'the right table')}`,
    '<button class="btn" data-close>Cancel</button><button class="btn primary" id="createJoin">OK</button>');
  const fill = side => { const s = q.sources.find(x => x.alias === $('join' + side).value); $('join' + side + 'Field').innerHTML = s.fields.map(f => `<option>${esc(f.name)}</option>`).join(''); };
  fill('Left'); fill('Right'); $('joinLeft').onchange = () => fill('Left'); $('joinRight').onchange = () => fill('Right');
  $('createJoin').onclick = () => {
    const type = document.querySelector('#dialog input[name=joinType]:checked').value;
    closeDialog(); addJoin({source: $('joinLeft').value, column: $('joinLeftField').value}, {source: $('joinRight').value, column: $('joinRightField').value});
    q.joins[q.joins.length - 1].type = type; changed();
  };
}

// ---- The design grid ----
function fieldType(c) { return q.sources.find(s => s.alias === c.table)?.fields.find(f => f.name === c.field)?.type; }
function addColumn(alias, field) { addColumns(alias, [field]); }
function addColumns(alias, fields) {
  for (const field of fields) q.columns.push({id: columnId(), table: alias, field, expression: null, alias: '', total: 'GROUP_BY', sort: '', show: true});
  changed();
  requestAnimationFrame(() => { $('gridScroll').scrollLeft = $('gridScroll').scrollWidth; });
}
function fieldText(c) { return c.expression != null ? c.expression : c.field === '*' ? c.table + '.*' : c.field; }
function rowLabels() { return ['', 'Field', 'Table', 'Alias', ...(q.totals ? ['Total'] : []), 'Sort', 'Show', ...q.criteria.map((_, r) => r === 0 ? 'Criteria' : 'or')]; }
function renderGrid() {
  const labels = rowLabels();
  $('designGrid').style.gridTemplateColumns = `102px repeat(${q.columns.length + 1}, var(--column-width)) 106px`;
  const select = (row, c, options, disabled) => `<select data-prop="${row}" aria-label="${esc(fieldText(c))} ${row}" ${disabled ? 'disabled' : ''}>${options.map(([v, l]) => `<option value="${v}" ${(c[row] || '') === v ? 'selected' : ''}>${l}</option>`).join('')}</select>`;
  const columns = q.columns.map((c, i) => {
    const all = c.field === '*', numeric = c.expression != null || NUMERIC.has(fieldType(c));
    const totals = TOTALS.filter(([v]) => numeric || !NUMBERS_ONLY.has(v));
    return `<div class="grid-column ${selectedColumn === c.id ? 'selected' : ''}" data-column="${esc(c.id)}">
      <div class="grid-cell head" data-row="head" draggable="true" title="Drag to move the column"><span class="column-name" tabindex="0" title="Select the column; Delete removes it">${esc(c.alias || fieldText(c))}</span><div class="column-controls"><button data-move="-1" aria-label="Move ${esc(fieldText(c))} left" ${i === 0 ? 'disabled' : ''}>‹</button><button data-move="1" aria-label="Move ${esc(fieldText(c))} right" ${i === q.columns.length - 1 ? 'disabled' : ''}>›</button><button data-remove aria-label="Remove ${esc(fieldText(c))}">×</button></div></div>
      <div class="grid-cell" data-row="field"><input data-prop="field" value="${esc(fieldText(c))}" aria-label="Field" autocomplete="off" spellcheck="false"></div>
      <div class="grid-cell" data-row="table"><span class="table-value">${esc(c.expression != null ? '' : c.table)}</span></div>
      <div class="grid-cell" data-row="alias"><input data-prop="alias" value="${esc(c.alias)}" aria-label="Alias of ${esc(fieldText(c))}" placeholder="Optional name" autocomplete="off" ${all ? 'disabled' : ''}></div>
      ${q.totals ? `<div class="grid-cell" data-row="total">${select('total', c, totals, all)}</div>` : ''}
      <div class="grid-cell" data-row="sort">${select('sort', c, [['', 'Not sorted'], ['ASC', 'Ascending'], ['DESC', 'Descending']], all)}</div>
      <div class="grid-cell" data-row="show"><input type="checkbox" data-prop="show" aria-label="Show ${esc(fieldText(c))}" ${c.show ? 'checked' : ''}></div>
      ${q.criteria.map((row, r) => `<div class="grid-cell criteria-cell" data-row="c${r}"><input data-criteria="${r}" value="${esc(row[c.id] || '')}" aria-label="${r === 0 ? 'Criteria' : 'or'} for ${esc(fieldText(c))}" placeholder="${all ? 'Add the field separately' : r === 0 ? 'Add a condition…' : 'Or condition…'}" autocomplete="off" spellcheck="false" ${all ? 'disabled' : ''}></div>`).join('')}
    </div>`;
  }).join('');
  const blankColumn = `<div class="grid-column blank"><div class="grid-cell head" data-row="head"></div><div class="grid-cell" data-row="field"><input data-blank aria-label="New field or expression" placeholder="Field or expression" autocomplete="off" spellcheck="false"></div>${labels.slice(3).map(() => '<div class="grid-cell"></div>').join('')}</div>`;
  $('designGrid').innerHTML = `<div class="grid-labels">${labels.map(l => `<div class="grid-label">${l}</div>`).join('')}</div>${columns}${blankColumn}<div class="grid-add"><button id="addFieldButton" title="Pick a source and field">+ Add field</button></div>`;
  markDrift(); mark();
}
/** Field-row text as Access reads it: an optional "Name:" before a field name or an expression. */
function readField(text, current) {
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
function showAddField() {
  if (!q.sources.length) { showAddTables(); return; }
  dialog('Add a field', `<p>Pick a source and one of its fields.</p><div class="form-row"><label>Source<select id="fieldSource">${q.sources.map(s => `<option>${esc(s.alias)}</option>`).join('')}</select></label><label>Field<select id="fieldName"></select></label></div>`,
    '<button class="btn" data-close>Cancel</button><button class="btn primary" id="confirmAddField">Add field</button>');
  const fill = () => { $('fieldName').innerHTML = ['*', ...q.sources.find(s => s.alias === $('fieldSource').value).fields.map(f => f.name)].map(f => `<option>${esc(f)}</option>`).join(''); };
  $('fieldSource').onchange = fill; fill();
  $('confirmAddField').onclick = () => { closeDialog(); addColumn($('fieldSource').value, $('fieldName').value); };
}

// ---- Drift: what changed in the database since the query was saved ----
function driftMessage(d) {
  const table = d.table.join('.');
  if (d.problem === 'TABLE_MISSING') return `The table ${table} no longer exists.`;
  if (d.problem === 'FIELD_MISSING') return `The field ${table}.${d.column} no longer exists.`;
  return `The field ${table}.${d.column} was ${d.savedType} when the query was saved and is now ${d.currentType}.`;
}
function renderDrift() {
  $('driftNotice').hidden = !q.drift.length;
  $('driftNotice').innerHTML = q.drift.length ? `${ico('info')} <span><strong>The database has changed since this query was saved.</strong> ${q.drift.map(d => esc(driftMessage(d))).join(' ')}</span>` : '';
}
function markDrift() {
  for (const d of q.drift) {
    for (const s of q.sources.filter(s => s.table.join('.') === d.table.join('.'))) {
      const card = cardFor(s.alias);
      if (card && d.problem === 'TABLE_MISSING') { card.classList.add('drift'); card.title = driftMessage(d); }
      for (const c of q.columns.filter(c => c.table === s.alias && (d.problem === 'TABLE_MISSING' || c.field === d.column))) {
        const el = document.querySelector(`.grid-column[data-column="${CSS.escape(c.id)}"]`);
        if (el) { el.classList.add('drift'); el.title = driftMessage(d); }
      }
    }
  }
}

// ---- SQL view ----
let editingSql = false, applyingSql = false;
function openSqlEditor() {
  if (editingSql) return;
  editingSql = true;
  $('sqlEditor').value = q.sqlOnly ? q.sqlOnly.sql : (compiled?.canonicalSql || '');
  $('sqlEditor').dataset.original = $('sqlEditor').value;
  $('sqlCode').hidden = true; $('sqlLines').hidden = true; $('sqlEditor').hidden = false; $('sqlEditor').focus();
}
function closeSqlEditor() { editingSql = false; $('sqlEditor').hidden = true; $('sqlCode').hidden = false; $('sqlLines').hidden = false; }
/** Applies edited SQL: the canvas and grid are rebuilt from it, or the query becomes SQL only. */
async function applySql() {
  const sql = $('sqlEditor').value;
  if (applyingSql) return;
  clearTimeout(liveTimer); liveSeq++; // an explicit apply supersedes the one pending from typing
  if (sql === $('sqlEditor').dataset.original) { closeSqlEditor(); return; }
  applyingSql = true;
  try {
    const r = await api('POST', connectionPath('sql:parse'), {sql});
    if (!r.ok && !r.data?.design) {
      diagnostics = r.data?.diagnostics || [{element: 'sql', message: messageOf(r)}]; mark(); return;
    }
    closeSqlEditor();
    if (r.data.representable) await fromDesign(r.data.design); else { q.sqlOnly = {sql, reason: r.data.reason}; }
    changed();
  } finally { applyingSql = false; }
}
/**
 * Typing in the SQL editor fills the design: after a pause, SQL the designer can show rebuilds the canvas
 * and grid while the editor keeps the focus; SQL it cannot read is reported and the design is left as it
 * was. SQL it cannot show becomes SQL only when applied (Ctrl+Enter or leaving the editor), not while typing.
 */
let liveTimer = null, liveSeq = 0;
async function liveSql() {
  const sql = $('sqlEditor').value, seq = ++liveSeq;
  if (!editingSql || applyingSql || !sql.trim()) return;
  const r = await api('POST', connectionPath('sql:parse'), {sql});
  const current = () => seq === liveSeq && editingSql && !applyingSql && $('sqlEditor').value === sql;
  if (!current()) return;
  if (r.ok && r.data.representable) {
    await serial(() => fromDesign(r.data.design));
    if (!current()) return;
    $('sqlEditor').dataset.original = sql;
    changed();
  } else {
    diagnostics = r.ok ? [{element: 'sql', message: `${r.data.reason} Press Ctrl+Enter to keep the query as SQL only.`}]
      : (r.data?.diagnostics || [{element: 'sql', message: messageOf(r)}]);
    mark();
  }
}
/** Replaces the canvas and grid with a design from the server; cards keep their places where they can. */
async function fromDesign(design) {
  const places = new Map(q.sources.map(s => [s.alias, s]));
  const sources = [];
  for (const s of design.sources) {
    const fields = await fieldsOf(s.table), old = places.get(s.alias);
    q.sources = sources;
    sources.push(sourceOf(s, fields, old ? {x: old.x, y: old.y} : null));
  }
  q.sources = sources;
  q.joins = design.joins.map(j => ({type: j.type, left: j.left, right: j.right}));
  const ids = new Map();
  q.columns = design.columns.map(c => { const id = columnId(); ids.set(c.id, id); return {id, table: c.table, field: c.field, expression: c.expression, alias: c.alias || '', total: c.total || 'GROUP_BY', sort: c.sort || '', show: c.show !== false}; });
  q.criteria = (design.criteria || []).map(row => Object.fromEntries(Object.entries(row).map(([k, v]) => [ids.get(k), v])));
  while (q.criteria.length < 2) q.criteria.push({});
  q.totals = !!design.totals; q.uniqueValues = !!design.uniqueValues; q.topValues = design.topValues ?? null; q.outputAllFields = !!design.outputAllFields;
  q.sqlOnly = null;
}
function currentSql() { return q.sqlOnly ? q.sqlOnly.sql : compiled?.targetSql; }
async function copySql() {
  await compileNow();
  const sql = currentSql();
  if (!sql) { toast('There is no SQL yet: add fields, or fix the marked problems.'); return; }
  try { await navigator.clipboard.writeText(sql); toast('SQL copied to the clipboard.'); } catch { toast('The clipboard is not available here. Use Export to download the SQL.'); }
}
async function exportSql() {
  await compileNow();
  const sql = currentSql();
  if (!sql) { toast('There is no SQL yet: add fields, or fix the marked problems.'); return; }
  const a = document.createElement('a'), url = URL.createObjectURL(new Blob([sql + '\n'], {type: 'application/sql'}));
  a.href = url; a.download = (q.name.replace(/[^A-Za-z0-9_-]+/g, '-').replace(/^-|-$/g, '') || 'query') + '.sql'; a.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

// ---- Running a preview ----
function setTab(tab) {
  for (const name of ['sql', 'results']) { $(name + 'Tab').classList.toggle('active', name === tab); $(name + 'Tab').setAttribute('aria-selected', String(name === tab)); $(name + 'View').hidden = name !== tab; }
}
function clearResults(status) {
  $('resultCount').textContent = '—'; $('resultLimit').textContent = 'Preview limit: 100 rows';
  $('queryStatus').innerHTML = ico(status === 'Ready to run' ? 'check' : 'info') + ' ' + esc(status);
  $('resultsView').innerHTML = `<div class="empty-state">${ico('play')}<strong>${status === 'Ready to run' ? 'Your results will appear here' : 'Ready for a fresh look'}</strong><span>Run the query to preview the first 100 rows.</span></div>`;
}
function showRunError(message) {
  $('resultCount').textContent = '!';
  $('resultsView').innerHTML = `<div class="empty-state error-state">${ico('info')}<strong>Check your query</strong><span>${esc(message)}</span></div>`;
  $('queryStatus').innerHTML = ico('info') + ' Query needs attention'; setTab('results');
}
async function run() {
  if (running) { await api('DELETE', `api/runs/${running}`); return; }
  if (editingSql) await applySql();
  await compileNow();
  const sql = q.sqlOnly ? q.sqlOnly.sql : compiled?.canonicalSql;
  if (diagnostics.length) { showRunError(diagnostics.map(d => d.message).join(' ')); return; }
  if (!sql) { showRunError('Add fields to the grid first.'); return; }
  const params = q.sqlOnly ? [] : compiled.parameters || [];
  const values = params.length ? await askParameters(params) : {};
  if (values) await execute(sql, values);
}
function askParameters(params) {
  return new Promise(resolve => {
    dialog('Enter Parameter Values', `<p>The query asks for ${params.length === 1 ? 'a value' : 'these values'}.</p>${params.map(p => `<label class="param-row"><span>${esc(p.name)} <small>${esc(p.type)}</small></span><input data-param="${esc(p.name)}" value="${esc(parameterValues[p.name] ?? '')}" autocomplete="off"></label>`).join('')}`,
      '<button class="btn" data-close>Cancel</button><button class="btn run" id="confirmParameters">Run</button>');
    let done = false;
    const finish = v => { if (!done) { done = true; resolve(v); } };
    $('dialog').addEventListener('close', () => finish(null), {once: true});
    $('confirmParameters').onclick = () => {
      const values = {};
      for (const el of document.querySelectorAll('#dialog [data-param]')) { values[el.dataset.param] = el.value; parameterValues[el.dataset.param] = el.value; }
      sessionStorage.setItem('qs.parameters', JSON.stringify(parameterValues));
      finish(values); closeDialog();
    };
    document.querySelector('#dialog [data-param]')?.focus();
  });
}
async function execute(sql, values) {
  const runId = uuid();
  running = runId; $('runLabel').textContent = 'Cancel'; $('queryStatus').innerHTML = ico('info') + ' Running…';
  const r = await api('POST', connectionPath('runs'), {runId, sql, maxRows: 100, parameterValues: values});
  running = null; $('runLabel').textContent = 'Run query';
  if (!r.ok) { showRunError(messageOf(r)); return; }
  result = r.data;
  const numeric = result.columns.map(c => NUMERIC.has(c.type));
  $('resultCount').textContent = result.rows.length + (result.truncated ? '+' : '');
  $('resultsView').innerHTML = result.rows.length
    ? `<table class="result-table"><thead><tr><th class="row-index" scope="col">#</th>${result.columns.map((c, i) => `<th class="${numeric[i] ? 'num' : ''}" scope="col" data-name="${esc(c.name)}">${esc(c.name)}<span class="col-resize" role="separator" aria-orientation="vertical" tabindex="0" aria-label="Resize the column ${esc(c.name)}" aria-valuemin="40" aria-valuemax="2000"></span></th>`).join('')}</tr></thead><tbody>${result.rows.map((row, n) => `<tr><td class="row-index">${n + 1}</td>${row.map((v, i) => `<td class="${numeric[i] ? 'num' : ''}">${v == null ? '<span class="null-value">NULL</span>' : esc(v)}</td>`).join('')}</tr>`).join('')}</tbody></table>`
    : `<div class="empty-state">${ico('search')}<strong>No matching rows</strong><span>Try changing the criteria or a join.</span></div>`;
  keepColumnWidths();
  $('queryStatus').innerHTML = ico('check') + ` ${result.rows.length}${result.truncated ? '+' : ''} row${result.rows.length === 1 ? '' : 's'} · ${result.durationMs} ms`;
  $('resultLimit').textContent = result.truncated ? 'Showing the first 100 rows; there are more.' : 'Preview limit: 100 rows';
  setTab('results');
}

/**
 * Result columns are resized at their header's right edge, by dragging or with the arrow keys (10 px a
 * step). The first resize fixes every column at its current width, so the others stay where they are.
 * Widths are kept by column name until the page is reloaded, so running again keeps them.
 */
const resultWidths = new Map();
function resultTable() { return $('resultsView').querySelector('.result-table'); }
function fixColumns(table) {
  if (table.classList.contains('sized')) return;
  const ths = [...table.querySelectorAll('thead th')], widths = ths.map(th => th.offsetWidth);
  ths.forEach((th, i) => { th.style.width = widths[i] + 'px'; });
  table.classList.add('sized'); table.style.width = widths.reduce((a, b) => a + b, 0) + 'px';
}
function setColumnWidth(th, width) {
  const table = th.closest('table'); fixColumns(table);
  const w = Math.round(Math.min(2000, Math.max(40, width)));
  th.style.width = w + 'px';
  table.style.width = [...table.querySelectorAll('thead th')].reduce((sum, h) => sum + parseFloat(h.style.width), 0) + 'px';
  th.querySelector('.col-resize').setAttribute('aria-valuenow', String(w));
  resultWidths.set(th.dataset.name, w);
}
function keepColumnWidths() {
  const table = resultTable(); if (!table) return;
  const kept = [...table.querySelectorAll('thead th[data-name]')].filter(th => resultWidths.has(th.dataset.name));
  if (kept.length) { fixColumns(table); kept.forEach(th => setColumnWidth(th, resultWidths.get(th.dataset.name))); }
}
let columnDrag = null;
$('resultsView').addEventListener('pointerdown', e => {
  const handle = e.target.closest('.col-resize'); if (!handle || e.button !== 0) return;
  e.preventDefault(); handle.setPointerCapture(e.pointerId); handle.classList.add('dragging');
  columnDrag = {handle, th: handle.parentElement, x: e.clientX, w: handle.parentElement.offsetWidth};
});
$('resultsView').addEventListener('pointermove', e => { if (columnDrag) setColumnWidth(columnDrag.th, columnDrag.w + e.clientX - columnDrag.x); });
function endColumnDrag() { if (!columnDrag) return; columnDrag.handle.classList.remove('dragging'); columnDrag = null; }
$('resultsView').addEventListener('pointerup', endColumnDrag); $('resultsView').addEventListener('pointercancel', endColumnDrag);
$('resultsView').addEventListener('keydown', e => {
  const handle = e.target.closest('.col-resize'); if (!handle || (e.key !== 'ArrowLeft' && e.key !== 'ArrowRight')) return;
  e.preventDefault(); setColumnWidth(handle.parentElement, handle.parentElement.offsetWidth + (e.key === 'ArrowRight' ? 10 : -10));
});

// ---- Saving and opening ----
function layout() { return {sources: Object.fromEntries(q.sources.map(s => [s.alias, {x: s.x, y: s.y}]))}; }
async function savableSql() {
  if (editingSql) await applySql();
  await compileNow();
  if (q.sqlOnly) return q.sqlOnly.sql;
  if (diagnostics.length || !compiled) { toast(diagnostics.length ? 'Fix the marked problems before saving.' : 'Add fields to the grid before saving.'); return null; }
  return compiled.canonicalSql;
}
async function save(then) {
  const sql = await savableSql(); if (sql == null) return false;
  if (!q.id) return askName(sql, then);
  const r = await api('PUT', `api/queries/${q.id}`, {name: q.name, connectionId: conn.id, sql, layout: layout(), baseVersion: q.version, description: q.description});
  if (r.status === 409) { conflict(sql, r.data.current, then); return false; }
  if (!r.ok) { toast(messageOf(r)); return false; }
  q.version = r.data.version; dirty = false; await loadSaved(); toast(`Saved version ${q.version}.`); then?.(); return true;
}
function askName(sql, then) {
  dialog('Save As', '<label class="prop">Query name<input id="saveName" autocomplete="off"></label>', '<button class="btn" data-close>Cancel</button><button class="btn primary" id="confirmSave">Save</button>');
  $('saveName').value = q.name === 'Untitled query' ? '' : q.name; $('saveName').focus();
  $('saveName').onkeydown = e => { if (e.key === 'Enter') { e.preventDefault(); $('confirmSave').click(); } };
  $('confirmSave').onclick = async () => {
    const name = $('saveName').value.trim(); if (!name) { $('saveName').focus(); return; }
    closeDialog(); q.name = name; await create(sql, name, then);
  };
  return false;
}
async function create(sql, name, then) {
  const r = await api('POST', 'api/queries', {name, connectionId: conn.id, sql, layout: layout(), description: q.description});
  if (!r.ok) { toast(messageOf(r)); return; }
  q.id = r.data.id; q.version = r.data.version; q.name = name; dirty = false;
  await loadSaved(); render(); toast(`Saved ${name}.`); then?.();
}
function conflict(sql, current, then) {
  dialog('Someone saved first', `<p>${esc(current.author)} saved a newer version (version ${current.version}) since you opened this query. Nothing has been overwritten.</p>`,
    '<button class="btn" data-close>Cancel</button><button class="btn" id="openNewer">Open newer version</button><button class="btn primary" id="saveCopy">Save as a copy</button>');
  $('openNewer').onclick = () => { closeDialog(); open(current.id); };
  $('saveCopy').onclick = async () => { closeDialog(); q.id = null; await create(sql, q.name + ' (copy)', then); };
}
async function open(id, version) {
  const r = await api('GET', `api/queries/${id}`);
  if (!r.ok) { toast('The saved query could not be opened.'); return; }
  let view = r.data;
  if (version != null && version !== view.version) {
    const all = await api('GET', `api/queries/${id}/versions`);
    view = {...all.data.find(v => v.version === version), version: r.data.version, drift: r.data.drift};
  }
  const query = {...blank(), id: view.id, version: view.version, name: view.name, description: view.description || '', drift: view.drift || []};
  const parsed = await api('POST', connectionPath('sql:parse'), {sql: view.sql});
  q = query;
  if (parsed.data?.design) await fromDesign(parsed.data.design); else q.sqlOnly = {sql: view.sql, reason: parsed.data?.reason || messageOf(parsed)};
  for (const s of q.sources) { const p = view.layout?.sources?.[s.alias]; if (p) { s.x = p.x; s.y = p.y; } }
  load(q);
  if (version != null) { dirty = true; toast(`Version ${version} is open. Save to restore it as the newest version.`); }
}
async function history() {
  if (!q.id) return;
  const r = await api('GET', `api/queries/${q.id}/versions`);
  if (!r.ok) { toast(messageOf(r)); return; }
  dialog('History', `<div class="add-list">${r.data.map(v => `<button class="version" data-version="${v.version}"><span><strong>Version ${v.version}</strong><small>${esc(v.author)} · ${esc(new Date(v.savedAt).toLocaleString())}</small></span></button>`).join('')}</div>`, '<button class="btn" data-close>Close</button>');
  $('dialogBody').onclick = e => { const b = e.target.closest('[data-version]'); if (b) { closeDialog(); confirmUnsaved(() => open(q.id, Number(b.dataset.version))); } };
}
/** Runs `action` once unsaved changes are dealt with: the prototype's three choices. */
function confirmUnsaved(action) {
  if (!dirty) { action(); return; }
  dialog('Unsaved changes', '<p>This query has unsaved changes. Save them first, or discard them?</p>',
    '<button class="btn" data-close>Cancel</button><button class="btn" id="discardContinue">Discard &amp; continue</button><button class="btn primary" id="saveContinue">Save &amp; continue</button>');
  $('discardContinue').onclick = () => { closeDialog(); dirty = false; action(); };
  $('saveContinue').onclick = () => { closeDialog(); save(action); };
}
function newQuery() { load(blank()); showAddTables(); }

// ---- Dialogs ----
function dialog(title, body, foot) {
  $('dialogTitle').textContent = title; $('dialogBody').innerHTML = body; $('dialogBody').onclick = null;
  $('dialogFoot').innerHTML = foot || '<button class="btn primary" data-close>OK</button>';
  if (!$('dialog').open) $('dialog').showModal();
}
function closeDialog() { if ($('dialog').open) $('dialog').close(); }
let pickTab = 'tables';
function showAddTables() { $('pickSearch').value = ''; renderPicks(); if (!$('addTables').open) $('addTables').showModal(); }
function renderPicks() {
  document.querySelectorAll('[data-pick-tab]').forEach(t => t.setAttribute('aria-selected', String(t.dataset.pickTab === pickTab)));
  const search = $('pickSearch').value.toLowerCase();
  const tables = pickTab === 'queries' ? [] : catalog.tables.filter(t => tableMatches(t, search));
  const queries = pickTab === 'tables' ? [] : saved.filter(s => s.name.toLowerCase().includes(search) && s.id !== q.id);
  $('pickList').innerHTML = tables.map(t => `<label class="pick">${ico('table')}<input type="checkbox" data-pick="${esc(t.name)}"${schemaAttribute(t, 'data-pick-schema')}><span>${tableLabel(t)}</span><small>${t.type === 'VIEW' ? 'view' : ''}</small></label>`).join('')
    + queries.map(s => `<label class="pick">${ico('query')}<input type="checkbox" data-pick-query="${esc(s.id)}"><span>${esc(s.name)}</span><small>query</small></label>`).join('')
    || '<p>Nothing to add here.</p>';
}
async function addPicked() {
  const picks = [...$('pickList').querySelectorAll('input:checked')];
  $('addTables').close();
  for (const p of picks) await addSource(p.dataset.pick ? {table: tableName(p.dataset.pick, p.dataset.pickSchema)} : {query: p.dataset.pickQuery});
}
function showParameters() {
  const params = compiled?.parameters || [];
  dialog('Query Parameters', params.length
    ? `<p>Values are asked for when the query runs. Each type is the one the criteria give the parameter.</p><table class="result-table"><thead><tr><th>Parameter</th><th>Data type</th></tr></thead><tbody>${params.map(p => `<tr><td>:${esc(p.name)}</td><td>${esc(p.type)}</td></tr>`).join('')}</tbody></table>`
    : '<p>This query has no parameters. Write one as <b>:name</b> in a criteria cell, for example <b>&gt;= :MinTotal</b>.</p>');
}
function toggleSheet(show = $('propertySheet').hidden) { $('propertySheet').hidden = !show; if (show) $('propDescription').focus(); }
function help() {
  dialog('Make a query', `<ol class="help-list"><li><strong>Add sources.</strong> Click a table in the sidebar or use Add table. Foreign keys draw their joins.</li><li><strong>Join fields.</strong> Drag a field onto another source's field, Shift-click two fields, or use Join. Double-click a line for Join Properties.</li><li><strong>Fill the grid.</strong> Double-click a field. Criteria on one row must all hold; each "or" row is an alternative. Write a parameter as <b>:name</b>.</li><li><strong>Check the SQL.</strong> The SQL tab shows what Query Studio hands on. Click it to edit the query as standard SQL.</li><li><strong>Preview and save.</strong> Run shows the first 100 rows. Every save keeps a version.</li></ol>`);
}

// ---- Events ----
$('connectionList').addEventListener('click', e => { const b = e.target.closest('[data-connection]'); if (b) useConnection(b.dataset.connection); });
$('changeConnection').onclick = () => confirmUnsaved(() => { conn = null; localStorage.removeItem('qs.connection'); showStart(); });
$('refreshCatalog').onclick = async () => { await loadCatalog(); toast('Catalog read again.'); };
$('tableSearch').addEventListener('input', renderSidebar);
$('catalog').addEventListener('click', e => { const el = e.target.closest('[data-table]'); if (el) addSource({table: tableName(el.dataset.table, el.dataset.schema)}); });
$('catalog').addEventListener('dragstart', e => { const el = e.target.closest('[data-table]'); if (el) e.dataTransfer.setData('application/x-qs-table', JSON.stringify(tableName(el.dataset.table, el.dataset.schema))); });
$('savedQueries').addEventListener('click', e => {
  const row = e.target.closest('[data-query]'); if (!row) return;
  if (e.target.closest('.add-source')) { addSource({query: row.dataset.query}); return; }
  confirmUnsaved(() => open(row.dataset.query));
});
$('cards').addEventListener('click', e => {
  const remove = e.target.closest('.remove-table'); if (remove) { removeSource(remove.closest('[data-alias]').dataset.alias); return; }
  const row = e.target.closest('.table-field');
  if (row && e.shiftKey) {
    const point = {source: row.closest('[data-alias]').dataset.alias, column: row.dataset.field};
    if (joinStart && joinStart.source !== point.source) addJoin(joinStart, point);
    else { joinStart = point; $('cancelJoin').hidden = false; renderCards(); toast('Shift-click a field of another source to join them.'); }
  } else if (row && row.dataset.field !== '*') pick(row.closest('[data-alias]').dataset.alias, [row.dataset.field]);
});
$('canvasViewport').addEventListener('click', e => { if (!e.target.closest('.table-field') && picked) pick(null, []); });
$('cards').addEventListener('dblclick', e => {
  const row = e.target.closest('.table-field');
  if (row) { addColumn(row.closest('[data-alias]').dataset.alias, row.dataset.field); return; }
  const head = e.target.closest('.table-head');
  if (head && !e.target.closest('button')) pickAll(head.closest('[data-alias]').dataset.alias);
});
$('cards').addEventListener('keydown', e => {
  const row = e.target.closest('.table-field');
  if (row && e.key === 'Enter') { e.preventDefault(); const alias = row.closest('[data-alias]').dataset.alias; addColumns(alias, pickedWith(alias, row.dataset.field)); }
  const head = e.target.closest('.table-head');
  if (head && e.target === head && e.key === 'Enter') { e.preventDefault(); pickAll(head.closest('[data-alias]').dataset.alias); }
  if (head && e.target === head && ['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown'].includes(e.key)) {
    e.preventDefault();
    const s = q.sources.find(x => x.alias === head.closest('[data-alias]').dataset.alias);
    s.x = Math.max(0, s.x + (e.key === 'ArrowLeft' ? -10 : e.key === 'ArrowRight' ? 10 : 0));
    s.y = Math.max(0, s.y + (e.key === 'ArrowUp' ? -10 : e.key === 'ArrowDown' ? 10 : 0));
    head.parentElement.style.left = s.x + 'px'; head.parentElement.style.top = s.y + 'px';
    updateCanvasSize(); drawJoins(); mark(); dirty = true;
  }
});
let moving = null;
$('cards').addEventListener('pointerdown', e => {
  const head = e.target.closest('.table-head'); if (!head || e.target.closest('button') || e.button !== 0) return;
  const card = head.parentElement, s = q.sources.find(x => x.alias === card.dataset.alias);
  moving = {card, s, x: e.clientX, y: e.clientY, ox: s.x, oy: s.y}; head.setPointerCapture(e.pointerId); card.style.zIndex = 3;
});
$('cards').addEventListener('pointermove', e => {
  if (!moving) return;
  const m = moving; m.s.x = Math.min(10000, Math.max(0, m.ox + e.clientX - m.x)); m.s.y = Math.min(10000, Math.max(0, m.oy + e.clientY - m.y));
  m.card.style.left = m.s.x + 'px'; m.card.style.top = m.s.y + 'px'; updateCanvasSize(); drawJoins();
});
function endMove() { if (!moving) return; moving.card.style.zIndex = ''; if (moving.s.x !== moving.ox || moving.s.y !== moving.oy) dirty = true; moving = null; mark(); }
$('cards').addEventListener('pointerup', endMove); $('cards').addEventListener('pointercancel', endMove);
$('cards').addEventListener('dragstart', e => {
  const row = e.target.closest('.table-field'); if (!row) return;
  const source = row.closest('[data-alias]').dataset.alias, fields = pickedWith(source, row.dataset.field);
  if (fields.length > 1) e.dataTransfer.setData('application/x-qs-fields', JSON.stringify({source, columns: fields}));
  else e.dataTransfer.setData('application/x-qs-field', JSON.stringify({source, column: row.dataset.field}));
  e.dataTransfer.effectAllowed = 'copyLink';
});
$('canvasViewport').addEventListener('dragover', e => { if ([...e.dataTransfer.types].some(t => t.startsWith('application/x-qs-'))) e.preventDefault(); });
$('canvasViewport').addEventListener('drop', e => {
  e.preventDefault();
  const table = e.dataTransfer.getData('application/x-qs-table');
  if (table) { const rect = $('canvas').getBoundingClientRect(); addSource({table: JSON.parse(table)}, {x: Math.max(0, e.clientX - rect.left - 80), y: Math.max(0, e.clientY - rect.top - 15)}); return; }
  const data = e.dataTransfer.getData('application/x-qs-field'), row = e.target.closest('.table-field');
  if (data && row) { const from = JSON.parse(data); if (from.column !== '*' && row.dataset.field !== '*') addJoin(from, {source: row.closest('[data-alias]').dataset.alias, column: row.dataset.field}); }
});
// A column is moved by dragging its header onto another column; it takes that column's place, as in Access.
$('designGrid').addEventListener('dragstart', e => {
  const head = e.target.closest('.grid-cell.head[draggable]'); if (!head) return;
  e.dataTransfer.setData('application/x-qs-column', head.closest('[data-column]').dataset.column);
  e.dataTransfer.effectAllowed = 'move';
});
const GRID_DROPS = ['application/x-qs-field', 'application/x-qs-fields', 'application/x-qs-column'];
/** Marks where a dragged column would go. */
function dropTarget(target) { document.querySelectorAll('.grid-column.drop-target').forEach(el => el.classList.remove('drop-target')); target?.classList.add('drop-target'); }
$('designGrid').addEventListener('dragover', e => {
  const types = [...e.dataTransfer.types]; if (!types.some(t => GRID_DROPS.includes(t))) return;
  e.preventDefault();
  dropTarget(types.includes('application/x-qs-column') ? e.target.closest('.grid-column') : null);
});
$('designGrid').addEventListener('dragleave', e => { if (!$('designGrid').contains(e.relatedTarget)) dropTarget(null); });
function moveColumn(id, target) {
  const from = q.columns.findIndex(c => c.id === id); if (from < 0) return;
  const to = target?.dataset.column ? q.columns.findIndex(c => c.id === target.dataset.column) : q.columns.length - 1;
  if (to < 0 || to === from) return;
  q.columns.splice(to, 0, ...q.columns.splice(from, 1));
  changed();
}
$('designGrid').addEventListener('drop', e => {
  e.preventDefault(); dropTarget(null);
  const moved = e.dataTransfer.getData('application/x-qs-column');
  if (moved) { moveColumn(moved, e.target.closest('.grid-column')); return; }
  const one = e.dataTransfer.getData('application/x-qs-field'), several = e.dataTransfer.getData('application/x-qs-fields');
  if (one) { const f = JSON.parse(one); addColumn(f.source, f.column); }
  else if (several) { const f = JSON.parse(several); addColumns(f.source, f.columns); }
});
// Selection changes classes in place: redrawing would replace the element under the pointer and lose a double-click.
function markSelection() {
  document.querySelectorAll('#connections .join').forEach(g => g.classList.toggle('selected', Number(g.dataset.join) === selectedJoin));
  document.querySelectorAll('.grid-column[data-column]').forEach(el => el.classList.toggle('selected', el.dataset.column === selectedColumn));
}
$('connections').addEventListener('click', e => { const g = e.target.closest('.join'); if (g) { selectedJoin = Number(g.dataset.join); selectedColumn = null; markSelection(); } });
$('connections').addEventListener('dblclick', e => { const g = e.target.closest('.join'); if (g) showJoinProperties(Number(g.dataset.join)); });
$('connections').addEventListener('keydown', e => { const g = e.target.closest('.join'); if (g && (e.key === 'Enter' || e.key === ' ')) { e.preventDefault(); showJoinProperties(Number(g.dataset.join)); } });
$('cancelJoin').onclick = () => { joinStart = null; $('cancelJoin').hidden = true; renderCards(); };
$('designGrid').addEventListener('click', e => {
  if (e.target.closest('#addFieldButton')) { showAddField(); return; }
  const col = e.target.closest('[data-column]'); if (!col) return;
  const i = q.columns.findIndex(c => c.id === col.dataset.column);
  if (e.target.closest('[data-remove]')) { q.columns.splice(i, 1); changed(); return; }
  const move = e.target.closest('[data-move]');
  if (move) { const j = i + Number(move.dataset.move); [q.columns[i], q.columns[j]] = [q.columns[j], q.columns[i]]; changed(); return; }
  if (e.target.closest('.column-name')) { selectedColumn = q.columns[i].id; selectedJoin = null; markSelection(); }
});
$('designGrid').addEventListener('focusin', e => { const el = e.target.closest('[data-criteria]'); if (el) criteriaRow = Number(el.dataset.criteria); });
$('designGrid').addEventListener('input', e => {
  e.target.parentElement?.querySelector('.cell-fault-layer')?.remove(); // its range is for the text before this edit
  const el = e.target; const col = el.closest('[data-column]'); if (!col) return;
  const c = q.columns.find(x => x.id === col.dataset.column);
  if (el.dataset.criteria != null) { const row = q.criteria[Number(el.dataset.criteria)]; if (el.value) row[c.id] = el.value; else delete row[c.id]; changed(false); }
  else if (el.dataset.prop === 'alias') { c.alias = el.value; changed(false); }
});
$('designGrid').addEventListener('change', e => {
  const el = e.target;
  if (el.dataset.blank != null) { addTyped(el); return; }
  const col = el.closest('[data-column]'); if (!col) return;
  const c = q.columns.find(x => x.id === col.dataset.column);
  if (el.dataset.prop === 'field') { if (el.value.trim()) { const f = readField(el.value, c); Object.assign(c, {table: f.table, field: f.field, expression: f.expression}); if (f.alias) c.alias = f.alias; } changed(); }
  if (el.dataset.prop === 'total') { c.total = el.value; if (c.total === 'WHERE') c.show = false; changed(); }
  if (el.dataset.prop === 'sort') { c.sort = el.value; changed(false); }
  if (el.dataset.prop === 'show') {
    if (el.checked && q.totals && c.total === 'WHERE') { el.checked = false; toast(WHERE_SHOWN); return; }
    c.show = el.checked; changed(false);
  }
});
$('designGrid').addEventListener('keydown', e => { if (e.key === 'Enter' && e.target.dataset.blank != null) { e.preventDefault(); addTyped(e.target); } });
/**
 * Adds the column typed into the blank column. The input is emptied first: redrawing the grid removes
 * it while focused, which fires its change event, and that must not add the column a second time.
 */
function addTyped(input) {
  const text = input.value;
  input.value = '';
  if (!text.trim()) return;
  const f = readField(text);
  q.columns.push({id: columnId(), table: f.table, field: f.field, expression: f.expression, alias: f.alias || '', total: 'GROUP_BY', sort: '', show: true});
  changed();
  requestAnimationFrame(() => document.querySelector('.grid-column.blank input')?.focus());
}
/**
 * Access's Zoom box (Shift+F2): the cell's text in a large box for long expressions. OK puts it back as
 * if typed, so the cell updates the design as usual; Cancel leaves the cell. Either way the cell has focus again.
 */
function zoomable(el) { return !!el.matches?.('#designGrid input:not([type=checkbox]):not(:disabled)'); }
function zoom(input) {
  const column = input.closest('[data-column]')?.dataset.column, row = input.closest('[data-row]').dataset.row;
  const cell = () => column ? document.querySelector(`.grid-column[data-column="${CSS.escape(column)}"] [data-row="${row}"] input`) : document.querySelector('.grid-column.blank input');
  dialog('Zoom', `<label class="prop">${esc(input.getAttribute('aria-label'))}<textarea id="zoomText" rows="6" spellcheck="false"></textarea></label>`,
    '<button class="btn" data-close>Cancel</button><button class="btn primary" id="zoomOk">OK</button>');
  $('zoomText').value = input.value; $('zoomText').focus();
  $('dialog').addEventListener('close', () => cell()?.focus(), {once: true});
  const ok = () => {
    const text = $('zoomText').value.replace(/\s*\n\s*/g, ' '); // a cell holds one line
    closeDialog();
    const el = cell(); if (!el || el.value === text) return;
    el.value = text;
    el.dispatchEvent(new Event('input', {bubbles: true})); el.dispatchEvent(new Event('change', {bubbles: true}));
    cell()?.focus();
  };
  $('zoomOk').onclick = ok;
  $('zoomText').onkeydown = e => { if (e.key === 'Enter') { e.preventDefault(); ok(); } };
}
/**
 * F6 moves to the next pane, Shift+F6 to the previous one: the canvas, the grid and the output panel, as
 * Access's F6 moves between its panes. Each pane gets back the element that last had focus in it.
 */
const PANES = [['canvasSection', () => document.querySelector('#cards .table-head') || $('canvasViewport')],
  ['gridSection', () => document.querySelector('#designGrid [data-row="field"] input')],
  ['outputPanel', () => document.querySelector('#outputPanel .tab.active')]];
const paneFocus = new Map();
document.addEventListener('focusin', e => { const pane = PANES.find(([id]) => $(id).contains(e.target)); if (pane) paneFocus.set(pane[0], e.target); });
function nextPane(step) {
  const shown = PANES.filter(([id]) => !$(id).hidden);
  const at = shown.findIndex(([id]) => $(id).contains(document.activeElement));
  const [id, first] = shown[at < 0 ? (step > 0 ? 0 : shown.length - 1) : (at + step + shown.length) % shown.length];
  const last = paneFocus.get(id);
  (last?.isConnected && $(id).contains(last) && last.checkVisibility() && !last.disabled ? last : first())?.focus();
}
/**
 * Each panel has a bar beneath it: dragging the bar, or the arrow keys on it (10 px a step), changes the
 * panel's height. Sizes are kept in this browser for the next visit; they are a preference, not part of a query.
 */
const panelSizes = JSON.parse(localStorage.getItem('qs.panelSizes') || '{}');
const resized = bar => bar.dataset.resize.split(' ').map($);
function panelHeight(bar) { return resized(bar).find(el => !el.hidden).offsetHeight; }
function setPanelHeight(bar, height) {
  const h = Math.round(Math.min(Number(bar.getAttribute('aria-valuemax')), Math.max(Number(bar.getAttribute('aria-valuemin')), height)));
  for (const el of resized(bar)) Object.assign(el.style, {height: h + 'px', minHeight: '0', maxHeight: 'none', flex: 'none'}); // a flex item ignores its height otherwise
  bar.setAttribute('aria-valuenow', String(h));
  panelSizes[bar.dataset.resize] = h;
}
function keepPanelSizes() { localStorage.setItem('qs.panelSizes', JSON.stringify(panelSizes)); }
let resizing = null;
for (const bar of document.querySelectorAll('.splitter')) {
  if (panelSizes[bar.dataset.resize]) setPanelHeight(bar, panelSizes[bar.dataset.resize]); else bar.setAttribute('aria-valuenow', String(panelHeight(bar)));
  bar.addEventListener('pointerdown', e => { if (e.button !== 0) return; e.preventDefault(); bar.setPointerCapture(e.pointerId); bar.classList.add('dragging'); resizing = {bar, y: e.clientY, h: panelHeight(bar)}; });
  bar.addEventListener('pointermove', e => { if (resizing?.bar === bar) setPanelHeight(bar, resizing.h + e.clientY - resizing.y); });
  const end = () => { if (resizing?.bar !== bar) return; resizing = null; bar.classList.remove('dragging'); keepPanelSizes(); };
  bar.addEventListener('pointerup', end); bar.addEventListener('pointercancel', end);
  bar.addEventListener('keydown', e => {
    if (e.key !== 'ArrowUp' && e.key !== 'ArrowDown') return;
    e.preventDefault(); setPanelHeight(bar, panelHeight(bar) + (e.key === 'ArrowDown' ? 10 : -10)); keepPanelSizes();
  });
}
$('insertRow').onclick = () => { q.criteria.splice(criteriaRow, 0, {}); changed(); };
$('deleteRow').onclick = () => { if (q.criteria.length > 2) q.criteria.splice(criteriaRow, 1); else q.criteria[criteriaRow] = {}; criteriaRow = Math.min(criteriaRow, q.criteria.length - 1); changed(); };
$('toggleTotals').onclick = () => { q.totals = !q.totals; if (q.totals) q.columns.forEach(c => { c.total = 'GROUP_BY'; }); changed(); };
$('toggleUnique').onclick = () => { q.uniqueValues = !q.uniqueValues; changed(false); };
$('topValues').onchange = () => { q.topValues = $('topValues').value ? Number($('topValues').value) : null; changed(false); };
$('propTopValues').onchange = () => { const n = parseInt($('propTopValues').value, 10); q.topValues = n > 0 ? n : null; changed(false); };
$('propUnique').onchange = () => { q.uniqueValues = $('propUnique').checked; changed(false); };
$('propOutputAll').onchange = () => { q.outputAllFields = $('propOutputAll').checked; changed(false); };
$('propDescription').oninput = () => { q.description = $('propDescription').value; dirty = true; };
$('propertiesButton').onclick = () => toggleSheet(); $('closeSheet').onclick = () => toggleSheet(false);
$('parametersButton').onclick = async () => { await compileNow(); showParameters(); };
$('addTable').onclick = showAddTables; $('addJoin').onclick = showNewJoin;
$('resetLayout').onclick = () => { q.sources.forEach((s, i) => { s.x = 40 + (i % 3) * 300; s.y = 30 + Math.floor(i / 3) * 250; }); dirty = true; renderCards(); };
$('runQuery').onclick = run;
$('saveQuery').onclick = () => save();
$('newQuery').onclick = () => confirmUnsaved(newQuery);
$('historyButton').onclick = history;
$('sqlTab').onclick = () => setTab('sql'); $('resultsTab').onclick = () => setTab('results');
$('sqlCode').addEventListener('click', openSqlEditor);
$('sqlCode').addEventListener('keydown', e => { if (e.key === 'Enter') { e.preventDefault(); openSqlEditor(); } });
$('sqlEditor').addEventListener('keydown', e => {
  if ((e.ctrlKey || e.metaKey) && e.key === 'Enter') { e.preventDefault(); e.stopPropagation(); applySql(); }
  if (e.key === 'Escape') { e.preventDefault(); closeSqlEditor(); }
});
$('sqlEditor').addEventListener('input', () => { clearTimeout(liveTimer); liveTimer = setTimeout(liveSql, 400); });
$('sqlEditor').addEventListener('blur', () => { if (editingSql) applySql(); });
$('copySql').onclick = copySql; $('exportSql').onclick = exportSql;
$('helpButton').onclick = help; $('canvasHelp').onclick = help;
$('queryName').addEventListener('input', () => { q.name = $('queryName').textContent.trim().slice(0, 200) || 'Untitled query'; dirty = true; });
$('queryName').addEventListener('blur', () => { $('queryName').textContent = q.name; });
$('queryName').addEventListener('keydown', e => { if (e.key === 'Enter') { e.preventDefault(); e.target.blur(); } });
for (const d of [$('dialog'), $('addTables')]) d.addEventListener('click', e => { if (e.target.closest('[data-close]')) d.close(); });
document.querySelectorAll('[data-pick-tab]').forEach(t => t.onclick = () => { pickTab = t.dataset.pickTab; renderPicks(); });
$('pickSearch').addEventListener('input', renderPicks);
$('addPicked').onclick = addPicked;
document.addEventListener('keydown', e => {
  if (!conn) return;
  const typing = e.target.closest?.('input, textarea, select, [contenteditable]');
  const modal = $('dialog').open || $('addTables').open;
  if ((e.ctrlKey || e.metaKey) && e.key === 'Enter' && !modal) { e.preventDefault(); run(); }
  else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 's' && !modal) { e.preventDefault(); save(); }
  else if (e.key === 'F4') { e.preventDefault(); toggleSheet(); }
  else if (e.key === 'F2' && e.shiftKey && !modal && zoomable(e.target)) { e.preventDefault(); zoom(e.target); }
  else if (e.key === 'F6' && !modal) { e.preventDefault(); nextPane(e.shiftKey ? -1 : 1); }
  else if (e.key === 'Escape' && joinStart) { joinStart = null; $('cancelJoin').hidden = true; renderCards(); }
  else if (e.key === 'Escape' && picked && !modal) pick(null, []);
  else if (e.key === 'Delete' && !typing && !modal) {
    if (selectedJoin != null) { q.joins.splice(selectedJoin, 1); selectedJoin = null; changed(); }
    else if (selectedColumn) { q.columns = q.columns.filter(c => c.id !== selectedColumn); selectedColumn = null; changed(); }
  }
});
window.addEventListener('beforeunload', e => { if (dirty) { e.preventDefault(); e.returnValue = ''; } });
window.addEventListener('resize', () => { if (conn) { updateCanvasSize(); drawJoins(); mark(); } });
bootstrap();
