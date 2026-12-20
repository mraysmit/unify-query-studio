// Query Studio designer. The server owns the catalog, the design-to-SQL mapping, validation and
// running; this page only edits a design and shows what the server answers. No framework, no build.
import {esc, colorSql, driftMessage, formatKind, FORMATS, overtypeEnd, sqlOfFile, queryNameOfFile} from './text.js';
import * as Design from './design.js';
import {createServer, messageOf} from './api.js';
import {ico, isSample, connectionsHtml, catalogHtml, savedQueriesHtml, cardsHtml, gridHtml, gridTemplate, resultsHtml, picksHtml} from './view.js';
import {installDemo} from './demo.js';
import * as Projects from './project.js';
// Temporary adapter for the actions still awaiting extraction in M06-M13.
export function mountDesigner(session) {
const controller = new globalThis.AbortController();
const {signal} = controller;
const initial = document.body.cloneNode(true);
const listen = (target, event, handler, capture = false) =>
  target.addEventListener(event, handler, {capture, signal});
const $ = id => document.getElementById(id);
const uuid = () => globalThis.crypto?.randomUUID?.() || 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, c => { const r = Math.random() * 16 | 0; return (c === 'x' ? r : (r & 3 | 8)).toString(16); });

let demoSession = null;
let connections = [], conn = null, catalog = {tables: []}, saved = [];
let q = Design.blank(), dirty = false, compiled = null, diagnostics = [], revision = 0, compileTimer = null, compiling = Promise.resolve();
let result = null, running = null, selectedJoin = null, selectedColumn = null, selectedSource = null, picked = null, criteriaRow = 0, tableNames = true;
const parameterValues = JSON.parse(sessionStorage.getItem('qs.parameters') || '{}');

function toast(message) { $('toast').textContent = message; $('toast').classList.add('visible'); }
// A message stays until the next key or click, as Access's message boxes stay until answered (K11). Heard first,
// in the capture phase, so the key or click that brings a new message takes away the one before.
for (const type of ['keydown', 'pointerdown']) listen(document, type, () => $('toast').classList.remove('visible'), true);

// ---- Talking to the server ----
function serverFor(workspace) {
  return createServer((path, options) => {
    if (workspace) options.headers['X-Query-Studio-Project'] = workspace;
    if (reconnect && options.method === 'POST' && path.startsWith('api/personal/')) {
      options.headers['X-Query-Studio-Reconnect'] = reconnect.id;
    }
    return fetch(path, options);
  }, {unreachable: () => toast('The server could not be reached, or your session has ended. Reload the page to sign in again.')});
}
let project = null, server = serverFor(null), reconnect = null;

// ---- Connections ----
const databaseChoice = $('connectionType');
let canAdd = false;
let recentKey = null;
const RECENT_LIMIT = 10;

// Store only IDs. Read on each visit so both designers see updates from other tabs.
function recentFiles() {
  if (!recentKey || demoSession) return null;
  let ids;
  try { ids = JSON.parse(localStorage.getItem(recentKey)); } catch { return []; }
  if (!Array.isArray(ids)) return [];
  const visible = new Set(connections.filter(c => !isSample(c)).map(c => c.id));
  return [...new Set(ids)].filter(id => visible.has(id)).slice(0, RECENT_LIMIT);
}
function rememberFile(id) {
  const recent = recentFiles();
  if (recent) localStorage.setItem(recentKey, JSON.stringify([id, ...recent.filter(old => old !== id)].slice(0, RECENT_LIMIT)));
}
function databaseList(current) {
  return connectionsHtml(connections, current, databaseChoice.length > 0, recentFiles());
}
async function bootstrap() {
  const [r, policy] = await Promise.all([server.connections(), server.personal()]);
  if (signal.aborted) return;
  canAdd = policy.ok && policy.data.enabled;
  if (policy.ok && policy.data.historyScope) recentKey = 'qs.recent.' + policy.data.historyScope;
  connections = r.ok ? r.data : [];
  if (!canAdd) databaseChoice.replaceChildren();
  const samples = connections.filter(isSample);
  if (samples.length) {
    const group = document.createElement('optgroup');
    group.label = 'Demo databases';
    for (const c of samples) group.append(new Option(c.name + ' (' + c.dialect + ')', c.id));
    databaseChoice.append(group);
  }
  for (const button of document.querySelectorAll('[data-new-connection]')) button.hidden = !databaseChoice.length;
  // A cancelled automatic reopen should immediately reveal the chooser, even if the server is still busy.
  showStart();
  const last = localStorage.getItem('qs.connection');
  if (last && connections.some(c => c.id === last)) await useConnection(last, {automatic: true});
}
function showStart() {
  document.querySelector('.app').inert = true;
  $('projectStart').hidden = !!project;
  $('cancelProject').hidden = !project;
  $('startProjectName').textContent = project ? project.name + '.qstudio' : 'Get started';
  $('databaseHint').textContent = project ? 'Choose the first database for your project.' : 'Or open a database without a project.';
  showRecentProjects();
  $('connectionList').innerHTML = databaseList(null);
  $('startCard').hidden = false;
}
// Personal targets use the same catalog, design, run and save paths as configured databases.
const connectionForm = $('connectionForm');
const connectionDialog = $('newConnection');
function selectedSample() {
  return connections.find(c => isSample(c) && c.id === databaseChoice.value);
}
function connectionType() {
  const sample = !!selectedSample();
  $('sqliteSettings').hidden = $('connectionFile').disabled = databaseChoice.value !== 'sqlite';
  $('postgresSettings').hidden = $('postgresSettings').disabled = databaseChoice.value !== 'postgresql';
  $('connectionName').parentElement.hidden = $('connectionName').disabled = $('personalNote').hidden = sample;
  $('connectDatabase').textContent = sample ? 'Open' : 'Connect and open';
  $('connectDatabase').disabled = !sample && !!demoSession;
  $('connectionPassword').value = '';
  $('connectionError').textContent = '';
}
databaseChoice.onchange = connectionType;
$('connectionFile').onchange = () => {
  $('connectionName').value = $('connectionFile').files[0].name.replace(/\.[^.]+$/, '').slice(0, 100);
};
for (const button of document.querySelectorAll('[data-new-connection]')) {
  button.onclick = () => {
    connectionForm.reset();
    connectionType();
    connectionDialog.showModal();
  };
}
$('cancelConnection').onclick = () => connectionDialog.close();
connectionDialog.onclose = () => {
  connectionForm.reset();
  databaseChoice.disabled = false;
  $('newConnectionTitle').textContent = 'Open database';
  if (reconnect) { reconnect.resolve(null); reconnect = null; }
};
connectionDialog.oncancel = event => { if ($('connectionFields').disabled) event.preventDefault(); };

// Keep each request below the server's normal 256 KiB limit. Only the selected file's bytes leave the browser.
async function sendFile(name, file) {
  if (!file.size || file.size > 64 * 1024 * 1024) return {ok: false, data: {message: 'Choose a SQLite database up to 64 MiB.'}};
  const upload = uuid(), chunk = 192 * 1024;
  for (let offset = 0; offset < file.size; offset += chunk) {
    $('connectionProgress').textContent = 'Uploading SQLite file… ' + Math.floor(100 * offset / file.size) + '%';
    const response = await server.sqlite(name, upload, offset, file.size, file.slice(offset, offset + chunk));
    if (response.status !== 202) return response;
  }
}
connectionForm.onsubmit = async event => {
  event.preventDefault();
  const sample = selectedSample();
  if (sample) {
    connectionDialog.close();
    closeBackstage();
    if (!conn) return useConnection(sample.id);
    if (sample.id !== conn.id) confirmUnsaved(() => useConnection(sample.id));
    return;
  }
  // The walkthrough can only open the authorised samples, never submit personal data.
  if (!canAdd || demoSession) return;
  $('connectionFields').disabled = $('connectDatabase').disabled = $('cancelConnection').disabled = true;
  $('connectionProgress').textContent = 'Checking the connection…';
  $('connectionError').textContent = '';
  const name = $('connectionName').value.trim();
  const request = $('connectionType').value === 'sqlite' ? sendFile(name, $('connectionFile').files[0])
    : server.postgres({name, host: $('connectionHost').value.trim(), port: Number($('connectionPort').value),
      database: $('connectionDatabase').value.trim(), username: $('connectionUser').value.trim(), password: $('connectionPassword').value});
  $('connectionPassword').value = '';
  const response = await request;
  $('connectionFields').disabled = $('connectDatabase').disabled = $('cancelConnection').disabled = false;
  $('connectionProgress').textContent = '';
  if (!response.ok) {
    $('connectionError').textContent = messageOf(response);
    return;
  }
  const added = response.data;
  connections = connections.filter(c => c.id !== added.id).concat(added);
  if (reconnect) {
    const resume = reconnect.resolve;
    reconnect = null;
    connectionDialog.addEventListener('close', () => resume(added), {once: true});
    connectionDialog.close();
    return;
  }
  connectionDialog.close();
  closeBackstage();
  confirmUnsaved(() => useConnection(added.id));
};

function askForget(id) {
  const name = connections.find(c => c.id === id).name;
  dialog('Forget connection', `<p>Forget ${esc(name)}? The connection and any uploaded copy will be removed. Your original database and saved queries stay intact.</p>`,
    '<button class="btn" data-close>Cancel</button><button class="btn primary" id="confirmForget">Forget</button>');
  $('confirmForget').onclick = async () => {
    const response = await server.forget(id);
    closeDialog();
    if (!response.ok) { toast('Could not forget the connection. Please try again.'); return; }
    connections = connections.filter(c => c.id !== id);
    if (recentKey) localStorage.setItem(recentKey, JSON.stringify(recentFiles()));
    if (conn) backstagePage('openPage'); else showStart();
  };
}
for (const list of [$('connectionList'), $('openDatabases')]) {
  list.addEventListener('click', e => {
    if (e.target.closest('[data-clear-recent]')) {
      localStorage.removeItem(recentKey);
      list.innerHTML = databaseList(conn?.id);
      list.querySelector('button')?.focus();
      return;
    }
    const remove = e.target.closest('[data-forget]');
    if (remove) askForget(remove.dataset.forget);
  });
}

// The dialog keeps the current design untouched while opening. Cancel closes it immediately, and a retry
// has its own number so a late answer cannot close the new dialog or replace the workspace.
let opening = 0;
async function useConnection(id, {automatic = false, destination = project} = {}) {
  const attempt = ++opening, next = connections.find(c => c.id === id), progress = $('openingDatabase');
  $('openingName').textContent = next.name;
  // During the tour the shield blocks the designer, while the panel must still receive Stop.
  if (demoSession) progress.show(); else progress.showModal();
  const api = destination === project ? server : serverFor(destination.workspace);
  const [tables, queries] = await Promise.all([api.catalog(id), api.queries()]);
  if (attempt !== opening || !progress.open) return;
  progress.close();
  const failure = !tables.ok ? tables : !queries.ok ? queries : null;
  if (failure) {
    if (!conn && !demoSession) localStorage.removeItem('qs.connection');
    if (failure.status) toast(messageOf(failure));
    return;
  }
  // Commit only after both reads succeeded. Give each visit its own identity, even on returning to the same database.
  session.visit(id);
  conn = {...next};
  if (!demoSession) {
    if (destination !== project) activate(destination);
    if (project) {
      if (!project.connections.some(c => c.id === id)) project.connections.push(conn);
      if (project.activeConnection !== id) { project.activeConnection = id; projectChanged(); }
    } else localStorage.setItem('qs.connection', id);
    if (!automatic && !isSample(conn)) rememberFile(id);
  }
  $('startCard').hidden = true;
  document.querySelector('.app').inert = false;
  $('databaseName').textContent = conn.name;
  $('dialectLabel').textContent = conn.dialect;
  $('tableSearch').value = '';
  openTables = [];
  pickTab = 'tables';
  running = null;
  $('runLabel').textContent = 'Run';
  setCatalog(tables.data);
  saved = visibleQueries(queries.data);
  load(freshQuery()); markSelection();
  if (!automatic) showAddTables();
  return true;
}
function visibleQueries(list) {
  return list.filter(s => s.connectionId === conn.id && (!demoSession || demoSession.owned.has(s.id)));
}
function setCatalog(data) {
  catalog = data;
  $('catalogNotices').innerHTML = (catalog.notices || []).map(n => `<p>${esc(n)}</p>`).join('');
}
/** Refreshing the catalog never replaces another database's tables. */
async function loadCatalog() {
  const source = conn;
  const r = await server.catalog(source.id);
  if (source !== conn) return false;
  if (!r.ok) { if (r.status) toast(messageOf(r)); return false; }
  setCatalog(r.data);
  renderSidebar();
  return true;
}
async function loadSaved() {
  projectChanged();
  const r = await server.queries();
  saved = r.ok ? visibleQueries(r.data) : [];
  renderSidebar();
}
function catalogTable(source) { return catalog.tables.find(t => Design.sameName(t.qualifiedName, source.table)) || null; }

// ---- Sidebar ----
/** The Navigation Pane's order: as the catalog and the saved queries come, or by name either way (Sort By). */
let paneSort = null;
const inPaneOrder = list => paneSort ? [...list].sort((a, b) => a.name.localeCompare(b.name) * (paneSort === 'asc' ? 1 : -1)) : list;
function renderSidebar() {
  const search = $('tableSearch').value.toLowerCase();
  $('catalog').innerHTML = catalogHtml(inPaneOrder(catalog.tables), q, search);
  $('savedQueries').innerHTML = savedQueriesHtml(inPaneOrder(saved), q.id);
}

// ---- The open query ----
function load(query) {
  session.replaceEditor();
  q = query; dirty = false; compiled = null; diagnostics = []; result = null; selectedJoin = null; selectedColumn = null; selectedSource = null; picked = null;
  setView('design'); chooseTab($('designTab')); closeBackstage(); clearResults('Ready to run');
  closeSqlEditor();
  render(); compileNow();
}
function render() {
  $('queryName').textContent = q.name;
  $('historyButton').disabled = !q.id;
  $('sqlOnlyNotice').hidden = !q.sqlOnly;
  if (q.sqlOnly) $('sqlOnlyNotice').innerHTML = `${ico('info')} <span><strong>SQL only.</strong> ${esc(q.sqlOnly.reason)} The query still runs and saves; edit it in SQL view.</span>`;
  $('canvasSection').hidden = !!q.sqlOnly; $('gridSection').hidden = !!q.sqlOnly;
  renderDrift(); renderSidebar(); renderCards(); renderGrid(); syncTools();
}
function syncTools() {
  for (const [id, on] of [['toggleTotals', q.totals], ['toggleCrosstab', q.crosstab], ['selectType', !q.crosstab]]) { $(id).classList.toggle('on', on); $(id).setAttribute('aria-pressed', String(on)); }
  const top = Design.topValuesText(q);
  if (![...$('topValues').options].some(o => o.value === top)) $('topValues').add(new Option(top, top));
  $('topValues').value = top;
  $('propDescription').value = q.description || '';
  $('propOutputAll').value = q.outputAllFields ? 'yes' : 'no'; $('propUnique').value = q.uniqueValues ? 'yes' : 'no';
  $('propUniqueRecords').value = q.uniqueRecords ? 'yes' : 'no';
  $('propColumnHeadings').value = Design.columnHeadingsText(q); $('propColumnHeadings').disabled = $('fillHeadings').disabled = !q.crosstab;
  $('toggleTableNames').setAttribute('aria-pressed', String(tableNames)); $('toggleTableNames').classList.toggle('on', tableNames); $('propTopValues').value = Design.topValuesText(q);
}
/** The design changed: results are stale, and the SQL is compiled again. `redraw` re-renders the canvas and grid. */
function markEdited(kind = 'layout') {
  session.changed(kind);
  dirty = true;
}
function changed(redraw = true) {
  markEdited('semantic'); result = null; clearResults('Query changed · run to refresh');
  if (redraw) render(); else syncTools();
  scheduleCompile();
}

// ---- Compiling: the SQL tab and the marks on the design ----
// The design's revision: one more at each change, and at each compile. A compile sends it and the server's answer
// carries it back; an answer whose revision is not the design's now is for a design that has since changed, and is
// dropped. A change counts at once, not when its compile starts 120 ms later, so an answer coming in between is dropped.
function scheduleCompile() { revision++; clearTimeout(compileTimer); compileTimer = setTimeout(compileNow, 120); }
function compileNow() { clearTimeout(compileTimer); compileTimer = null; compiling = compile(); return compiling; }
/** Compiles the design as it is now. Settles with the server's answer, or null when there was none or it was dropped. */
async function compile() {
  const asked = ++revision;
  if (q.sqlOnly) { showCompiled(null, []); showSql(q.sqlOnly.sql); mark(); return null; }
  if (!Design.hasFields(q) && !q.outputAllFields) {
    showCompiled(null, []);
    showSql(q.sources.length ? '-- Add fields to the grid: double-click a field on a card.' : '-- Add a table to begin your query, or click here and type SQL.');
    mark(); return null;
  }
  // A crosstab without Column Headings is compiled with those read from the data, in the same call.
  const r = await server.compile(conn.id, Design.designJson(q), asked);
  if ((r.data?.revision ?? asked) !== revision) return null; // an error that never reached the compiler has no revision
  showCompiled(r.ok ? r.data : null, r.ok ? [] : (r.data?.diagnostics || [{element: 'design', message: messageOf(r)}]));
  showSql(r.ok ? r.data.targetSql : (r.data?.canonicalSql || '-- The design has a problem: see the marked elements.'));
  mark();
  return r;
}
/**
 * Keeps a compile's answer. The Column Headings it read from the data show greyed in the empty property, as what the
 * crosstab will show; they are never put in the property, which holds only what the user typed or filled.
 */
function showCompiled(answer, problems) {
  compiled = answer; diagnostics = problems;
  $('propColumnHeadings').placeholder = compiled?.columnHeadings?.join(', ') || 'Read from the data';
}
function showSql(sql) {
  $('sqlCode').innerHTML = colorSql(sql);
  $('sqlLines').textContent = sql.split('\n').map((_, i) => i + 1).join('\n');
}
/** Puts each diagnostic on the element at fault: a cell, a column, a source card or a join line; the rest in a notice. */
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
  // In Design view, what no cell or card shows is said above the panes; SQL view lists every problem above the SQL.
  $('designNotice').hidden = !notes.length;
  $('designNotice').innerHTML = ico('info') + ' <span>' + [...new Set(notes)].map(esc).join('<br>') + '</span>';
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
  const target = q, database = conn;
  return serial(async () => {
    const r = await server.addSource(database.id, Design.designJson(target), {...request, autoJoin: options.autoJoin});
    if (target !== q) return;
    if (!r.ok) { toast(messageOf(r)); return; }
    const {source, joins, fields} = r.data;
    Design.addSource(q, source, fields, joins, position, catalogTable(source)?.type);
    changed();
  });
}
/** The fields of a source that came from SQL, from the server: the table list holds no fields (F2). */
async function fieldsOf(table, database) {
  const request = table.length === 2 && table[0] === 'queries' ? {query: table[1]} : {table};
  const r = await server.addSource(database.id, null, request);
  return r.ok ? r.data.fields : [];
}
/** Removes a source; its selected fields go with it, and so does its selection, if it had it. */
function removeSource(alias) {
  if (picked?.source === alias) picked = null;
  if (selectedSource === alias) selectedSource = null;
  Design.removeSource(q, alias);
  selectedJoin = null; changed();
}
function renderCards() {
  $('cards').innerHTML = cardsHtml(q, {picked, selectedSource});
  markDrift(); updateCanvasSize(); drawJoins(); mark();
}
function cardFor(alias) { return [...$('cards').children].find(el => el.dataset.alias === alias); }
/**
 * Fields selected on one card, as Access selects them: a click selects one field, double-clicking the
 * header (or Enter on it) selects all of them, and dragging or Enter on a selected field adds them all.
 */
function isPicked(alias, field) { return Design.isPicked(picked, alias, field); }
function pick(alias, fields) { select(alias && fields.length ? {source: alias, fields} : null); }
function select(selection) {
  picked = selection;
  document.querySelectorAll('#cards .table-field').forEach(el => {
    const on = isPicked(el.closest('[data-alias]').dataset.alias, el.dataset.field);
    el.classList.toggle('picked', on); el.setAttribute('aria-pressed', String(on));
  });
}
function pickAll(alias) { pick(alias, Design.selectAll(q, alias).fields); }
/** What a field brings to the grid: the whole selection if it is part of it, otherwise the field alone. */
function pickedWith(alias, field) { return Design.pickedWith(picked, alias, field); }
function updateCanvasSize() {
  const width = Math.max(760, ...q.sources.map(s => s.x + (s.w || 240) + 40)), height = Math.max(282, ...q.sources.map(s => s.y + (s.h || 72 + (s.fields.length + 1) * 31)));
  for (const el of [$('canvas'), $('connections')]) { el.style.width = width + 'px'; el.style.height = height + 'px'; }
}
function fieldPoint(alias, field, side) {
  const card = cardFor(alias); if (!card) return null;
  const row = [...card.querySelectorAll('.table-field')].find(el => el.dataset.field === field); if (!row) return null;
  // A resized card scrolls its fields: a line ends at the field, or at the edge of the list when it is out of sight.
  const list = card.querySelector('.card-fields'), middle = row.offsetTop - list.scrollTop + row.offsetHeight / 2;
  const y = Math.min(list.offsetTop + list.clientHeight, Math.max(list.offsetTop, middle));
  return {x: card.offsetLeft + (side === 'right' ? card.offsetWidth : 0), y: card.offsetTop + y};
}
/** One line per join; an outer join carries an arrow pointing at the side that shows only matching rows, as in Access. */
function drawJoins() {
  $('connections').innerHTML = q.joins.map((j, i) => {
    const a = cardFor(j.left.source), b = cardFor(j.right.source); if (!a || !b) return '';
    const forward = a.offsetLeft <= b.offsetLeft;
    const p = fieldPoint(j.left.source, j.left.column, forward ? 'right' : 'left'), t = fieldPoint(j.right.source, j.right.column, forward ? 'left' : 'right');
    if (!p || !t) return '';
    // As Access draws it: a short level stub from each field, and a straight line between the stubs.
    const s = forward ? 1 : -1, STUB = 14;
    const path = `M ${p.x} ${p.y} h ${STUB * s} L ${t.x - STUB * s} ${t.y} h ${STUB * s}`;
    const mx = (p.x + t.x) / 2, my = (p.y + t.y) / 2;
    const head = j.type === 'LEFT' ? {at: t, dir: forward ? 1 : -1} : j.type === 'RIGHT' ? {at: p, dir: forward ? -1 : 1} : null;
    const arrow = head ? `<path class="join-arrow" d="M ${head.at.x} ${head.at.y} l ${-9 * head.dir} -5 l 0 10 Z"/>` : '';
    // 1 at the key's end and ∞ at the foreign key's, where a foreign key backs the join, as Access marks them.
    const one = Design.oneEnd(q, j);
    const mark = (at, dir, text) => `<text class="join-end" x="${at.x + 7 * dir}" y="${at.y - 4}" text-anchor="${dir > 0 ? 'start' : 'end'}">${text}</text>`;
    const ends = one ? mark(p, s, one === 'left' ? '1' : '∞') + mark(t, -s, one === 'left' ? '∞' : '1') : '';
    return `<g class="join ${selectedJoin === i ? 'selected' : ''}" data-join="${i}"><path class="join-path" d="${path}"/><path class="join-hit" d="${path}"/>${arrow}${ends}<g class="join-label" tabindex="0" role="button" aria-label="${esc(j.type)} join between ${esc(j.left.source)} and ${esc(j.right.source)}"><rect x="${mx - 9}" y="${my - 9}" width="18" height="18" rx="9"/></g></g>`;
  }).join('');
}
function addJoin(left, right, type) {
  const problem = Design.addJoin(q, left, right, type);
  if (problem) { toast(problem); return; }
  changed();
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
    '<button class="btn danger" id="removeJoin">Remove join</button><button class="btn" id="newJoin">New…</button><button class="btn" data-close>Cancel</button><button class="btn primary" id="applyJoin">OK</button>');
  $('applyJoin').onclick = () => { j.type = document.querySelector('#dialog input[name=joinType]:checked').value; closeDialog(); changed(); };
  $('removeJoin').onclick = () => { Design.removeJoin(q, index); selectedJoin = null; closeDialog(); changed(); };
  // As Access's New button: another join, from this join's sources; a second pair of fields makes a compound join.
  $('newJoin').onclick = () => { closeDialog(); showNewJoin(j.left.source, j.right.source); };
}
/** The toolbar's Join, and Join Properties' New: both fields picked in a dialog, for users who do not drag. */
function showNewJoin(left = q.sources[0]?.alias, right = q.sources[1]?.alias) {
  if (q.sources.length < 2) { toast('Add at least two sources to join.'); return; }
  const sourceSelect = (id, chosen) => `<select id="${id}">${q.sources.map(s => `<option ${s.alias === chosen ? 'selected' : ''}>${esc(s.alias)}</option>`).join('')}</select>`;
  dialog('New join', `<div class="form-row"><label>Left table${sourceSelect('joinLeft', left)}</label><label>Right table${sourceSelect('joinRight', right)}</label></div><div class="form-row"><label>Left column<select id="joinLeftField"></select></label><label>Right column<select id="joinRightField"></select></label></div>${joinOptions({type: 'INNER'}, 'the left table', 'the right table')}`,
    '<button class="btn" data-close>Cancel</button><button class="btn primary" id="createJoin">OK</button>');
  const fill = side => { const s = q.sources.find(x => x.alias === $('join' + side).value); $('join' + side + 'Field').innerHTML = s.fields.map(f => `<option>${esc(f.name)}</option>`).join(''); };
  fill('Left'); fill('Right'); $('joinLeft').onchange = () => fill('Left'); $('joinRight').onchange = () => fill('Right');
  $('createJoin').onclick = () => {
    const type = document.querySelector('#dialog input[name=joinType]:checked').value;
    closeDialog(); addJoin({source: $('joinLeft').value, column: $('joinLeftField').value}, {source: $('joinRight').value, column: $('joinRightField').value}, type);
  };
}

// ---- The design grid ----
function addColumn(alias, field, beforeId) { addColumns(alias, [field], beforeId); }
/** Adds fields before a column (as a drop on it does), or at the end, which the grid then scrolls to. */
function addColumns(alias, fields, beforeId = null) {
  Design.addColumns(q, alias, fields, beforeId);
  changed();
  if (!beforeId) requestAnimationFrame(() => { $('gridScroll').scrollLeft = $('gridScroll').scrollWidth; });
}
function renderGrid() {
  const {html, template} = gridHtml(q, selectedColumn, {tableNames});
  $('designGrid').style.gridTemplateColumns = template;
  $('designGrid').innerHTML = html;
  $('deleteColumn').disabled = !selectedColumn;
  markDrift(); mark();
}

// ---- Drift: what changed in the database since the query was saved ----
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
let editingSql = false, applyingSql = null;
/** Opens the editor in place of the SQL, which is hidden meanwhile: so it is never opened twice. */
function openSqlEditor() {
  setView('sql'); editingSql = true;
  $('sqlEditor').value = q.sqlOnly ? q.sqlOnly.sql : (compiled?.canonicalSql || '');
  $('sqlEditor').dataset.original = $('sqlEditor').value;
  $('sqlCode').hidden = true; $('sqlLines').hidden = true; $('sqlEditor').hidden = false; $('sqlEditor').focus();
}
function closeSqlEditor() { editingSql = false; $('sqlEditor').hidden = true; $('sqlCode').hidden = false; $('sqlLines').hidden = false; }
/**
 * Applies edited SQL: the canvas and grid are rebuilt from it, or the query becomes SQL only. While one
 * apply is under way, another call waits for it: leaving the editor for Run starts one, and Run waits.
 */
function applySql() {
  applyingSql ??= applyEditedSql().finally(() => { applyingSql = null; });
  return applyingSql;
}
async function applyEditedSql() {
  const sql = $('sqlEditor').value;
  clearTimeout(liveTimer); liveSeq++; // an explicit apply supersedes the one pending from typing
  if (sql === $('sqlEditor').dataset.original) { closeSqlEditor(); return; }
  const r = await server.parse(conn.id, sql);
  if (!r.ok && !r.data?.design) {
    diagnostics = r.data?.diagnostics || [{element: 'sql', message: messageOf(r)}]; mark(); return;
  }
  closeSqlEditor();
  if (r.data.representable) await fromDesign(r.data.design); else { q.sqlOnly = {sql, reason: r.data.reason}; }
  changed();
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
  const r = await server.parse(conn.id, sql);
  const current = () => seq === liveSeq && editingSql && !applyingSql && $('sqlEditor').value === sql;
  if (!current()) return;
  if (r.ok && r.data.representable) {
    if (!await serial(() => fromDesign(r.data.design, {wanted: current}))) return;
    $('sqlEditor').dataset.original = sql;
    changed();
  } else {
    diagnostics = r.ok ? [{element: 'sql', message: `${r.data.reason} Press Ctrl+Enter to keep the query as SQL only.`}]
      : (r.data?.diagnostics || [{element: 'sql', message: messageOf(r)}]);
    mark();
  }
}
/**
 * Replaces the canvas and grid with a design from the server; cards keep their places where they can.
 * Reading the sources' fields takes a while: if `wanted` then says the design is no longer wanted (the SQL
 * has changed meanwhile), nothing is replaced and the answer is false.
 */
async function fromDesign(view, {wanted = () => true, target = q, database = conn} = {}) {
  const places = new Map(target.sources.map(s => [s.alias, s]));
  const sources = [];
  for (const s of view.sources) {
    const fields = await fieldsOf(s.table, database), old = places.get(s.alias);
    sources.push(Design.sourceOf(s, fields, sources.length, old ? {x: old.x, y: old.y} : null, catalogTable(s)?.type));
  }
  if (!wanted()) return false;
  Design.applyDesign(target, view, sources);
  return true;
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
/**
 * Import SQL, the way back from Export: a .sql file opens as a new query named after the file, once unsaved
 * changes are dealt with. Its SQL fills the canvas and grid, or the query is SQL only, as edited SQL is. A file
 * with no SQL, or SQL that cannot be read, says why before anything is asked, and the open query stays.
 */
async function importSql(file) {
  const sql = sqlOfFile(await file.text());
  if (!sql) { toast(`${file.name} has no SQL.`); return; }
  const r = await server.parse(conn.id, sql);
  if (!r.ok && !r.data?.design) { toast(`${file.name} could not be read as a query: ${messageOf(r)}`); return; }
  await confirmUnsaved(async () => {
    q = {...freshQuery(), name: queryNameOfFile(file.name)};
    if (r.data.representable) await fromDesign(r.data.design); else q.sqlOnly = {sql, reason: r.data.reason};
    load(q);
    markEdited(); // not saved until Save
  });
}
// ---- Running a preview ----
/** Design view, SQL view or Datasheet view, which replace one another in the query window, as in Access. */
let shownView = 'design';
function setView(view) {
  shownView = view; shownTable = null; $('tableView').hidden = true; renderDocTabs(); // the query's tab is shown
  $('designView').hidden = view !== 'design'; $('sqlView').hidden = view !== 'sql'; $('datasheetView').hidden = view !== 'datasheet';
  for (const b of document.querySelectorAll('[data-view]')) b.setAttribute('aria-pressed', String(b.dataset.view === view));
  if (view === 'design') { drawJoins(); mark(); }
}
const VIEWS = {design: () => setView('design'), sql: () => setView('sql'), datasheet: () => run()};
function clearResults(status) {
  $('resultCount').textContent = '—'; $('resultLimit').textContent = 'Preview limit: 100 rows';
  $('queryStatus').innerHTML = ico(status === 'Ready to run' ? 'check' : 'info') + ' ' + esc(status);
  $('resultsView').innerHTML = `<div class="empty-state">${ico('play')}<strong>${status === 'Ready to run' ? 'Your results will appear here' : 'Ready for a fresh look'}</strong><span>Run the query to preview the first 100 rows.</span></div>`;
}
function showRunError(message) {
  $('resultCount').textContent = '!';
  $('resultsView').innerHTML = `<div class="empty-state error-state">${ico('info')}<strong>Check your query</strong><span>${esc(message)}</span></div>`;
  $('queryStatus').innerHTML = ico('info') + ' Query needs attention';
}
async function run() {
  if (running) { await server.cancel(running); return; }
  if (editingSql) await applySql();
  await compileNow();
  const sql = q.sqlOnly ? q.sqlOnly.sql : compiled?.canonicalSql;
  const refused = diagnostics.length ? diagnostics.map(d => d.message).join(' ') : !sql ? 'Add fields to the grid first.' : null;
  if (refused) { setView('datasheet'); showRunError(refused); return; }
  const params = q.sqlOnly ? [] : compiled.parameters, values = {};
  for (const p of params) { // one at a time, as Access asks
    const value = await askParameter(p); if (value === undefined) return;
    values[p.name] = value;
  }
  // A value the database refuses is asked for again with its message, as Access does, and the query runs again.
  for (let problem = await execute(sql, values); problem;) {
    const name = /^The value for :(\S+) must be /.exec(problem)?.[1], p = params.find(x => x.name === name);
    if (!p) return;
    const value = await askParameter(p, problem); if (value === undefined) return;
    values[p.name] = value;
    problem = await execute(sql, values);
  }
}
/**
 * Asks for one parameter's value, as Access's Enter Parameter Value does, with the reason when it is asked
 * again. The last value is offered (remembered for the session); nothing typed is NULL; Cancel is undefined.
 * It settles when its dialog has closed, so the next prompt's dialog is never closed by this one.
 */
function askParameter(p, problem = null) {
  return new Promise(resolve => {
    dialog('Enter Parameter Value', `${problem ? `<p class="param-problem" role="alert">${esc(problem)}</p>` : ''}<label class="param-row"><span>${esc(p.name)} <small>${esc(p.type)}</small></span><input data-param="${esc(p.name)}" value="${esc(parameterValues[p.name] ?? '')}" autocomplete="off"></label>`,
      '<button class="btn" data-close>Cancel</button><button class="btn primary" id="confirmParameter">OK</button>');
    let value;
    $('dialog').addEventListener('close', () => resolve(value), {once: true});
    const input = document.querySelector('#dialog [data-param]');
    const ok = () => {
      parameterValues[p.name] = input.value; if (!demoSession) sessionStorage.setItem('qs.parameters', JSON.stringify(parameterValues));
      value = input.value === '' ? null : input.value; closeDialog();
    };
    $('confirmParameter').onclick = ok;
    input.onkeydown = e => { if (e.key === 'Enter') { e.preventDefault(); ok(); } };
    input.focus();
  });
}
/** Runs the query and shows its rows; the database's message if it refuses to run it, otherwise null. */
async function execute(sql, values) {
  const runId = uuid();
  // Datasheet view shows at once, as the run starts; a run that ends after the user has gone back to Design view
  // fills it in without taking them there.
  setView('datasheet');
  running = runId; $('runLabel').textContent = 'Cancel'; $('queryStatus').innerHTML = ico('info') + ' Running…';
  const r = await server.run(conn.id, {runId, sql, maxRows: 100, parameterValues: values, parameterTypes: q.parameterTypes});
  if (running !== runId) return null; // a different database is now open
  running = null; $('runLabel').textContent = 'Run';
  if (!r.ok) { showRunError(messageOf(r)); return messageOf(r); }
  result = r.data;
  $('resultCount').textContent = result.rows.length + (result.truncated ? '+' : '');
  showResult();
  $('queryStatus').innerHTML = ico('check') + ` ${result.rows.length}${result.truncated ? '+' : ''} row${result.rows.length === 1 ? '' : 's'} · ${result.durationMs} ms`;
  $('resultLimit').textContent = result.truncated ? 'Showing the first 100 rows; there are more.' : 'Preview limit: 100 rows';
  return null;
}

/**
 * Result columns are resized at their header's right edge, by dragging or with the arrow keys (10 px a
 * step). The first resize fixes every column at its current width, so the others stay where they are.
 * Widths are kept by column name until the page is reloaded, so running again keeps them.
 */
let resultWidths = new Map();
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
async function savableSql() {
  if (editingSql) await applySql();
  if (sqlDraft()) { toast('Fix the SQL before saving.'); return null; }
  await compileNow();
  if (q.sqlOnly) return q.sqlOnly.sql;
  if (diagnostics.length || !compiled) { toast(diagnostics.length ? 'Fix the marked problems before saving.' : 'Add fields to the grid before saving.'); return null; }
  return compiled.canonicalSql;
}
function save(then) { return track(saveQuery(then)); }
async function saveQuery(then) {
  const view = shownView === 'sql' ? 'sql' : null; // the view it is saved in, as Access keeps it
  const sql = await savableSql(); if (sql == null) return false;
  if (!q.id) return askName(sql, then, view);
  const r = await server.saveQuery(q.id, {name: q.name, connectionId: conn.id, sql, layout: Design.layout(q, view), baseVersion: q.version, description: q.description});
  if (r.status === 409) { conflict(sql, r.data.current, then, view); return false; }
  if (!r.ok) { toast(messageOf(r)); return false; }
  q.version = r.data.version; dirty = false; await loadSaved(); toast(`Saved version ${q.version}.`); stayIn(view); then?.(); return true;
}
/** Saved in SQL view, the query stays in it, as in Access: the editor opens again on the SQL as saved. */
function stayIn(view) { if (view === 'sql') openSqlEditor(); }
function askName(sql, then, view) {
  dialog('Save As', '<label class="prop">Query name<input id="saveName" autocomplete="off" aria-describedby="saveError"></label><div id="saveError" role="alert"></div>', '<button class="btn" data-close>Cancel</button><button class="btn primary" id="confirmSave">Save</button>');
  $('saveName').value = q.name === 'Untitled query' ? '' : q.name; $('saveName').focus();
  $('saveName').onkeydown = e => { if (e.key === 'Enter') { e.preventDefault(); $('confirmSave').click(); } };
  $('confirmSave').onclick = async () => {
    const name = $('saveName').value.trim();
    if (!name) { $('saveError').textContent = 'Enter a query name.'; $('saveName').focus(); return; }
    closeDialog(); q.name = name; await track(create(sql, name, then, view));
  };
  return false;
}
async function create(sql, name, then, view) {
  const owner = demoSession;
  const r = await server.createQuery({name, connectionId: conn.id, sql, layout: Design.layout(q, view), description: q.description});
  if (!r.ok) { toast(messageOf(r)); return; }
  owner?.owned.add(r.data.id);
  q.id = r.data.id; q.version = r.data.version; q.name = name; dirty = false;
  await loadSaved(); render(); toast(`Saved ${name}.`); stayIn(view); then?.();
}
function conflict(sql, current, then, view) {
  dialog('Someone saved first', `<p>${esc(current.author)} saved a newer version (version ${current.version}) since you opened this query. Nothing has been overwritten.</p>`,
    '<button class="btn" data-close>Cancel</button><button class="btn" id="openNewer">Open newer version</button><button class="btn primary" id="saveCopy">Save as a copy</button>');
  $('openNewer').onclick = () => { closeDialog(); open(current.id); };
  $('saveCopy').onclick = async () => { closeDialog(); q.id = null; await track(create(sql, q.name + ' (copy)', then, view)); };
}
async function open(id, version) {
  const database = conn;
  const r = await server.query(id);
  if (!r.ok) { toast('The saved query could not be opened.'); return; }
  let view = r.data;
  if (version != null && version !== view.version) {
    const all = await server.versions(id);
    if (!all.ok) { toast(messageOf(all)); return; }
    const previous = all.data.find(v => v.version === version);
    if (!previous) { toast(`Version ${version} is no longer available.`); return; }
    view = {...previous, version: r.data.version, drift: r.data.drift};
  }
  const query = {...Design.blank(), id: view.id, version: view.version, name: view.name, description: view.description || '', drift: view.drift};
  const parsed = await server.parse(database.id, view.sql);
  if (parsed.data?.design) await fromDesign(parsed.data.design, {target: query, database});
  else query.sqlOnly = {sql: view.sql, reason: parsed.data?.reason || messageOf(parsed)};
  if (database !== conn) return;
  Design.placeCards(query, view.layout);
  load(query);
  if (view.layout?.view === 'sql') { await compiling; openSqlEditor(); } // it opens in the view it was saved in
  if (version != null) { markEdited(); toast(`Version ${version} is open. Save to restore it as the newest version.`); }
}
// Leaving Query info invalidates any pending history request, including a return to the same query.
let historyRequest = 0;
function resetHistory() {
  historyRequest++;
  $('historyButton').disabled = !q.id;
  $('historyButton').textContent = 'Version History';
}
async function history() {
  const request = ++historyRequest;
  $('infoItem').focus();
  $('historyButton').disabled = true;
  $('historyButton').textContent = 'Loading versions…';
  const r = await server.versions(q.id);
  if (request !== historyRequest) return;
  resetHistory();
  $('historyButton').focus();
  if (!r.ok) { toast(messageOf(r)); return; }
  dialog('History', `<div class="add-list">${r.data.map(v => `<button class="version" data-version="${v.version}"><span><strong>Version ${v.version}</strong><small>${esc(v.author)} · ${esc(new Date(v.savedAt).toLocaleString())}</small></span></button>`).join('')}</div>`, '<button class="btn" data-close>Close</button>');
  $('dialogBody').onclick = e => { const b = e.target.closest('[data-version]'); if (b) { closeDialog(); confirmUnsaved(() => track(open(q.id, Number(b.dataset.version)))); } };
}
function sqlDraft() { return editingSql && $('sqlEditor').value !== $('sqlEditor').dataset.original; }
function hasQueryContent() {
  return !!q.sqlOnly || Design.hasFields(q) || (q.outputAllFields && q.sources.length > 0);
}
/** Run the action once the user has dealt with unsaved changes. */
async function confirmUnsaved(action) {
  // Leaving SQL view starts a parse. Until it finishes even a valid edit may not have marked the design dirty.
  if (applyingSql) await applyingSql;
  const draft = sqlDraft();
  if (!dirty && !draft) return action();
  return session.dispatch('confirm.unsaved', async op => {
  dialog('Unsaved changes', draft
    ? '<p>The SQL has unfinished edits. Cancel to fix them before saving, or discard them to continue.</p>'
    : !hasQueryContent()
    ? '<p>Add a field before saving this query. Cancel to keep editing, or discard the changes to continue.</p>'
    : '<p>This query has unsaved changes. Save them first, or discard them?</p>',
    '<button class="btn" data-close>Cancel</button><button class="btn" id="discardContinue">Discard &amp; continue</button><button class="btn primary" id="saveContinue">Save &amp; continue</button>');
  $('saveContinue').disabled = draft || !hasQueryContent();
  // Only replacing or closing the query should clear its dirty flag. Opening another database can fail.
  const pendingChoice = op.ask('unsaved', $('saveContinue').disabled ? ['discard'] : ['discard', 'save']);
  const {id} = session.snapshot().prompt;
  const choose = choice => { if (session.answer(id, choice)) closeDialog(); };
  $('discardContinue').onclick = () => choose('discard');
  $('saveContinue').onclick = () => choose('save');
  const choice = await pendingChoice;
  if (!op.current()) return;
  return choice === 'save' ? save(action) : action();
  });
}
function newQuery() { load(freshQuery()); showAddTables(); }
/**
 * The designer's options, as Access's Tables/Queries options: Show Table Names and Output All Fields for new
 * queries, and Enable AutoJoin when sources are added. Kept in the browser for each user.
 */
const DEFAULT_OPTIONS = {showTableNames: true, autoJoin: true, outputAllFields: false};
const options = {...DEFAULT_OPTIONS, ...JSON.parse(localStorage.getItem('qs.options') || '{}')};
function freshQuery() {
  tableNames = options.showTableNames;
  return {...Design.blank(), outputAllFields: options.outputAllFields};
}
function showOptions() {
  const box = (id, on, label, note) => `<label class="prop check"><input type="checkbox" id="${id}" ${on ? 'checked' : ''}> ${label} <small>${note}</small></label>`;
  dialog('Options', `<p>These apply to new queries, as Access's Tables/Queries options do.</p>${box('optShowTableNames', options.showTableNames, 'Show Table Names', 'The grid shows the Table row.')}${box('optAutoJoin', options.autoJoin, 'Enable AutoJoin', 'A source added is joined on a field of the same name and type that is a key, besides its foreign keys.')}${box('optOutputAll', options.outputAllFields, 'Output All Fields', 'A new query outputs every field of every source.')}`,
    '<button class="btn" data-close>Cancel</button><button class="btn primary" id="saveOptions">OK</button>');
  $('saveOptions').onclick = () => {
    Object.assign(options, {showTableNames: $('optShowTableNames').checked, autoJoin: $('optAutoJoin').checked, outputAllFields: $('optOutputAll').checked});
    if (project) projectChanged();
    else localStorage.setItem('qs.options', JSON.stringify(options));
    closeDialog();
  };
}

// ---- Project documents ----
function showProject() {
  const title = project ? project.name + '.qstudio' : '';
  $('projectTitle').textContent = title + (project?.changed ? ' *' : '');
  $('saveProjectAs').hidden = $('closeProject').hidden = $('projectInfo').hidden = !project;
  $('changeConnection').hidden = !!project;
  $('projectInfo').textContent = project ? title + (project.changed ? ' · Save project to keep changes' : ' · Saved') : '';
  $('saveQuery').title = project ? 'Save query in project' : 'Save (Ctrl+S)';
}
function projectChanged() {
  if (project) { session.changed('project'); project.changed = true; showProject(); }
}
function activate(next) {
  if (project && project.workspace !== next?.workspace) server.closeProject();
  project = next;
  server = serverFor(project?.workspace);
  localStorage.removeItem('qs.connection');
  Object.assign(options, DEFAULT_OPTIONS, project?.settings || JSON.parse(localStorage.getItem('qs.options') || '{}'));
  showProject();
}
function newDocument(name) {
  return {id: uuid(), name, workspace: uuid(), changed: true, settings: {...options},
    activeConnection: conn?.id, connections: conn ? [conn] : []};
}

const projectProgress = $('projectProgress');
projectProgress.oncancel = e => e.preventDefault();
function busyProject(text) {
  projectProgress.firstElementChild.textContent = text;
  projectProgress.showModal();
}
function projectError(message) {
  projectProgress.close();
  dialog('Query Studio project', '<p>' + esc(message) + '</p>');
}
function nameProject(createNew, action) {
  const prompt = createNew ? (conn ? 'Start with an empty query list on ' + esc(conn.name) + '.' : 'Choose a database next.')
    : 'Download a .qstudio file with connection details, queries and version history. Database contents and passwords stay separate.';
  dialog(createNew ? 'New project' : 'Save project as', '<p>' + prompt + '</p><label class="prop">Project name<input id="projectName" maxlength="100" autocomplete="off"></label><p id="projectError" role="alert"></p>',
    '<button class="btn" data-close>Cancel</button><button class="btn primary" id="confirmProject">' + (createNew ? 'Create' : 'Save') + '</button>');
  const input = $('projectName');
  if (!createNew) input.value = project ? project.name + ' copy' : conn.name;
  input.focus(); input.select();
  input.onkeydown = e => { if (e.key === 'Enter') { e.preventDefault(); $('confirmProject').click(); } };
  $('confirmProject').onclick = () => {
    const name = input.value.trim().replace(/\.qstudio$/i, '').trim();
    if (!name || /[\\/:*?"<>|]/.test(name)) {
      $('projectError').textContent = 'Enter a valid project file name.'; input.focus(); return;
    }
    closeDialog();
    action(name);
  };
}

function leaveProject(action) {
  confirmUnsaved(() => {
    if (!project?.changed) return action();
    dialog('Save project?', '<p>Save changes to ' + esc(project.name) + '.qstudio before closing?</p>',
      '<button class="btn" data-close>Cancel</button><button class="btn" id="discardProject">Discard project changes</button><button class="btn primary" id="keepProject">Save project</button>');
    $('discardProject').onclick = () => { closeDialog(); action(); };
    $('keepProject').onclick = () => { closeDialog(); writeProject(project, action); };
  });
}
for (const button of document.querySelectorAll('[data-new-project]')) button.onclick = () => {
  closeBackstage();
  leaveProject(() => nameProject(true, name => {
    const next = newDocument(name);
    if (conn) useConnection(conn.id, {destination: next, automatic: true});
    else { activate(next); showStart(); }
  }));
};
function closeProject() {
  activate(null);
  dirty = false; closeSqlEditor(); conn = null; saved = []; q = Design.blank();
  showStart();
}
$('cancelProject').onclick = closeProject;
$('closeProject').onclick = () => { closeBackstage(); leaveProject(closeProject); };

// Save an edited query first. A cancelled naming prompt or invalid SQL leaves the document untouched.
async function saveProject(copy = false) {
  closeBackstage();
  await Promise.all([...pending, applyingSql]);
  const finish = () => {
    if (project && !copy) return writeProject(project);
    nameProject(false, name => writeProject(project ? {...project, id: uuid(), name} : newDocument(name)));
  };
  if (dirty || sqlDraft()) save(finish);
  else finish();
}
$('saveProject').onclick = () => saveProject();
$('saveProjectAs').onclick = () => saveProject(true);
async function writeProject(next, then) {
  busyProject('Saving project…');
  try {
    const file = await Projects.snapshot(server, next, conn.id, options);
    // Saving the standalone database as a project copies its library, leaving the originals alone.
    if (!project) await Projects.restore(serverFor(next.workspace), file);
    const remembered = await showRecentProjects(file);
    Projects.download(file);
    activate({...next, settings: file.settings, changed: false});
    projectProgress.close();
    stayIn(shownView);
    toast('Downloaded ' + next.name + '.qstudio.' + (remembered ? '' : ' Recent projects unavailable.'));
    then?.();
  } catch {
    if (!project) serverFor(next.workspace).closeProject();
    projectError('Could not save the project. Your work is still open.');
  }
}

let recentRequest = 0;
async function showRecentProjects(file) {
  const request = ++recentRequest;
  const files = await Projects.recentProjects(recentKey, file).catch(() => null);
  if (request !== recentRequest) return false;
  for (const list of document.querySelectorAll('.project-list')) {
    list.replaceChildren();
    if (!files?.length || demoSession) continue;
    list.innerHTML = '<button data-clear-projects>Clear list</button><h3>Recent projects</h3><small>Copies saved in this browser</small>';
    list.firstElementChild.onclick = () => showRecentProjects(null);
    for (const item of files) {
      const button = document.createElement('button');
      button.dataset.recentProject = item.id;
      button.textContent = item.name + '.qstudio';
      button.onclick = () => readProject(JSON.stringify(item));
      list.append(button);
    }
  }
  return !!files;
}
for (const button of document.querySelectorAll('[data-open-project]')) button.onclick = () => $('projectFile').click();
$('projectFile').onchange = async () => {
  const file = $('projectFile').files[0];
  $('projectFile').value = '';
  try { readProject(await file.text()); }
  catch { projectError('Could not read the project file.'); }
};
function readProject(text) {
  closeBackstage();
  let file;
  try { file = Projects.readProject(text); }
  catch { projectError('Choose a valid Query Studio project (.qstudio version 1).'); return; }
  leaveProject(() => openProject(file));
}

// Reconnecting always requires a user action. The server checks the actual target and derives its ID
// from the signed-in user and the SQLite content or PostgreSQL address, database and user.
function reconnectProject(c) {
  connectionForm.reset();
  databaseChoice.value = c.dialect;
  databaseChoice.disabled = true;
  connectionType();
  $('newConnectionTitle').textContent = 'Reconnect ' + c.name;
  $('connectionName').value = c.name;
  if (c.postgres) {
    $('connectionHost').value = c.postgres.host;
    $('connectionPort').value = c.postgres.port;
    $('connectionDatabase').value = c.postgres.database;
    $('connectionUser').value = c.postgres.username;
  }
  connectionDialog.showModal();
  return new Promise(resolve => { reconnect = {resolve, id: c.id}; });
}

async function openProject(file) {
  const workspace = uuid(), api = serverFor(workspace);
  try {
    const available = await server.connections();
    if (!available.ok) throw Error();
    connections = available.data;
    const targets = [];
    for (const c of file.connections) {
      let target = connections.find(t => t.id === c.id && t.dialect === c.dialect);
      if (!target) {
        if (!canAdd || !c.personal || !['sqlite', 'postgresql'].includes(c.dialect)) {
          projectError('Project connection unavailable — ' + c.name); return;
        }
        target = await reconnectProject(c);
        if (!target) return;
      }
      targets.push(target);
    }
    busyProject('Opening project…');
    await Projects.restore(api, file);
    projectProgress.close();
    const destination = {id: file.id, name: file.name, settings: file.settings, activeConnection: file.activeConnection,
      connections: targets, workspace, changed: false};
    if (!await useConnection(file.activeConnection, {destination, automatic: true})) {
      api.closeProject(); return;
    }
    await showRecentProjects(file);
  } catch {
    api.closeProject();
    projectError('Could not open the project. Check the file and database connections.');
  }
}

// ---- Dialogs ----
function dialog(title, body, foot) {
  $('dialogTitle').textContent = title; $('dialogBody').innerHTML = body; $('dialogBody').onclick = null; $('dialogBody').onchange = null;
  $('dialogFoot').innerHTML = foot || '<button class="btn primary" data-close>OK</button>';
  if (!$('dialog').open) $('dialog').showModal();
}
function dismissPrompt() {
  const prompt = session.snapshot().prompt;
  if (prompt) session.answer(prompt.id, null);
}
$('dialog').oncancel = dismissPrompt;
function closeDialog() {
  dismissPrompt();
  if ($('dialog').open) $('dialog').close();
}
let pickTab = 'tables';
/** Opens the Add Tables pane, docked at the right as Access's task pane is; it stays open while the design is worked on. */
function showAddTables() { $('pickSearch').value = ''; renderPicks(); $('addTables').hidden = false; $('pickSearch').focus(); }
/** Closes the pane; the focus goes to the ribbon's Add Tables, as a closed dialog gives it back to its opener. */
function closeAddTables() { $('addTables').hidden = true; $('addTable').focus(); }
function renderPicks() {
  document.querySelectorAll('[data-pick-tab]').forEach(t => t.setAttribute('aria-selected', String(t.dataset.pickTab === pickTab)));
  const search = $('pickSearch').value.toLowerCase();
  $('pickList').innerHTML = picksHtml(catalog.tables, saved, q.id, pickTab, search);
}
/** The source a box in the Add Tables pane stands for. */
function pickSource(p) { return p.dataset.pick ? {table: Design.tableName(p.dataset.pick, p.dataset.pickSchema)} : {query: p.dataset.pickQuery}; }
async function addPicked() {
  const picks = [...$('pickList').querySelectorAll('input:checked')];
  for (const p of picks) await addSource(pickSource(p));
  renderPicks(); // the pane stays open, its boxes cleared, for more
}
const PARAMETER_TYPES = [['', 'As used'], ['VARCHAR', 'Text'], ['INTEGER', 'Whole number'], ['BIGINT', 'Big whole number'],
  ['DECIMAL', 'Decimal number'], ['DOUBLE', 'Floating-point number'], ['DATE', 'Date'], ['TIME', 'Time'], ['TIMESTAMP', 'Date and time'], ['BOOLEAN', 'Yes/No']];
/** As Access's Query Parameters dialog: each parameter with its type, which can be declared; as used, the criteria give it. */
function showParameters() {
  const params = compiled?.parameters || [];
  const choice = p => `<select data-param-type="${esc(p.name)}" aria-label="Declared type of ${esc(p.name)}">${PARAMETER_TYPES.map(([v, l]) => `<option value="${v}" ${(q.parameterTypes[p.name] ?? '') === v ? 'selected' : ''}>${l}</option>`).join('')}</select>`;
  dialog('Query Parameters', params.length
    ? `<p>Values are asked for when the query runs. As used, a parameter has the type the criteria give it; declare one to have Run refuse a value of another type.</p><table class="result-table"><thead><tr><th>Parameter</th><th>Type now</th><th>Declared</th></tr></thead><tbody>${params.map(p => `<tr><td>:${esc(p.name)}</td><td>${esc(p.type)}</td><td>${choice(p)}</td></tr>`).join('')}</tbody></table>`
    : '<p>This query has no parameters. Write one as <b>:name</b> in a criteria cell, for example <b>&gt;= :MinTotal</b>.</p>');
  $('dialogBody').onchange = e => { Design.declareParameter(q, e.target.dataset.paramType, e.target.value); changed(false); };
}
function toggleSheet(show = $('propertySheet').hidden) {
  $('propertySheet').hidden = !show;
  if (show) [...$('propertySheet').querySelectorAll('.prop input, .prop select, .prop textarea')].find(el => el.checkVisibility()).focus();
}
function help() {
  dialog('Make a query', `<ol class="help-list"><li><strong>Add sources.</strong> Click a table in the Navigation Pane or use Add Tables. Foreign keys draw their joins.</li><li><strong>Join fields.</strong> Drag a field onto another source's field, or use Join. Double-click a line for Join Properties.</li><li><strong>Fill the grid.</strong> Double-click a field, and name it by typing <b>Name:</b> before it. Criteria on one row must all hold; each "or" row is an alternative. Try <b>&gt;= 100</b>, <b>'Completed'</b>, <b>LIKE 'S%'</b>, <b>IS NULL</b>, or a parameter such as <b>&gt;= :MinTotal</b>; a cell may leave out its column.</li><li><strong>Check the SQL.</strong> SQL view shows what Query Studio hands on. Click it to edit the query as standard SQL.</li><li><strong>Preview and save.</strong> Run shows the first 100 rows. Every save keeps a version.</li></ol>`);
}

// ---- Events ----
$('connectionList').addEventListener('click', e => { const b = e.target.closest('[data-connection]'); if (b) useConnection(b.dataset.connection); });
$('changeConnection').onclick = () => confirmUnsaved(() => {
  dirty = false; closeSqlEditor(); conn = null;
  if (!demoSession) localStorage.removeItem('qs.connection');
  showStart();
  $('startCard').querySelector('[data-new-connection]:not([hidden]), [data-connection]')?.focus();
});
$('refreshCatalog').onclick = async () => { if (await loadCatalog()) toast('Catalog read again.'); };
$('tableSearch').addEventListener('input', renderSidebar);
// As in Access's Navigation Pane: a click selects a table, a double-click or Enter opens it; dragging adds it to the query.
$('catalog').addEventListener('click', e => {
  const el = e.target.closest('[data-table]');
  if (el) { document.querySelectorAll('#catalog .selected').forEach(x => x.classList.remove('selected')); el.classList.add('selected'); }
});
$('catalog').addEventListener('dblclick', e => { const el = e.target.closest('[data-table]'); if (el) openTable(Design.tableName(el.dataset.table, el.dataset.schema)); });
$('catalog').addEventListener('keydown', e => { const el = e.target.closest('[data-table]'); if (el && e.key === 'Enter') { e.preventDefault(); openTable(Design.tableName(el.dataset.table, el.dataset.schema)); } });
// ---- Tables opened from the Navigation Pane, as Access opens them: their rows, read-only, under their own document tab.
let openTables = [], shownTable = null;
function renderDocTabs() {
  $('tableTabs').innerHTML = openTables.map(t => `<div class="document-tab table-doc ${t === shownTable ? 'active' : ''}" data-doc="${esc(t.key)}"><button class="doc-name">${ico('table')}${esc(t.name)}</button><button class="icon-button doc-close" aria-label="Close ${esc(t.name)}" title="Close">${ico('close')}</button></div>`).join('');
  $('queryTab').classList.toggle('active', !shownTable);
}
function showTable(t) {
  shownTable = t;
  for (const id of ['designView', 'sqlView', 'datasheetView']) $(id).hidden = true;
  $('tableView').hidden = false; $('tableRows').innerHTML = t.html;
  renderDocTabs();
}
/** Opens a table or view by qualified name: its first 100 rows, read-only, under its own tab; one already open is shown. */
async function openTable(table) {
  const key = table.join('.'), opened = openTables.find(t => t.key === key);
  if (opened) { showTable(opened); return; }
  const source = conn;
  const r = await server.run(source.id, {runId: uuid(), sql: 'SELECT * FROM ' + table.map(p => `"${p.replaceAll('"', '""')}"`).join('.'), maxRows: 100, parameterValues: {}});
  if (source !== conn) return;
  if (!r.ok) { toast(messageOf(r)); return; }
  const t = {key, name: table.at(-1), html: resultsHtml(r.data)};
  openTables.push(t); showTable(t);
}
function closeTable(key) {
  const t = openTables.find(x => x.key === key);
  openTables = openTables.filter(x => x !== t);
  if (t === shownTable) setView(shownView); else renderDocTabs();
}
$('tableTabs').addEventListener('click', e => {
  const tab = e.target.closest('[data-doc]');
  if (e.target.closest('.doc-close')) closeTable(tab.dataset.doc); else if (tab) showTable(openTables.find(t => t.key === tab.dataset.doc));
});
$('queryTab').addEventListener('click', () => { if (shownTable) setView(shownView); });
$('catalog').addEventListener('dragstart', e => { const el = e.target.closest('[data-table]'); if (el) e.dataTransfer.setData('application/x-qs-table', JSON.stringify(Design.tableName(el.dataset.table, el.dataset.schema))); });
// A saved query is dragged into the upper pane to be a source, as in Access.
$('savedQueries').addEventListener('dragstart', e => { e.dataTransfer.setData('application/x-qs-query', e.target.closest('[data-query]').dataset.query); });
$('savedQueries').addEventListener('click', e => {
  const row = e.target.closest('[data-query]'); if (!row) return;
  confirmUnsaved(() => open(row.dataset.query));
});
$('cards').addEventListener('click', e => {
  // Clicking a header selects the card, as in Access; Delete then removes the source.
  const head = e.target.closest('.table-head');
  if (head) { selectedSource = head.closest('[data-alias]').dataset.alias; selectedJoin = null; selectedColumn = null; markSelection(); return; }
  const row = e.target.closest('.table-field');
  // As in Access's field lists: Ctrl-click adds or removes a field, Shift-click selects a range.
  if (row && row.dataset.field !== '*') {
    select(Design.clickField(q, picked, row.closest('[data-alias]').dataset.alias, row.dataset.field, {ctrl: e.ctrlKey || e.metaKey, shift: e.shiftKey}));
  }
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
  if (head && e.target === head && e.shiftKey && ['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown'].includes(e.key)) {
    e.preventDefault();
    const card = head.parentElement, by = {ArrowLeft: [-10, 0], ArrowRight: [10, 0], ArrowUp: [0, -10], ArrowDown: [0, 10]}[e.key];
    resizeCard(card, card.offsetWidth + by[0], card.offsetHeight + by[1]); markEdited();
  } else if (head && e.target === head && ['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown'].includes(e.key)) {
    e.preventDefault();
    const s = q.sources.find(x => x.alias === head.closest('[data-alias]').dataset.alias);
    s.x = Math.max(0, s.x + (e.key === 'ArrowLeft' ? -10 : e.key === 'ArrowRight' ? 10 : 0));
    s.y = Math.max(0, s.y + (e.key === 'ArrowUp' ? -10 : e.key === 'ArrowDown' ? 10 : 0));
    head.parentElement.style.left = s.x + 'px'; head.parentElement.style.top = s.y + 'px';
    updateCanvasSize(); drawJoins(); mark(); markEdited();
  }
});
/** Resizes a card by its handles or Shift+arrow keys, as Access's field lists are resized. */
function resizeCard(card, w, h) {
  const s = q.sources.find(x => x.alias === card.dataset.alias);
  Design.resizeCard(q, s.alias, w, h);
  card.style.width = s.w + 'px'; card.style.height = s.h + 'px';
  updateCanvasSize(); drawJoins();
}
let moving = null, sizing = null;
$('cards').addEventListener('pointerdown', e => {
  const grip = e.target.closest('.resize-e, .resize-s, .resize-se');
  if (grip && e.button === 0) {
    const card = grip.closest('.table-card');
    sizing = {card, x: e.clientX, y: e.clientY, w: card.offsetWidth, h: card.offsetHeight, across: !grip.matches('.resize-s'), down: !grip.matches('.resize-e'), moved: false};
    grip.setPointerCapture(e.pointerId); e.preventDefault(); return;
  }
  const head = e.target.closest('.table-head'); if (!head || e.target.closest('button') || e.button !== 0) return;
  const card = head.parentElement, s = q.sources.find(x => x.alias === card.dataset.alias);
  moving = {card, s, x: e.clientX, y: e.clientY, ox: s.x, oy: s.y}; head.setPointerCapture(e.pointerId); card.style.zIndex = 3;
});
$('cards').addEventListener('pointermove', e => {
  if (sizing) {
    const r = sizing; r.moved = true;
    resizeCard(r.card, r.w + (r.across ? e.clientX - r.x : 0), r.h + (r.down ? e.clientY - r.y : 0)); return;
  }
  if (!moving) return;
  const m = moving; m.s.x = Math.min(10000, Math.max(0, m.ox + e.clientX - m.x)); m.s.y = Math.min(10000, Math.max(0, m.oy + e.clientY - m.y));
  m.card.style.left = m.s.x + 'px'; m.card.style.top = m.s.y + 'px'; updateCanvasSize(); drawJoins();
});
function endMove() {
  if (sizing) { if (sizing.moved) markEdited(); sizing = null; return; }
  if (!moving) return; moving.card.style.zIndex = ''; if (moving.s.x !== moving.ox || moving.s.y !== moving.oy) markEdited(); moving = null; mark(); }
$('cards').addEventListener('pointerup', endMove); $('cards').addEventListener('pointercancel', endMove);
$('cards').addEventListener('dragstart', e => {
  const row = e.target.closest('.table-field'); if (!row) return;
  const source = row.closest('[data-alias]').dataset.alias, fields = pickedWith(source, row.dataset.field);
  // The field dragged is what a join takes; the grid takes the whole selection.
  e.dataTransfer.setData('application/x-qs-field', JSON.stringify({source, column: row.dataset.field}));
  if (fields.length > 1) e.dataTransfer.setData('application/x-qs-fields', JSON.stringify({source, columns: fields}));
  e.dataTransfer.effectAllowed = 'copyLink';
});
$('canvasViewport').addEventListener('dragover', e => { if ([...e.dataTransfer.types].some(t => t.startsWith('application/x-qs-'))) e.preventDefault(); });
$('canvasViewport').addEventListener('drop', e => {
  e.preventDefault();
  const table = e.dataTransfer.getData('application/x-qs-table'), query = e.dataTransfer.getData('application/x-qs-query');
  const rect = $('canvas').getBoundingClientRect(), at = {x: Math.max(0, e.clientX - rect.left - 80), y: Math.max(0, e.clientY - rect.top - 15)};
  if (table || query) { addSource(table ? {table: JSON.parse(table)} : {query}, at); return; }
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
function moveColumn(id, target) { if (Design.moveColumn(q, id, target?.dataset.column || null)) changed(); }
$('designGrid').addEventListener('drop', e => {
  e.preventDefault(); dropTarget(null);
  const moved = e.dataTransfer.getData('application/x-qs-column');
  if (moved) { moveColumn(moved, e.target.closest('.grid-column')); return; }
  const one = e.dataTransfer.getData('application/x-qs-field'), several = e.dataTransfer.getData('application/x-qs-fields');
  // Dropped on a column, fields go before it, as in Access; dropped anywhere else, at the end.
  const before = e.target.closest('.grid-column[data-column]')?.dataset.column ?? null;
  if (several) { const f = JSON.parse(several); addColumns(f.source, f.columns, before); }
  else if (one) { const f = JSON.parse(one); addColumn(f.source, f.column, before); }
});
// Selection changes classes in place: redrawing would replace the element under the pointer and lose a double-click.
/** The results table, its columns as the grid's column properties say (Caption, Description, Format). */
function showResult() { $('resultsView').innerHTML = resultsHtml(result, Design.resultProps(q, result.columns.length)); keepColumnWidths(); showHiddenColumns(); }
/** The selected column's properties on the sheet; its Format offers the formats of its kind, as Access's does. */
function showColumnProps() {
  const c = q.columns.find(x => x.id === selectedColumn);
  $('columnProps').hidden = !c; if (!c) return;
  const kind = c.expression != null ? 'any' : formatKind(Design.fieldType(q, c));
  const formats = kind === 'any' ? [...FORMATS.number, ...FORMATS.date, ...FORMATS.boolean] : FORMATS[kind] ?? [];
  $('propFormat').innerHTML = ['', ...formats].map(f => `<option value="${f}">${f || 'None'}</option>`).join('');
  $('propFormat').disabled = !formats.length;
  const p = c.props ?? {};
  $('propCaption').value = p.caption ?? ''; $('propColumnDescription').value = p.description ?? '';
  $('propFormat').value = p.format ?? ''; $('propDecimals').value = p.decimals ?? '';
}
let sheetTab = 'general';
function showSheetTab(tab) {
  sheetTab = tab;
  for (const [t, panel] of [['general', 'generalProps'], ['lookup', 'lookupProps']]) { $(t + 'Tab').setAttribute('aria-selected', String(t === tab)); $(panel).hidden = t !== tab; }
}
$('generalTab').onclick = () => showSheetTab('general'); $('lookupTab').onclick = () => showSheetTab('lookup');
function markSelection() {
  showColumnProps();
  // The Property Sheet shows the selection's properties, as Access's does: a column's, a field list's, or the query's.
  $('selectionType').textContent = 'Selection type: ' + (selectedColumn ? 'Field Properties' : selectedSource ? 'Field List Properties' : 'Query Properties');
  $('queryProps').hidden = !!(selectedColumn || selectedSource);
  // A field has Access's Lookup tab as well as General; anything else, General alone.
  $('lookupTab').hidden = !selectedColumn; showSheetTab(selectedColumn ? sheetTab : 'general');
  $('sourceProps').hidden = !selectedSource; $('propSourceAlias').value = selectedSource ?? '';
  document.querySelectorAll('#cards .table-card').forEach(el => el.classList.toggle('selected', el.dataset.alias === selectedSource));
  document.querySelectorAll('#connections .join').forEach(g => g.classList.toggle('selected', Number(g.dataset.join) === selectedJoin));
  document.querySelectorAll('.grid-column[data-column]').forEach(el => el.classList.toggle('selected', el.dataset.column === selectedColumn));
  $('deleteColumn').disabled = !selectedColumn;
}
$('connections').addEventListener('click', e => { const g = e.target.closest('.join'); if (g) { selectedJoin = Number(g.dataset.join); selectedColumn = null; selectedSource = null; markSelection(); } });
// Clicking the upper pane outside the field lists and lines selects the query, as in Access.
$('canvasViewport').addEventListener('click', e => { if (e.target.closest('.table-card, .join')) return; selectedJoin = null; selectedColumn = null; selectedSource = null; markSelection(); });
// What the focused property does is said in the status bar, as Access says it.
$('propertySheet').addEventListener('focusin', e => {
  const prop = e.target.closest('.prop');
  $('statusHelp').hidden = !prop; $('queryStatus').hidden = !!prop;
  if (prop) $('statusHelp').textContent = prop.querySelector('small').textContent;
});
$('propertySheet').addEventListener('focusout', () => { $('statusHelp').hidden = true; $('queryStatus').hidden = false; });
$('connections').addEventListener('dblclick', e => { const g = e.target.closest('.join'); if (g) showJoinProperties(Number(g.dataset.join)); });
$('connections').addEventListener('keydown', e => { const g = e.target.closest('.join'); if (g && (e.key === 'Enter' || e.key === ' ')) { e.preventDefault(); showJoinProperties(Number(g.dataset.join)); } });
$('designGrid').addEventListener('click', e => {
  const col = e.target.closest('[data-column]'); if (!col) return;
  const i = q.columns.findIndex(c => c.id === col.dataset.column);
  if (e.target.closest('.column-name')) { selectedColumn = q.columns[i].id; selectedJoin = null; selectedSource = null; markSelection(); }
});
$('designGrid').addEventListener('focusin', e => { const el = e.target.closest('[data-criteria]'); if (el) criteriaRow = Number(el.dataset.criteria); });
$('designGrid').addEventListener('input', e => {
  e.target.parentElement?.querySelector('.cell-fault-layer')?.remove(); // its range is for the text before this edit
  const el = e.target; const col = el.closest('[data-column]'); if (!col) return;
  const c = q.columns.find(x => x.id === col.dataset.column);
  if (el.dataset.criteria != null) { Design.setCriteria(q, Number(el.dataset.criteria), c.id, el.value); changed(false); }
});
$('designGrid').addEventListener('change', e => {
  const el = e.target;
  if (el.dataset.blank != null) { addTyped(el); return; }
  const c = q.columns.find(x => x.id === el.closest('[data-column]').dataset.column); // every other input is a column's
  if (el.dataset.prop === 'field') { Design.setField(q, c, el.value); changed(); }
  if (el.dataset.prop === 'table') { Design.setTable(q, c, el.value); changed(); }
  if (el.dataset.prop === 'total') { Design.setTotal(c, el.value); changed(); }
  if (el.dataset.prop === 'sort') { c.sort = el.value; changed(false); }
  if (el.dataset.prop === 'crosstab') { c.crosstab = el.value; changed(false); }
  if (el.dataset.prop === 'show') {
    if (el.checked && !Design.canShow(q, c)) { el.checked = false; toast(Design.WHERE_SHOWN); return; }
    c.show = el.checked; changed(false);
  }
});
$('designGrid').addEventListener('keydown', e => { if (e.key === 'Enter' && e.target.dataset.blank != null) { e.preventDefault(); addTyped(e.target); } });
// ---- Shortcut menus, as Access's, item for item: right-click, Shift+F10 or the Menu key opens the commands for the
// thing at hand. An item is [label, action, options], '|' a separator; options give an item Access shows pressed when on
// (`checked`), the key Access shows (`key`, and
// `keys` as ARIA names it; drawn by CSS, so each item's name is its label alone), a greyed item (`greyed`: Query Studio cannot do it), or a submenu (`submenu`, its items).
// The arrow keys move past greyed items, Enter or a click chooses, Right opens a submenu and Left closes it, Esc closes
// and gives the focus back, and a click elsewhere closes the menu.
const GREY = {greyed: true};
let menuItems = [], menuReturn = null, submenuItems = [], submenuFrom = null;
function menuHtml(items) {
  return items.map((it, i) => it === '|' ? '<div role="separator" class="menu-separator"></div>'
    : `<button role="${it[2]?.checked === undefined ? 'menuitem' : 'menuitemcheckbox'}"${it[2]?.checked === undefined ? '' : ` aria-checked="${it[2].checked}"`} tabindex="-1" data-item="${i}" aria-label="${esc(it[0])}"${it[2]?.key ? ` data-key="${esc(it[2].key)}" aria-keyshortcuts="${esc(it[2].keys)}"` : ''}`
      + `${it[2]?.submenu ? ' aria-haspopup="menu" aria-expanded="false"' : ''}${it[2]?.greyed ? ' class="greyed" aria-disabled="true"' : ''}>${esc(it[0])}</button>`).join('');
}
/** Shows a menu at a point, kept inside the window as a menu opened near an edge is. */
function showMenuAt(menu, items, x, y) {
  menu.innerHTML = menuHtml(items); menu.hidden = false;
  const {width, height} = menu.getBoundingClientRect();
  Object.assign(menu.style, {left: Math.max(0, Math.min(x, innerWidth - width)) + 'px', top: Math.max(0, Math.min(y, innerHeight - height)) + 'px'});
}
function choosable(menu) { return [...menu.querySelectorAll('[role^=menuitem]:not([aria-disabled])')]; }
function openMenu([items, from], x, y) {
  closeSubmenu(); menuItems = items; menuReturn = from;
  showMenuAt($('contextMenu'), items, x, y);
  (choosable($('contextMenu'))[0] ?? $('contextMenu').querySelector('[role^=menuitem]')).focus(); // all greyed: the first, as Access's
}
function openSubmenu(button) {
  closeSubmenu(); submenuFrom = button; submenuItems = menuItems[button.dataset.item][2].submenu;
  const r = button.getBoundingClientRect();
  showMenuAt($('contextSubmenu'), submenuItems, r.right, r.top);
  button.setAttribute('aria-expanded', 'true');
}
function closeSubmenu() { $('contextSubmenu').hidden = true; submenuFrom?.setAttribute('aria-expanded', 'false'); submenuFrom = null; }
function closeMenu(refocus) { closeSubmenu(); $('contextMenu').hidden = true; if (refocus) menuReturn.focus(); }
/** Chooses an item: a greyed one does nothing, one with a submenu opens it on its first item, any other acts. */
function chooseItem(menu, button) {
  const it = (menu === $('contextSubmenu') ? submenuItems : menuItems)[button.dataset.item];
  if (it[2]?.greyed) return;
  if (it[2]?.submenu) { openSubmenu(button); choosable($('contextSubmenu'))[0].focus(); return; }
  closeMenu(true); it[1](); // the focus goes back first, as in Access, so the command acts where the menu was opened
}
/** The menu for what was right-clicked or has the focus, with the element the focus goes back to; null for none. */
function menuFor(target) {
  const join = target.closest('#connections .join');
  if (join) {
    const i = Number(join.dataset.join);
    return [[['Join Properties', () => showJoinProperties(i)], ['Delete', () => { Design.removeJoin(q, i); selectedJoin = null; changed(); }, {key: 'Del', keys: 'Delete'}]], join.querySelector('.join-label')];
  }
  const card = target.closest('#cards .table-card');
  if (card) return [fieldListMenu(card.dataset.alias), target.closest('.table-field') || card.querySelector('.table-head')];
  const control = target.closest('#designGrid .grid-cell:not(.head) input, #designGrid .grid-cell:not(.head) select');
  if (control) return [gridMenu(control), control];
  const prop = target.closest('#propertySheet .prop input, #propertySheet .prop select, #propertySheet .prop textarea');
  if (prop) return [propertyMenu(prop), prop];
  const heading = target.closest('#resultsView thead th[data-name]');
  if (heading) return [columnMenu(heading), heading];
  const number = target.closest('#resultsView td.row-index');
  if (number) return [rowMenu(number.parentElement), number];
  const datum = target.closest('#resultsView tbody td');
  if (datum) return [cellMenu(datum), datum];
  if (target.closest('#resultsView')) return [datasheetMenu(), $('resultsView')];
  if (target.closest('#sqlCode, #sqlEditor')) { if (!editingSql) openSqlEditor(); return [textMenu($('sqlEditor')), $('sqlEditor')]; }
  if (target.closest('#queryTab')) return [queryTabMenu(), $('queryName')];
  const paneTable = target.closest('#catalog [data-table]');
  if (paneTable) return [paneTableMenu(Design.tableName(paneTable.dataset.table, paneTable.dataset.schema)), paneTable];
  const paneQuery = target.closest('#savedQueries [data-query]');
  if (paneQuery) return [paneQueryMenu(paneQuery.dataset.query), paneQuery.querySelector('.open-query')];
  const group = target.closest('.pane-group-head');
  if (group) return [groupMenu(group), group];
  if (target.closest('.nav-pane')) return [paneMenu(), $('shutter')];
  const doc = target.closest('.table-doc');
  if (doc) return [tableTabMenu(doc.dataset.doc), doc.querySelector('.doc-name')];
  if (target.closest('#canvasViewport')) return [upperPaneMenu(), $('canvasViewport')];
  return null;
}
// ---- The datasheet's menus, as Access's; the preview is read-only, so what would change it, sort it or filter it is greyed.
function columnCells(th) { const i = [...th.parentElement.children].indexOf(th); return [...resultTable().querySelectorAll(`tbody tr > :nth-child(${i + 1})`)]; }
function columnMenu(th) {
  return [['Sort Ascending', null, GREY], ['Sort Descending', null, GREY], '|',
    ['Copy', () => copyText([th.dataset.name, ...columnCells(th).map(td => td.textContent)].join('\n'))], ['Paste', null, GREY], '|',
    ['Field Width', () => fieldWidth(th)], ['Hide Fields', () => { hiddenColumns.add(th.dataset.name); showHiddenColumns(); }], ['Unhide Fields', unhideColumns],
    ['Freeze Fields', null, GREY], ['Unfreeze All Fields', null, GREY]];
}
function cellMenu(td) { return [['Cut', null, GREY], ['Copy', () => copyText(td.textContent)], ['Paste', null, GREY], '|', ['Sort Ascending', null, GREY], ['Sort Descending', null, GREY]]; }
function rowMenu(tr) {
  return [['New Record', null, {greyed: true, key: 'Ctrl++', keys: 'Control+Plus'}], ['Delete Record', null, GREY], '|',
    ['Cut', null, GREY], ['Copy', () => copyText([...tr.querySelectorAll('td:not(.row-index)')].map(td => td.textContent).join('\t'))], ['Paste', null, GREY], '|', ['Row Height…', null, GREY]];
}
function datasheetMenu() {
  return [['Query Design', VIEWS.design], ['SQL View', VIEWS.sql], '|', ['Cut', null, GREY], ['Copy', null, GREY], ['Paste', null, GREY], '|',
    ['Font…', null, GREY], ['Datasheet…', null, GREY], ['Unhide Fields', unhideColumns], '|', ['Close', () => confirmUnsaved(newQuery)]];
}
/** Access's Column Width box: a width in pixels, or Best Fit, as wide as the column's widest value. */
function fieldWidth(th) {
  dialog('Column Width', `<label class="prop"><span>Column Width (pixels)</span><input id="fieldWidth" type="number" min="40" max="2000" value="${th.offsetWidth}"></label>`,
    '<button class="btn" id="bestFit">Best Fit</button><button class="btn" data-close>Cancel</button><button class="btn primary" id="widthOk">OK</button>');
  $('widthOk').onclick = () => { setColumnWidth(th, Number($('fieldWidth').value)); closeDialog(); };
  $('bestFit').onclick = () => { setColumnWidth(th, Math.max(...[th, ...columnCells(th)].map(textWidth)) + 2); closeDialog(); };
}
/** How wide a cell's text is, with the cell's padding: what Best Fit makes room for. */
function textWidth(cell) {
  const range = document.createRange(), style = getComputedStyle(cell);
  const handle = cell.querySelector('.col-resize'); // a heading's resize handle sits at its right edge: not text
  range.setStart(cell, 0); range.setEnd(cell, handle ? [...cell.childNodes].indexOf(handle) : cell.childNodes.length);
  return range.getBoundingClientRect().width + parseFloat(style.paddingLeft) + parseFloat(style.paddingRight);
}
/** Columns hidden from the preview, by name, kept for the next run as widths are; Access's Unhide Columns shows them again. */
let hiddenColumns = new Set();
function showHiddenColumns() {
  const table = resultTable();
  for (const th of table?.querySelectorAll('thead th[data-name]') ?? []) {
    const hide = hiddenColumns.has(th.dataset.name);
    th.hidden = hide; columnCells(th).forEach(td => { td.hidden = hide; });
  }
}
function unhideColumns() {
  dialog('Unhide Columns', `<div class="unhide-list">${result.columns.map(c => `<label><input type="checkbox" data-unhide="${esc(c.name)}" ${hiddenColumns.has(c.name) ? '' : 'checked'}> ${esc(c.name)}</label>`).join('')}</div>`,
    '<button class="btn primary" data-close>Close</button>');
  $('dialogBody').onchange = e => { const name = e.target.dataset.unhide; if (e.target.checked) hiddenColumns.delete(name); else hiddenColumns.add(name); showHiddenColumns(); };
}
// ---- The Navigation Pane's menus, as Access's; what would change the database, or Access's groups, is greyed.
const PASTE = {greyed: true, key: 'Ctrl+V', keys: 'Control+V'};
const objectEdits = (rename, remove) => ['|', ['Export', null, GREY], '|', ['Rename', rename, rename ? {} : GREY], ['Hide in this Group', null, GREY], ['Delete', remove, remove ? {} : GREY], '|',
  ['Cut', null, GREY], ['Copy', null, GREY], ['Paste', null, PASTE], '|'];
function paneTableMenu(table) {
  const t = catalog.tables.find(x => Design.sameName(x.qualifiedName, table));
  return [['Open', () => openTable(table)], ['Design View', null, GREY], ...objectEdits(null, null), ['Object Properties', () => dialog(`${t.name} Properties`,
    `<div class="form-row"><label>Name<b>${esc(t.name)}</b></label><label>Type<b>${{TABLE: 'Table', VIEW: 'View'}[t.type]}</b></label><label>In the database as<b>${esc(t.qualifiedName.join('.'))}</b></label></div>`)]];
}
function paneQueryMenu(id) {
  const s = saved.find(x => x.id === id), openIn = view => confirmUnsaved(async () => { await open(id); VIEWS[view](); });
  return [['Open', () => openIn('datasheet')], ['Design View', () => openIn('design')], ['SQL View', () => openIn('sql')], ...objectEdits(() => renameSaved(id), () => deleteSaved(id)), ['Object Properties', () => dialog(`${s.name} Properties`,
    `<div class="form-row"><label>Name<b>${esc(s.name)}</b></label><label>Type<b>Query</b></label><label>Description<b>${esc(s.description || '—')}</b></label><label>Saved<b>Version ${s.version}</b></label></div>`)]];
}
/** Access's Rename: the name is edited where it is; Enter or leaving keeps it, as a new version, and Esc leaves it. */
function renameSaved(id) {
  const label = $('savedQueries').querySelector(`[data-query="${CSS.escape(id)}"] .open-query span`);
  label.contentEditable = 'plaintext-only'; label.focus(); getSelection().selectAllChildren(label);
  let done = false;
  const finish = keep => { if (done) return; done = true; if (keep) track(keepName(id, label.textContent.trim())); else renderSidebar(); };
  label.addEventListener('keydown', e => { if (e.key === 'Enter' || e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); finish(e.key === 'Enter'); } });
  label.addEventListener('blur', () => finish(true));
}
async function keepName(id, name) {
  const s = saved.find(x => x.id === id);
  const refused = !name ? 'A query needs a name.' : saved.some(x => x.id !== id && x.name.toLowerCase() === name.toLowerCase()) ? `There is already a query named ${name}.` : null;
  if (refused || name === s.name) { renderSidebar(); if (refused) toast(refused); return; }
  const r = await server.query(id), u = r.ok ? await server.saveQuery(id, {name, connectionId: r.data.connectionId, sql: r.data.sql, layout: r.data.layout,
    description: r.data.description, baseVersion: r.data.version}) : r;
  if (!u.ok) { renderSidebar(); toast(messageOf(u)); return; }
  if (q.id === id) { q.name = name; q.version = u.data.version; $('queryName').textContent = name; }
  await loadSaved(); toast(`Renamed ${name}.`);
}
/** Access's Delete: asked first, in Access's words; an open query is not deleted, as Access will not delete an open object. */
function deleteSaved(id) {
  const s = saved.find(x => x.id === id);
  if (q.id === id) { toast(`You can't delete the query ${s.name} while it's open. Close it, and then delete it.`); return; }
  dialog('Delete Query', `<p>Do you want to permanently delete the query ${esc(s.name)}? Its versions go with it, and queries that use it as a source will report it missing.</p>`,
    '<button class="btn" data-close>No</button><button class="btn primary" id="confirmDelete">Yes</button>');
  $('confirmDelete').onclick = () => track(remove());
  async function remove() {
    closeDialog();
    const r = await server.deleteQuery(id);
    if (!r.ok) { toast(messageOf(r)); return; }
    demoSession?.owned.delete(id);
    await loadSaved(); toast(`Deleted ${s.name}.`);
  }
}
const SORT_BY = () => [['Sort Ascending', () => { paneSort = 'asc'; renderSidebar(); }], ['Sort Descending', () => { paneSort = 'desc'; renderSidebar(); }]];
function groupMenu(head) {
  const heads = [...document.querySelectorAll('.pane-group-head')];
  return [['Sort By', null, {submenu: SORT_BY()}], ['View By', null, GREY], ['Show all groups', null, GREY], '|', ['Rename', null, GREY], ['Delete', null, GREY], '|',
    ['Expand Group', () => foldGroup(head, true)], ['Collapse Group', () => foldGroup(head, false)], ['Expand All', () => heads.forEach(h => foldGroup(h, true))],
    ['Collapse All', () => heads.forEach(h => foldGroup(h, false))], '|', ['Show Only This Group', null, GREY], ['Hide', null, GREY], ['Unhide', null, GREY], '|', ['Paste', null, PASTE]];
}
function paneMenu() {
  return [['Category', null, GREY], ['Sort By', null, {submenu: SORT_BY()}], ['View By', null, GREY], ['Show all groups', null, GREY], '|', ['Paste', null, PASTE], '|',
    ['Search Bar', () => { $('paneSearch').hidden = !$('paneSearch').hidden; }]];
}
/** Access's Cut, Copy and Paste, as SQL view's text has them; greyed for a list. */
function textMenu(control) {
  const text = isText(control) ? {} : GREY;
  return [['Cut', () => clipCell(control, true), text], ['Copy', () => clipCell(control, false), text], ['Paste', () => pasteCell(control), text]];
}
/** Access's Property Sheet menu: Zoom on a text box, and no builder for Query Studio's properties. */
function propertyMenu(control) { return [['Build…', null, GREY], ['Zoom…', () => zoom(control), isText(control) ? {} : GREY], '|', ...textMenu(control)]; }
/** A document tab's menu, as Access's: save, close, close all, and the object's views. */
const closeAll = () => confirmUnsaved(() => { openTables = []; newQuery(); });
function queryTabMenu() {
  return [['Save', () => save()], ['Close', () => confirmUnsaved(newQuery)], '|', ['Close All', closeAll], '|', ['Design View', VIEWS.design], ['SQL View', VIEWS.sql], ['Datasheet View', VIEWS.datasheet]];
}
function tableTabMenu(key) {
  return [['Save', null, GREY], ['Close', () => closeTable(key)], '|', ['Close All', closeAll], '|', ['Design View', null, GREY], ['Datasheet View', () => showTable(openTables.find(t => t.key === key))]];
}
/** Access's upper pane menu; the query types that change data, Pass-Through and Data Definition are greyed. */
function upperPaneMenu() {
  return [['SQL View', VIEWS.sql], ['Datasheet View', VIEWS.datasheet], '|', ['Show Table…', showAddTables], ['Parameters…', async () => { await compileNow(); showParameters(); }], '|',
    ['Query Type', null, {submenu: [['Select Query', () => $('selectType').click()], ['Crosstab Query', () => { if (!q.crosstab) $('toggleCrosstab').click(); }],
      ['Make Table Query…', null, GREY], ['Update Query', null, GREY], ['Append Query…', null, GREY], ['Delete Query', null, GREY]]}],
    ['SQL Specific', null, {submenu: [['Union', VIEWS.sql], ['Pass-Through', null, GREY], ['Data Definition', null, GREY]]}], '|',
    ['Relationships…', showRelationships], '|', ['Properties…', () => { selectedJoin = null; selectedColumn = null; selectedSource = null; markSelection(); toggleSheet(true); }], '|',
    ['Close', () => confirmUnsaved(newQuery)]];
}
/**
 * Access's field list menu, on the title bar and on each field alike. Open shows a table's or view's rows in its own
 * tab, or opens a saved query and runs it; Design View opens a saved query (Query Studio designs no tables).
 */
function fieldListMenu(alias) {
  const s = q.sources.find(x => x.alias === alias), saved = s.kind === 'query';
  const openSaved = run => confirmUnsaved(async () => { await open(s.table[1]); if (run) VIEWS.datasheet(); });
  return [['Open', () => saved ? openSaved(true) : openTable(s.table)], ['Design View', () => openSaved(false), saved ? {} : GREY],
    ['Size to Fit', () => { Design.sizeToFit(q, alias); markEdited(); renderCards(); }], ['Remove Table', () => removeSource(alias)], '|',
    ['Properties…', () => { selectedSource = alias; selectedJoin = null; selectedColumn = null; markSelection(); toggleSheet(true); }]];
}
/**
 * Access's grid menu, greying what a list or check box cannot do; then Query Studio's Move Column Left and Right, so a
 * column moves from the keyboard (WCAG 2.1.1), which Access does only by dragging its selector bar.
 */
function gridMenu(control) {
  const column = control.closest('[data-column]')?.dataset.column ?? null, text = isText(control) ? {} : GREY;
  return [
    ['Totals', () => { Design.toggleTotals(q); changed(); }, {checked: q.totals}], ['Table Names', () => { tableNames = !tableNames; syncTools(); renderGrid(); }, {checked: tableNames}], '|',
    ['Cut', () => clipCell(control, true), text], ['Copy', () => clipCell(control, false), text], ['Paste', () => pasteCell(control), text], '|',
    ['Build…', () => openBuilder(control), text], ['Zoom…', () => zoom(control), text], '|',
    ['Properties…', () => toggleSheet(true)],
    ...(column ? ['|', ['Move Column Left', () => { Design.moveColumnBy(q, column, -1); changed(); }], ['Move Column Right', () => { Design.moveColumnBy(q, column, 1); changed(); }]] : [])
  ];
}
function setCell(input, text) {
  input.value = text;
  input.dispatchEvent(new Event('input', {bubbles: true})); input.dispatchEvent(new Event('change', {bubbles: true}));
}
/** Cut and Copy take the selected text, or the whole text when nothing is selected; Paste replaces the selection. */
async function clipCell(input, cut) {
  const whole = input.selectionStart === input.selectionEnd, from = whole ? 0 : input.selectionStart, to = whole ? input.value.length : input.selectionEnd;
  if (await copyText(input.value.slice(from, to)) && cut) editText(input, '', from, to);
}
/** Puts text on the clipboard; says so, and answers false, when the browser refuses. */
async function copyText(text) {
  try { await navigator.clipboard.writeText(text); return true; } catch { toast('The clipboard is not available here.'); return false; }
}
async function pasteCell(input) {
  let text;
  try { text = await navigator.clipboard.readText(); } catch { toast('The clipboard is not available here.'); return; }
  editText(input, text, input.selectionStart, input.selectionEnd);
}
function editText(input, text, from, to) {
  input.setRangeText(text, from, to, 'end');
  input.dispatchEvent(new Event('input', {bubbles: true})); input.dispatchEvent(new Event('change', {bubbles: true}));
}
listen(document, 'contextmenu', e => { const menu = menuFor(e.target); if (menu) { e.preventDefault(); openMenu(menu, e.clientX, e.clientY); } });
listen(document, 'keydown', e => {
  if (!(e.key === 'ContextMenu' || (e.key === 'F10' && e.shiftKey))) return;
  const menu = menuFor(document.activeElement); if (!menu) return;
  e.preventDefault();
  const r = menu[1].getBoundingClientRect();
  openMenu(menu, r.left, r.bottom);
});
for (const menu of [$('contextMenu'), $('contextSubmenu')]) {
  menu.addEventListener('click', e => { const item = e.target.closest('[role^=menuitem]'); if (item) chooseItem(menu, item); });
  menu.addEventListener('keydown', e => {
    const items = choosable(menu), i = items.indexOf(document.activeElement), sub = menu === $('contextSubmenu');
    if ((e.key === 'ArrowDown' || e.key === 'ArrowUp') && items.length) { e.preventDefault(); items[(i + (e.key === 'ArrowDown' ? 1 : items.length - 1)) % items.length].focus(); }
    else if (e.key === 'ArrowRight' && document.activeElement.getAttribute('aria-haspopup')) { e.preventDefault(); chooseItem(menu, document.activeElement); }
    else if (sub && (e.key === 'ArrowLeft' || e.key === 'Escape')) { e.preventDefault(); e.stopPropagation(); const from = submenuFrom; closeSubmenu(); from.focus(); }
    else if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); closeMenu(true); }
  });
}
// Pointing at an item with a submenu opens it, and at another item closes it, as in Access.
$('contextMenu').addEventListener('mouseover', e => {
  const item = e.target.closest('[role^=menuitem]');
  if (item && item !== submenuFrom) { if (item.getAttribute('aria-haspopup')) openSubmenu(item); else closeSubmenu(); }
});
listen(document, 'pointerdown', e => { if (!$('contextMenu').hidden && !e.target.closest('#contextMenu, #contextSubmenu')) closeMenu(false); }, true);
// The Field cell's drop-down, as in Access: Alt+Down or ▾ opens it on the cell's own field; the arrow keys move,
// Enter or a click chooses, and Esc or a click elsewhere closes it.
let fieldMenu = null;
function openFieldList(input) {
  const id = input.closest('[data-column]')?.dataset.column, c = q.columns.find(x => x.id === id);
  const choices = Design.fieldChoices(q, c), list = $('fieldList');
  list.innerHTML = choices.map((v, i) => `<div role="option" id="fieldOption${i}" data-index="${i}">${esc(v)}</div>`).join('');
  fieldMenu = {input, id, choices, at: choices.indexOf(input.value)};
  const r = input.closest('.grid-cell').getBoundingClientRect();
  Object.assign(list.style, {left: r.left + 'px', top: r.bottom + 'px', minWidth: r.width + 'px'});
  list.hidden = false; showFieldChoice();
}
function showFieldChoice() {
  $('fieldList').querySelectorAll('[role=option]').forEach((el, i) => { el.classList.toggle('active', i === fieldMenu.at); el.setAttribute('aria-selected', String(i === fieldMenu.at)); });
  $('fieldList').querySelector('.active')?.scrollIntoView({block: 'nearest'});
}
function closeFieldList() { $('fieldList').hidden = true; fieldMenu = null; }
function chooseField(i) {
  const {input, id, choices} = fieldMenu; closeFieldList();
  input.value = choices[i];
  input.dispatchEvent(new Event('change', {bubbles: true}));
  // The grid was drawn again: back to the column's Field cell (the empty column's choice is the last column).
  const column = id ?? q.columns.at(-1).id;
  document.querySelector(`.grid-column[data-column="${CSS.escape(column)}"] [data-row="field"] input`).focus();
}
$('designGrid').addEventListener('click', e => { const drop = e.target.closest('.field-drop'); if (drop) openFieldList(drop.parentElement.querySelector('input')); });
listen(document, 'keydown', e => {
  if (fieldMenu) {
    const moves = {ArrowDown: 1, ArrowUp: -1};
    if (e.key in moves) fieldMenu.at = Math.max(0, Math.min(fieldMenu.choices.length - 1, fieldMenu.at + moves[e.key]));
    else if (e.key === 'Enter' && fieldMenu.at >= 0) { e.preventDefault(); e.stopPropagation(); chooseField(fieldMenu.at); return; }
    else if (e.key === 'Enter' || e.key === 'Escape') closeFieldList();
    else return;
    e.preventDefault(); e.stopPropagation();
    if (fieldMenu) showFieldChoice();
  } else if (e.key === 'ArrowDown' && e.altKey && e.target.matches('#designGrid [data-row="field"] input')) {
    e.preventDefault(); e.stopPropagation(); openFieldList(e.target);
  }
}, true);
$('fieldList').addEventListener('mousedown', e => e.preventDefault()); // the Field cell keeps the focus
$('fieldList').addEventListener('click', e => { const option = e.target.closest('[role=option]'); if (option) chooseField(Number(option.dataset.index)); });
listen(document, 'pointerdown', e => { if (fieldMenu && !e.target.closest('#fieldList, .field-drop')) closeFieldList(); }, true);
// Moving between grid cells, as in Access: F2 switches a cell between editing its text and moving between cells,
// and while moving the arrow keys go to the neighbouring cell. Tab moves along the row; Ctrl+Space selects the column.
let movingInGrid = false;
const ARROWS = new Set(['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown']);
const isText = control => (control.tagName === 'INPUT' && control.type !== 'checkbox') || control.tagName === 'TEXTAREA';
function gridCells() {
  return [...document.querySelectorAll('#designGrid .grid-column')].map(col => [...col.children].slice(1)
    .map(cell => cell.querySelector('input:not(:disabled), select:not(:disabled)')));
}
function moveToCell(control) {
  control.focus();
  if (isText(control)) control.select();
  movingInGrid = true;
}
$('designGrid').addEventListener('pointerdown', () => { movingInGrid = false; });
$('designGrid').addEventListener('keydown', e => {
  const control = e.target.closest('.grid-cell:not(.head) input, .grid-cell:not(.head) select'); if (!control) return;
  if (e.key === 'F2' && !e.shiftKey) {
    e.preventDefault();
    movingInGrid = !movingInGrid;
    if (isText(control)) { if (movingInGrid) control.select(); else control.setSelectionRange(control.value.length, control.value.length); }
    return;
  }
  // A letter chooses in a list, each key on its own as in Access's grid (the browser would join quick keys into one search).
  if (control.tagName === 'SELECT' && /^[a-z]$/i.test(e.key) && !e.ctrlKey && !e.altKey && !e.metaKey) {
    e.preventDefault();
    const i = Design.itemByLetter([...control.options].map(o => o.text), control.selectedIndex, e.key);
    if (i >= 0 && i !== control.selectedIndex) { control.selectedIndex = i; control.dispatchEvent(new Event('change', {bubbles: true})); }
    return;
  }
  if (e.key === ' ' && e.ctrlKey) {
    e.preventDefault();
    selectedColumn = control.closest('[data-column]').dataset.column; selectedJoin = null; selectedSource = null; markSelection();
    return;
  }
  // Ctrl+Up and Ctrl+Down go to the first and last row, as in Access, whether editing or moving.
  const key = e.key === 'Tab' ? (e.shiftKey ? 'Shift+Tab' : 'Tab')
    : e.ctrlKey && (e.key === 'ArrowUp' || e.key === 'ArrowDown') ? 'Ctrl+' + e.key
    : movingInGrid && ARROWS.has(e.key) ? e.key : null;
  if (!key) return;
  const cells = gridCells(), col = cells.findIndex(c => c.includes(control)), at = {col, row: cells[col].indexOf(control)};
  const to = Design.moveInGrid(cells.map(c => c.map(Boolean)), at, key);
  if (to) { e.preventDefault(); moveToCell(cells[to.col][to.row]); }
  // From the last cell, Tab goes to the empty column, where a field is typed; from there it leaves the grid.
  else if (key === 'Tab') { if (control.dataset.blank == null) { e.preventDefault(); document.querySelector('.grid-column.blank input').focus(); } }
  else if (key !== 'Shift+Tab') e.preventDefault(); // while moving, a key with nowhere to go does nothing
});
// ---- Overtype, as in Access: Insert switches every text box between inserting and replacing what follows the
// cursor. Shift+Insert (paste) and Ctrl+Insert (copy) keep their meaning. Text made by composing (accents typed
// with dead keys, input methods) goes in as usual.
let overtype = false, overtyping = false;
const typable = el => el.matches?.('textarea, input:not([type=checkbox]):not([type=radio])');
listen(document, 'keydown', e => {
  if (e.key !== 'Insert' || e.shiftKey || e.ctrlKey || e.altKey || e.metaKey || !typable(e.target)) return;
  overtype = !overtype;
  $('overtypeStatus').textContent = overtype ? 'Overtype' : '';
  document.body.classList.toggle('overtype', overtype);
});
listen(document, 'beforeinput', e => {
  const el = e.target;
  if (!overtype || overtyping || e.inputType !== 'insertText' || !e.data || !typable(el)) return;
  e.preventDefault();
  el.setSelectionRange(el.selectionStart, overtypeEnd(el.value, el.selectionStart, el.selectionEnd, e.data.length));
  overtyping = true;
  document.execCommand('insertText', false, e.data); // the browser's own edit, so Ctrl+Z undoes it
  overtyping = false;
});
// A grid column is resized at its header's edge, by dragging or the arrow keys; a double-click fits it to its text, as in Access.
const measure = document.createElement('canvas').getContext('2d');
function sizeGridColumn(id, width) {
  Design.setColumnWidth(q.columns.find(c => c.id === id), width);
  $('designGrid').style.gridTemplateColumns = gridTemplate(q); markEdited();
}
function fitGridColumn(col) {
  let need = 60;
  for (const el of col.querySelectorAll('.column-name, input:not([type=checkbox]), select')) {
    const style = getComputedStyle(el);
    measure.font = style.font;
    const text = el.tagName === 'SELECT' ? el.options[el.selectedIndex].text : el.value ?? el.textContent;
    need = Math.max(need, measure.measureText(text).width + col.offsetWidth - el.clientWidth + parseFloat(style.paddingLeft) + parseFloat(style.paddingRight) + 4);
  }
  sizeGridColumn(col.dataset.column, need);
}
let gridColumnDrag = null;
$('designGrid').addEventListener('pointerdown', e => {
  const edge = e.target.closest('.col-resize'); if (!edge || e.button !== 0) return;
  e.preventDefault(); edge.setPointerCapture(e.pointerId);
  const col = edge.closest('[data-column]');
  gridColumnDrag = {id: col.dataset.column, x: e.clientX, w: col.offsetWidth};
});
$('designGrid').addEventListener('pointermove', e => { if (gridColumnDrag) sizeGridColumn(gridColumnDrag.id, gridColumnDrag.w + e.clientX - gridColumnDrag.x); });
const endGridColumnDrag = () => { gridColumnDrag = null; };
$('designGrid').addEventListener('pointerup', endGridColumnDrag); $('designGrid').addEventListener('pointercancel', endGridColumnDrag);
$('designGrid').addEventListener('dblclick', e => { const edge = e.target.closest('.col-resize'); if (edge) fitGridColumn(edge.closest('[data-column]')); });
$('designGrid').addEventListener('keydown', e => {
  const edge = e.target.closest('.col-resize'); if (!edge || (e.key !== 'ArrowLeft' && e.key !== 'ArrowRight')) return;
  e.preventDefault();
  const col = edge.closest('[data-column]');
  sizeGridColumn(col.dataset.column, col.offsetWidth + (e.key === 'ArrowRight' ? 10 : -10));
});
/**
 * Adds the column typed into the blank column. The input is emptied first: redrawing the grid removes
 * it while focused, which fires its change event, and that must not add the column a second time.
 */
function addTyped(input) {
  const text = input.value;
  input.value = '';
  if (!Design.addTypedColumn(q, text)) return;
  changed();
  requestAnimationFrame(() => document.querySelector('.grid-column.blank input')?.focus());
}
/**
 * Access's Zoom box (Shift+F2): the cell's text in a large box for long expressions. OK puts it back as
 * if typed, so the cell updates the design as usual; Cancel leaves the cell. Either way the cell has focus again.
 */
const ZOOM_FAMILIES = [['inherit', 'Standard'], ['monospace', 'Monospace'], ['serif', 'Serif']];
// ---- Expression Builder, as Access's: the expression above, operator buttons, and three lists that work together.
let functionsCache = null, lastGridInput = null;
async function builderFunctions() {
  if (functionsCache?.id !== conn.id) { const r = await server.functions(conn.id); functionsCache = {id: conn.id, groups: r.ok ? r.data : []}; }
  return functionsCache.groups;
}
const BUILDER_BUTTONS = ['+', '-', '*', '/', '||', '=', '<>', '<', '>', '<=', '>=', 'AND', 'OR', 'NOT', 'LIKE', '(', ')'];
async function openBuilder(input) {
  const functions = await builderFunctions(), cell = cellOf(input);
  dialog('Expression Builder', `<textarea id="builderText" rows="4" spellcheck="false" aria-label="Expression"></textarea>
    <div class="builder-ops">${BUILDER_BUTTONS.map(o => `<button class="btn" data-insert="${esc(o === '(' || o === ')' ? o : ` ${o} `)}">${esc(o)}</button>`).join('')}</div>
    <div class="builder-lists"><div id="builderElements" role="listbox" aria-label="Expression Elements"></div><div id="builderCategories" role="listbox" aria-label="Expression Categories"></div><div id="builderValues" role="listbox" aria-label="Expression Values"></div></div>`,
    '<button class="btn" data-close>Cancel</button><button class="btn primary" id="builderOk">OK</button>');
  const text = $('builderText'); text.value = input.value;
  let element = null, category = null;
  // A double-click inserts at the cursor; a function's first «placeholder» is selected, to be typed over.
  const insert = s => {
    const at = text.selectionStart; text.value = text.value.slice(0, at) + s + text.value.slice(text.selectionEnd); text.focus();
    const [from, to] = s.includes('«') ? Design.placeholderAt(text.value, at + s.indexOf('«')) : [at + s.length, at + s.length];
    text.setSelectionRange(from, to);
  };
  const list = (id, items, chosen, click, double) => {
    $(id).innerHTML = items.map(v => `<div role="option" class="${v === chosen ? 'active' : ''}" aria-selected="${v === chosen}">${esc(v)}</div>`).join('');
    [...$(id).children].forEach((el, i) => { el.onclick = () => click(items[i]); if (double) el.ondblclick = () => double(items[i]); });
  };
  const show = () => {
    const source = element && !['Functions', 'Constants', 'Operators'].includes(element);
    list('builderElements', Design.builderElements(q), element, v => { element = v; category = null; show(); });
    list('builderCategories', element ? Design.builderCategories(q, functions, element) : [], category, v => { category = v; show(); },
      source ? v => insert(Design.builderInsert(functions, element, v)) : null);
    list('builderValues', category ? Design.builderValues(functions, element, category) : [], null, () => {},
      v => insert(Design.builderInsert(functions, element, category, v)));
  };
  show();
  for (const b of document.querySelectorAll('.builder-ops button')) b.onclick = () => insert(b.dataset.insert);
  text.onclick = () => { const p = Design.placeholderAt(text.value, text.selectionStart); if (p) text.setSelectionRange(p[0], p[1]); };
  $('dialog').addEventListener('close', () => cell()?.focus(), {once: true});
  $('builderOk').onclick = () => { const value = text.value.replace(/\s*\n\s*/g, ' '); closeDialog(); setCell(cell(), value); };
  text.focus();
}
function zoomable(el) { return !!el.matches?.('#designGrid input:not([type=checkbox]):not(:disabled)'); }
/** Finds a grid cell's input again after the grid is drawn anew, as dialogs that edit a cell need. */
function cellOf(input) {
  if (!input.closest('#designGrid')) return () => input; // a property's box stays where it is
  const column = input.closest('[data-column]')?.dataset.column, row = input.closest('[data-row]').dataset.row;
  return () => column ? document.querySelector(`.grid-column[data-column="${CSS.escape(column)}"] [data-row="${row}"] input`) : document.querySelector('.grid-column.blank input');
}
function zoom(input) {
  const cell = cellOf(input);
  dialog('Zoom', `<label class="prop">${esc(input.getAttribute('aria-label'))}<textarea id="zoomText" rows="6" spellcheck="false"></textarea></label>
    <div class="zoom-font"><button class="btn" id="zoomFont" aria-expanded="false">Font…</button><span id="zoomFontPanel" hidden><select id="zoomFontFamily" aria-label="Font">${ZOOM_FAMILIES.map(([v, l]) => `<option value="${v}">${l}</option>`).join('')}</select><select id="zoomFontSize" aria-label="Size">${[12, 14, 16, 18, 20, 24].map(n => `<option ${n === 14 ? 'selected' : ''}>${n}</option>`).join('')}</select></span></div>`,
    '<button class="btn" data-close>Cancel</button><button class="btn primary" id="zoomOk">OK</button>');
  // Access's Zoom box has a Font button, and keeps the font chosen for the next Zoom.
  const font = () => { $('zoomText').style.fontFamily = $('zoomFontFamily').value; $('zoomText').style.fontSize = $('zoomFontSize').value + 'px'; };
  const kept = JSON.parse(localStorage.getItem('qs.zoomFont') || 'null');
  if (kept) { $('zoomFontFamily').value = kept.family; $('zoomFontSize').value = kept.size; font(); }
  $('zoomFont').onclick = () => { $('zoomFontPanel').hidden = false; $('zoomFont').setAttribute('aria-expanded', 'true'); $('zoomFontFamily').focus(); };
  $('zoomFontPanel').onchange = () => { font(); localStorage.setItem('qs.zoomFont', JSON.stringify({family: $('zoomFontFamily').value, size: $('zoomFontSize').value})); };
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
  ['gridSection', () => document.querySelector('#designGrid [data-row="field"] input')]];
const paneFocus = new Map();
listen(document, 'focusin', e => { const pane = PANES.find(([id]) => $(id).contains(e.target)); if (pane) paneFocus.set(pane[0], e.target); });
function nextPane(step) {
  const shown = PANES.filter(([id]) => $(id).checkVisibility());
  if (!shown.length) return; // only Design view has panes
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
$('insertRow').onclick = () => { Design.insertCriteriaRow(q, criteriaRow); changed(); };
$('insertColumn').onclick = () => { Design.insertColumn(q, selectedColumn); changed(); };
$('deleteColumn').onclick = () => { Design.removeColumn(q, selectedColumn); selectedColumn = null; changed(); };
$('deleteRow').onclick = () => { criteriaRow = Design.deleteCriteriaRow(q, criteriaRow); changed(); };
$('toggleTotals').onclick = () => { Design.toggleTotals(q); changed(); };
$('toggleCrosstab').onclick = () => { Design.toggleCrosstab(q); changed(); };
$('selectType').onclick = () => { if (q.crosstab) { Design.toggleCrosstab(q); changed(); } };
$('topValues').onchange = () => { Object.assign(q, Design.readTopValues($('topValues').value)); changed(false); };
$('propTopValues').onchange = () => {
  const top = Design.readTopValues($('propTopValues').value);
  if (!top) { toast('Top Values is a number of rows, a percentage such as 25%, or All.'); $('propTopValues').value = Design.topValuesText(q); return; }
  Object.assign(q, top); changed(false);
};
$('propUnique').onchange = () => { Design.setUniqueValues(q, $('propUnique').value === 'yes'); changed(false); };
$('propUniqueRecords').onchange = () => { Design.setUniqueRecords(q, $('propUniqueRecords').value === 'yes'); changed(false); };
$('propColumnHeadings').onchange = () => { q.columnHeadings = Design.readColumnHeadings($('propColumnHeadings').value); changed(false); };
// Fill from data puts the headings read from the data in the property, to be edited: they are read again first.
$('fillHeadings').onclick = async () => {
  q.columnHeadings = []; changed(false);
  const r = await compileNow();
  if (r?.ok && r.data.columnHeadings) { q.columnHeadings = r.data.columnHeadings; changed(false); }
};
$('propOutputAll').onchange = () => { q.outputAllFields = $('propOutputAll').value === 'yes'; changed(false); };
// Double-clicking a value with a drop-down list moves it to the list's next value, as in Access's property sheet.
for (const list of document.querySelectorAll('#propertySheet select')) {
  list.addEventListener('dblclick', () => {
    list.selectedIndex = (list.selectedIndex + 1) % list.options.length;
    list.dispatchEvent(new Event('change', {bubbles: true}));
  });
}
$('toggleTableNames').onclick = () => { tableNames = !tableNames; syncTools(); renderGrid(); };
$('propDescription').oninput = () => { q.description = $('propDescription').value; markEdited(); };
$('propertiesButton').onclick = () => toggleSheet(); $('closeSheet').onclick = () => toggleSheet(false);
$('parametersButton').onclick = () => track(compileNow().then(showParameters));
$('addTable').onclick = showAddTables; $('addJoin').onclick = () => showNewJoin();
$('resetLayout').onclick = () => { Design.arrange(q); markEdited(); renderCards(); };
$('importSql').onclick = () => {
  if (demoSession) {
    const products = catalog.tables.find(t => t.name === 'Products').qualifiedName.map(p => '"' + p.replaceAll('"', '""') + '"').join('.');
    return track(importSql(new File(['SELECT * FROM ' + products + ';'], 'Product list.sql')));
  }
  $('importSqlFile').click();
};
// Emptied once read, so that choosing the same file again imports it again.
$('importSqlFile').onchange = e => { const file = e.target.files[0]; e.target.value = ''; if (file) importSql(file); };
$('runQuery').onclick = run;
$('saveQuery').onclick = () => save();
$('newQuery').onclick = () => {
  dialog('New query', `<p>Start a query in <strong>${esc(conn.name)}</strong>.</p>
    <div class="add-list">
      <button id="startDesign">${ico('table')}<span><strong>Design view</strong><small>Choose tables and add fields to the grid.</small></span></button>
      <button id="startSql">${ico('query')}<span><strong>SQL view</strong><small>Write a SELECT statement.</small></span></button>
    </div>`, '<button class="btn" data-close>Cancel</button>');
  $('startDesign').onclick = () => { closeDialog(); confirmUnsaved(newQuery); };
  $('startSql').onclick = () => {
    closeDialog();
    confirmUnsaved(() => { load(freshQuery()); editQuerySql(); });
  };
  $('startDesign').focus();
};
function editQuerySql() {
  $('addTables').hidden = true;
  openSqlEditor();
}
$('optionsButton').onclick = showOptions;
// A column's properties change how the results show it, not the SQL: the results are drawn again at once.
for (const [id, key, read] of [['propCaption', 'caption', v => v], ['propColumnDescription', 'description', v => v], ['propFormat', 'format', v => v],
  ['propDecimals', 'decimals', v => v === '' ? '' : Number(v)]]) {
  $(id).onchange = () => { Design.setColumnProp(q.columns.find(c => c.id === selectedColumn), key, read($(id).value)); markEdited(); if (result) showResult(); };
}
// The toolbar's Builder works on the grid cell last used, if it is still there, or else the empty column.
$('designGrid').addEventListener('focusin', e => { if (zoomable(e.target)) lastGridInput = e.target; });
$('builderButton').onclick = () => track(openBuilder(lastGridInput?.isConnected ? lastGridInput : document.querySelector('.grid-column.blank input')));
// A selected card's Alias property renames the source; the server rewrites the cells that name it.
$('propSourceAlias').onchange = async () => {
  const from = selectedSource, to = $('propSourceAlias').value;
  const r = await server.renameSource(conn.id, Design.designJson(q), from, to);
  if (!r.ok) { toast(messageOf(r)); $('propSourceAlias').value = from; return; }
  Design.renameSource(q, from, to, r.data.design);
  selectedSource = to; picked = null; changed();
};
$('historyButton').onclick = () => track(history());
// ---- The ribbon's tabs, as Access's: a click, or Left and Right on a tab, chooses one; Query Design while a query is open.
const RIBBON_TABS = [...document.querySelectorAll('#ribbon [role=tab]')];
function chooseTab(tab) {
  for (const t of RIBBON_TABS) { const on = t === tab; t.setAttribute('aria-selected', String(on)); t.tabIndex = on ? 0 : -1; $(t.getAttribute('aria-controls')).hidden = !on; }
}
for (const t of RIBBON_TABS) {
  t.onclick = () => chooseTab(t);
  t.addEventListener('keydown', e => {
    if (e.key !== 'ArrowRight' && e.key !== 'ArrowLeft') return;
    e.preventDefault();
    const next = RIBBON_TABS[(RIBBON_TABS.indexOf(t) + (e.key === 'ArrowRight' ? 1 : RIBBON_TABS.length - 1)) % RIBBON_TABS.length];
    chooseTab(next); next.focus();
  });
}
// Home's Clipboard works on the text box last used, as Access's works on the current one.
let lastText = null;
listen(document, 'focusin', e => { if (e.target.matches('input:not([type=checkbox]), textarea')) lastText = e.target; });
function textCommand(act) { if (lastText?.isConnected) act(lastText); else toast('Click in a text box first, then choose the command.'); }
/** Database Tools' Relationships: the database's foreign keys between the query's tables, read-only, as they are the database's. */
function showRelationships() {
  const lines = new Set(q.sources.flatMap(s => s.fields.filter(f => f.references).flatMap(f => q.sources
    .filter(t => t.kind !== 'query' && Design.sameName(t.table, f.references.table))
    .map(t => `${t.alias}.${f.references.column} → ${s.alias}.${f.name}, one to many`))));
  dialog('Relationships', lines.size ? `<p>The database's foreign keys between this query's tables; they are changed in the database.</p><ul class="relationships">${[...lines].map(l => `<li class="relationship">${esc(l)}</li>`).join('')}</ul>`
    : '<p>No foreign keys join this query\'s tables.</p>');
}
const COMMANDS = {
  view: switchView, views: button => viewList(button),
  cut: () => textCommand(input => clipCell(input, true)), copy: () => textCommand(input => clipCell(input, false)), paste: () => textCommand(pasteCell),
  refresh: () => $('refreshCatalog').click(), save: () => save(), new: () => confirmUnsaved(newQuery), export: exportSql, relationships: showRelationships
};
for (const b of document.querySelectorAll('[data-command]')) b.onclick = () => COMMANDS[b.dataset.command](b);
// The Navigation Pane's groups fold up at their headers, as Access's do.
function foldGroup(head, open) { head.setAttribute('aria-expanded', String(open)); $(head.getAttribute('aria-controls')).hidden = !open; }
for (const head of document.querySelectorAll('.pane-group-head')) head.onclick = () => foldGroup(head, head.getAttribute('aria-expanded') !== 'true');
// « shuts the Navigation Pane to a narrow bar and » opens it, as Access's shutter does; kept in the browser.
function shutNavPane(shut) {
  document.querySelector('.nav-pane').classList.toggle('shut', shut);
  const label = shut ? 'Open the Navigation Pane' : 'Shut the Navigation Pane';
  Object.assign($('shutter'), {textContent: shut ? '»' : '«', title: label}); $('shutter').setAttribute('aria-label', label); $('shutter').setAttribute('aria-expanded', String(!shut));
  if (!demoSession) localStorage.setItem('qs.navShut', String(shut));
}
$('shutter').onclick = () => shutNavPane($('shutter').getAttribute('aria-expanded') === 'true');
shutNavPane(localStorage.getItem('qs.navShut') === 'true');
// ---- Backstage view, as Access's File tab: a page over the workspace that opens on Info; Back or Esc returns.
let backstageOpener;
function backstage(from, item) {
  window.QueryStudioDemo.close();
  backstageOpener = from;
  $('backstage').hidden = false;
  document.querySelector('.app').inert = true;
  $('fileTab').setAttribute('aria-expanded', 'true');
  backstagePage(item.dataset.page);
  item.focus();
}
function closeBackstage() {
  if ($('backstage').hidden) return;
  resetHistory();
  $('backstage').hidden = true;
  document.querySelector('.app').inert = false;
  $('fileTab').setAttribute('aria-expanded', 'false');
  backstageOpener.focus();
}
function backstagePage(id) {
  resetHistory();
  showRecentProjects();
  for (const b of document.querySelectorAll('.bs-item[data-page]')) { const on = b.dataset.page === id; b.setAttribute('aria-current', on ? 'page' : 'false'); $(b.dataset.page).hidden = !on; }
  $('infoName').textContent = q.name; $('infoConnection').textContent = `${conn.name} · ${conn.dialect}`; $('infoDescription').textContent = q.description || '';
  $('historyCard').hidden = !q.id;
  updateFileSave();
  // Moving focus out of the SQL editor can start an asynchronous parse.
  applyingSql?.then(updateFileSave);
  $('openDatabases').innerHTML = databaseList(conn.id);
  $('openList').innerHTML = savedQueriesHtml(saved, q.id);
}
function updateFileSave() {
  const draft = sqlDraft(), empty = !hasQueryContent();
  $('fileSaveStatus').textContent = draft ? 'Finish your SQL edits before saving.'
    : empty ? 'Add a field or enter SQL before saving this query.'
    : dirty ? 'Unsaved changes. Choose Save query to keep your edits.'
    : `Version ${q.version} saved.`;
}
$('fileTab').onclick = () => backstage($('fileTab'), $('infoItem'));
$('backstageBack').onclick = closeBackstage;
$('backstage').addEventListener('keydown', e => {
  e.stopPropagation(); // the designer's shortcuts must not act behind File
  if (e.key === 'Escape') { e.preventDefault(); closeBackstage(); }
  if (e.key === 'Tab') {
    const buttons = [...$('backstage').querySelectorAll('button:enabled')].filter(b => b.getClientRects().length);
    const first = buttons[0], last = buttons.at(-1);
    if (e.target === (e.shiftKey ? first : last)) { e.preventDefault(); (e.shiftKey ? last : first).focus(); }
  }
});
for (const b of document.querySelectorAll('.bs-item[data-page]')) b.onclick = () => backstagePage(b.dataset.page);
// New, Save, Close and Options leave Backstage as they act; History's versions open a query, which leaves it too.
$('backstage').addEventListener('click', e => { if (e.target.closest('#newQuery, #backstageSave, #changeConnection, #optionsButton')) closeBackstage(); }, true);
$('backstageSave').onclick = async () => {
  // File can take focus from an edited SQL statement before the server finishes parsing it.
  if (applyingSql) await applyingSql;
  if (sqlDraft()) {
    dialog('Save query', '<p>Fix the SQL before saving. Your edits are still in the editor.</p>',
      '<button class="btn" data-close>Cancel</button><button class="btn primary" id="fixSql">Edit SQL</button>');
    $('fixSql').onclick = () => { closeDialog(); setView('sql'); $('sqlEditor').focus(); };
  } else if (hasQueryContent()) {
    save();
  } else if (q.sources.length) {
    dialog('Save query', '<p>Double-click a field on a table to add it to the query, then save again.</p>',
      '<button class="btn" data-close>Cancel</button><button class="btn primary" id="chooseFields">Choose fields</button>');
    $('chooseFields').onclick = () => {
      closeDialog(); setView('design');
      $('cards').querySelector('.table-field')?.focus();
    };
  } else {
    dialog('Save query', '<p>This query is empty. Add tables and fields or write SQL, then save the query.</p>',
      '<button class="btn" data-close>Cancel</button><button class="btn" id="writeSqlToSave">Write SQL</button><button class="btn primary" id="addTablesToSave">Add tables</button>');
    $('addTablesToSave').onclick = () => { closeDialog(); setView('design'); showAddTables(); };
    $('writeSqlToSave').onclick = () => { closeDialog(); editQuerySql(); };
  }
};
// Open lists the databases first, as Access's Open does: another opens as the start screen opens one, once unsaved
// changes are dealt with; the one open stays as it is.
$('openDatabases').addEventListener('click', e => {
  const b = e.target.closest('[data-connection]');
  if (b) {
    closeBackstage();
    if (b.dataset.connection !== conn.id) confirmUnsaved(() => useConnection(b.dataset.connection));
  }
});
// The database's name in the title bar leads to the same list.
$('databaseName').onclick = () => backstage($('databaseName'), $('openItem'));
$('openList').addEventListener('click', e => { const row = e.target.closest('[data-query]'); if (row) { closeBackstage(); confirmUnsaved(() => track(open(row.dataset.query))); } });
// The status bar's view buttons and the View button's list switch views, as Access's do.
for (const b of document.querySelectorAll('[data-view]')) b.onclick = VIEWS[b.dataset.view];
// The View button is split, as Access's: a click switches between Design view and Datasheet view, its arrow lists the views.
function switchView() { VIEWS[shownView === 'design' ? 'datasheet' : 'design'](); }
function viewList(from) { const r = from.getBoundingClientRect(); openMenu([[['Design View', VIEWS.design], ['SQL View', VIEWS.sql], ['Datasheet View', VIEWS.datasheet]], from], r.left, r.bottom); }
$('viewButton').onclick = switchView; $('viewMenu').onclick = () => viewList($('viewMenu'));
$('sqlCode').addEventListener('click', openSqlEditor);
$('sqlCode').addEventListener('keydown', e => { if (e.key === 'Enter') { e.preventDefault(); openSqlEditor(); } });
$('sqlEditor').addEventListener('keydown', e => {
  if ((e.ctrlKey || e.metaKey) && e.key === 'Enter') { e.preventDefault(); e.stopPropagation(); applySql(); }
  if (e.key === 'Escape') { e.preventDefault(); closeSqlEditor(); }
});
$('sqlEditor').addEventListener('input', () => { session.changed('draft'); clearTimeout(liveTimer); liveTimer = setTimeout(liveSql, 400); });
// Leaving the editor applies it; opening its shortcut menu does not leave it.
$('sqlEditor').addEventListener('blur', e => { if (editingSql && !e.relatedTarget?.closest('#contextMenu')) applySql(); });
$('copySql').onclick = copySql; $('exportSql').onclick = exportSql;
$('helpButton').onclick = help;
$('queryName').addEventListener('input', () => { q.name = $('queryName').textContent.trim().slice(0, 200) || 'Untitled query'; markEdited(); });
$('queryName').addEventListener('blur', () => { $('queryName').textContent = q.name; });
$('queryName').addEventListener('keydown', e => { if (e.key === 'Enter') { e.preventDefault(); e.target.blur(); } });
$('dialog').addEventListener('click', e => { if (e.target.closest('[data-close]')) closeDialog(); });
$('addTables').addEventListener('click', e => { if (e.target.closest('[data-close-pane]')) closeAddTables(); });
$('addTables').addEventListener('keydown', e => { if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); closeAddTables(); } });
// A table is dragged from the pane into the upper pane, as from Access's.
$('pickList').addEventListener('dragstart', e => { const box = e.target.closest('.pick').querySelector('[data-pick]'); e.dataTransfer.setData('application/x-qs-table', JSON.stringify(Design.tableName(box.dataset.pick, box.dataset.pickSchema))); });
document.querySelectorAll('[data-pick-tab]').forEach(t => t.onclick = () => { pickTab = t.dataset.pickTab; renderPicks(); });
$('pickSearch').addEventListener('input', renderPicks);
$('addPicked').onclick = addPicked;
// Double-clicking a source adds it at once and leaves the pane open, as Access's Show Table does.
$('pickList').addEventListener('dblclick', e => { const p = e.target.closest('.pick')?.querySelector('input'); if (p) addSource(pickSource(p)); });
// A resized card's field list scrolls, and its join lines follow (scroll events do not bubble).
$('cards').addEventListener('scroll', drawJoins, true);
listen(document, 'keydown', e => {
  if (!conn) return;
  const typing = e.target.closest?.('input, textarea, select, [contenteditable]');
  if ($('openingDatabase').open || projectProgress.open) return;
  if (connectionDialog.open) return;
  const modal = $('dialog').open;
  if ((e.ctrlKey || e.metaKey) && e.key === 'Enter' && !modal) { e.preventDefault(); run(); }
  else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 's' && !modal) { e.preventDefault(); if (project) saveProject(); else save(); }
  else if (e.key === 'F4') { e.preventDefault(); toggleSheet(); }
  else if (e.key === 'F2' && e.shiftKey && !modal && zoomable(e.target)) { e.preventDefault(); zoom(e.target); }
  else if (e.key === 'F2' && e.ctrlKey && !modal && zoomable(e.target)) { e.preventDefault(); openBuilder(e.target); }
  else if (e.key === 'F6' && !modal) { e.preventDefault(); nextPane(e.shiftKey ? -1 : 1); }
  else if (e.key === 'Escape' && picked && !modal) pick(null, []);
  else if (e.key === 'Delete' && !typing && !modal) {
    if (selectedJoin != null) { Design.removeJoin(q, selectedJoin); selectedJoin = null; changed(); }
    else if (selectedColumn) { Design.removeColumn(q, selectedColumn); selectedColumn = null; changed(); }
    else if (selectedSource) removeSource(selectedSource);
  }
});
// The tour owns only IDs returned by its own POSTs. Never infer ownership from names or list differences.
const paneGroups = () => [...document.querySelectorAll('.pane-group-head')];
function tidy() {
  opening++; $('openingDatabase').close(); connectionDialog.close(); closeBackstage(); closeDialog(); closeMenu(false); closeFieldList();
  toggleSheet(false); $('addTables').hidden = true; $('toast').classList.remove('visible');
  clearTimeout(liveTimer); liveSeq++; closeSqlEditor();
  clearTimeout(compileTimer); compileTimer = null; revision++; running = null;
}
function resetParameters(values) {
  for (const name of Object.keys(parameterValues)) delete parameterValues[name];
  Object.assign(parameterValues, values);
}
async function keepWorkspace() {
  await applyingSql;
  await queue;
  await compiling;
  // Keep the original model and rendered preview locally. Restoring must work even if the server is down.
  const editor = $('sqlEditor');
  const kept = {needsCompile: !!compileTimer, connections, conn, catalog, saved, q, dirty, tableNames, compiled, diagnostics, result,
    selectedJoin, selectedColumn, selectedSource, picked, criteriaRow, paneSort, sheetTab, movingInGrid,
    shownView, openTables, shownTable, pickTab, editingSql, draft: editor.value, original: editor.dataset.original,
    search: $('tableSearch').value, pickSearch: $('pickSearch').value, addHidden: $('addTables').hidden,
    sheetHidden: $('propertySheet').hidden, ribbon: RIBBON_TABS.find(t => t.getAttribute('aria-selected') === 'true'),
    shut: $('shutter').getAttribute('aria-expanded') === 'false', folded: paneGroups().map(h => h.getAttribute('aria-expanded') === 'false'),
    options: {...options}, parameters: {...parameterValues}, widths: resultWidths, hidden: hiddenColumns,
    contents: ['queryStatus', 'resultsView', 'resultCount', 'resultLimit', 'sqlCode', 'sqlLines', 'tableRows']
      .map(id => [id, [...$(id).childNodes]])};
  demoSession = {owned: new Set(), unsaved: dirty || sqlDraft(), project};
  project = null; server = serverFor(null); showProject();
  connections = connections.filter(isSample);
  return kept;
}
// A Stop can arrive between sending a save and receiving its ID. Finish these actions before switching workspaces.
const pending = new Set();
function track(action) {
  pending.add(action);
  action.finally(() => pending.delete(action));
  return action;
}
async function restoreWorkspace(kept) {
  await Promise.all([...pending, applyingSql, compiling]);
  tidy();
  const failures = [];
  for (const id of demoSession.owned) {
    const r = await server.deleteQuery(id);
    if (!r.ok) failures.push('Could not remove demo query ' + id + '.');
  }
  project = demoSession.project; server = serverFor(project?.workspace);
  demoSession = null; showProject();
  ({connections, conn, saved, q, dirty, tableNames, result, selectedJoin, selectedColumn, selectedSource, picked,
    criteriaRow, paneSort, sheetTab, movingInGrid, openTables, pickTab, widths: resultWidths, hidden: hiddenColumns} = kept);
  Object.assign(options, kept.options); resetParameters(kept.parameters);
  shutNavPane(kept.shut); paneGroups().forEach((h, i) => foldGroup(h, !kept.folded[i]));
  if (!conn) { showStart(); return failures; }
  $('startCard').hidden = true; document.querySelector('.app').inert = false;
  $('databaseName').textContent = conn.name; $('dialectLabel').textContent = conn.dialect;
  $('tableSearch').value = kept.search; $('pickSearch').value = kept.pickSearch; $('runLabel').textContent = 'Run';
  setCatalog(kept.catalog); chooseTab(kept.ribbon); setView(kept.shownView);
  $('propertySheet').hidden = kept.sheetHidden; $('addTables').hidden = kept.addHidden;
  render(); markSelection(); renderPicks(); showCompiled(kept.compiled, kept.diagnostics); mark();
  for (const [id, children] of kept.contents) $(id).replaceChildren(...children);
  if (kept.editingSql) {
    openSqlEditor(); $('sqlEditor').value = kept.draft; $('sqlEditor').dataset.original = kept.original;
  }
  if (kept.shownTable) showTable(kept.shownTable);
  if (kept.needsCompile) scheduleCompile();
  return failures;
}
installDemo({
  connections: () => connections,
  busy: () => !!running || pending.size > 0,
  keep: keepWorkspace,
  fresh: async id => {
    await Promise.all([...pending, applyingSql, compiling]);
    tidy(); Object.assign(options, DEFAULT_OPTIONS); resetParameters({});
    paneSort = null; sheetTab = 'general'; movingInGrid = false; resultWidths = new Map(); hiddenColumns = new Set();
    shutNavPane(false); paneGroups().forEach(h => foldGroup(h, true));
    return useConnection(id, {automatic: true});
  },
  restore: restoreWorkspace,
}, signal);
listen(window, 'beforeunload', e => { if (dirty || sqlDraft() || project?.changed || demoSession?.unsaved) { e.preventDefault(); e.returnValue = ''; } });
listen(window, 'pagehide', e => {
  const active = project || demoSession?.project;
  if (active && !e.persisted) serverFor(active.workspace).closeProject();
});
listen(window, 'resize', () => { if (conn) { updateCanvasSize(); drawJoins(); mark(); } });
session.onDispose(() => {
  controller.abort();
  opening++;
  clearTimeout(compileTimer);
  clearTimeout(liveTimer);
  window.QueryStudioDemo.close();
  delete window.QueryStudioDemo;
  document.body.replaceWith(initial);
});
return bootstrap();
}
