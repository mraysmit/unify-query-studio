import {createChoices} from './choices.js';
import {createGrid} from './grid.js';
import {suspension} from './suspension.js';
import {createSql, exportText} from './sql.js';
import {commands} from './projections/commands.js';
import {transition} from '../editor/transition.js';
import * as Design from '../editor/design.js';
import {createPreview, tableKey} from './preview.js';
import {chooserOptions, connectionList, formModel, isSample, recentIds} from './projections/connections.js';
import {visits, sendFile, finishRegistration} from './connections.js';
import {createLibrary} from './library.js';
import * as Projects from './documents.js';

import {sqlOfFile,queryNameOfFile} from '../contracts/text.js';

function freeze(value) {
  if (value && typeof value === 'object' && !Object.isFrozen(value)) {
    for (const child of Object.values(value)) freeze(child);
    Object.freeze(value);
  }
  return value;
}

export function createWorkspace(session,services,screen) {
  const {messageOf,parameterError} = services;
  const {uuid, signal, preferences: prefs, files, schedule, cancel, recall} = services;

  let demoSession = null;
  let connections = [], conn = null, catalog = {tables: []}, saved = [];
  let q = Design.blank(), dirty = false, compiled = null, diagnostics = [], compiling = Promise.resolve();

  let result = null;
  let parameterValues = Object.create(null);

  const {toast,form,showStart,closeBackstage,closeDialog,showAddTables,renderSidebar,clearResults,
    mark,render,showSql,openSqlEditor,closeSqlEditor,sqlDraft,projectError,busyProject} = screen;
  function display() {
    const empty = group && !selected && !demoSession;
    screen.showTabs?.(group && !demoSession ? {active:selected?.key ?? null,items:tabs.map(tab=>{
      const current = tab === selected;
      return {key:tab.key,name:current ? q.name : tab.q.name,dirty:current ? dirty || sqlDraft() : tab.dirty || tab.draft};
    })} : null);
    screen.update(freeze({
      q,saved,catalog,dirty,compiled,diagnostics,result,demoSession:!!demoSession,
      conn:conn && {name:conn.name,id:conn.id,dialect:conn.dialect},
      project:project && {name:project.name,changed:project.changed,downloadPending:project.downloadPending},
      options:{...options}, actions:commands({project:!!project,canSave:!!conn && !empty}), content:hasQueryContent()
    }));
  }
  function showProject() { display(); screen.showProject(); }
  function showCompiled(answer,problems) {
    compiled = answer; diagnostics = problems; display(); screen.showCompiled();
  }
  let editor, group, selected, tabs = [];
  /** A project or tour never attaches an editor to the suspended standalone tabs. */
  function createEditor() {
    if (!conn) return;
    const owner = project || demoSession ? server.workspace?.(conn.id,uuid) : group;
    return server.editor?.(conn.id,uuid,options.outputAllFields,owner);
  }
  function rememberDraft(token) {
    if (!project && !demoSession) prefs.rememberDraft?.(token);
  }
  function serverFor(workspace, expectedId, attempt) {
    return services.server({workspace, expectedId, attempt, unreachable: () => {
      if (!signal.aborted) toast('The server could not be reached, or your session has ended. Reload the page to sign in again.');
    }});
  }
  let project = null, server = serverFor(null), reconnect = null;
  const choices = createChoices(session,()=>({api:server,connection:conn?.id,catalog,query:q}),
    ()=>screen.renderGrid(), response=>toast(messageOf(response)));
  const library = createLibrary(session, () => server, uuid);

  // ---- Connections ----
  let canAdd = false, canOpen = false, account = null;
  const connectionVisits = visits();
  function recentFiles() {
    return account && !demoSession ? recentIds(connections, prefs.recent()) : null;
  }
  function rememberFile(id) {
    const recent = recentFiles();
    if (recent) prefs.saveRecent(recentIds(connections, [id, ...recent]));
  }
  function databaseList(current) {
    return connectionList(connections, current, canOpen, recentFiles());
  }
  async function bootstrap() {
    const [r, policy] = await Promise.all([server.connections(), server.personal()]);
    if (signal.aborted) return;
    canAdd = policy.ok && policy.data.enabled;
    account = policy.ok ? policy.data.historyScope : null;
    if (prefs.use(account)) {
      Object.assign(options, DEFAULT_OPTIONS, prefs.options());
      screen.arrange({panels:prefs.panels(),collapsed:prefs.collapsed()});
    }
    connections = r.ok ? r.data : [];
    const choices = chooserOptions(connections, canAdd);
    canOpen = choices.visible;
    form.configure(choices);
    // A cancelled automatic reopen should immediately reveal the chooser, even if the server is still busy.
    display(); showStart();
    const last = prefs.lastConnection();
    if (last && connections.some(c => c.id === last)) await useConnection(last, {automatic: true});
  }

  function handleConnection(intent) {
    const {type, key} = intent;
    switch (type) {
      case 'connection.type': return form.update(formModel(key, connections, canAdd, !!demoSession));
      case 'connection.file': {
        const file = intent.file;
        if (file) form.setName(file.name.replace(/\.[^.]+$/, '').slice(0, 100));
        return;
      }
      case 'connection.dismiss':
        if (reconnect) { reconnect.resolve(null); reconnect = null; }
        return;
      case 'connection.clearRecent':
        if (demoSession) return;
        prefs.saveRecent(null);
        screen.refreshRows();
        return;
      case 'connection.forgetRequested': return askForget(key);
      case 'connection.submit': return submitConnection(intent);
      case 'connection.openRequested': return chooseConnection(key);
    }
  }
  function chooseConnection(id) {
    closeBackstage();
    if (!conn) return useConnection(id);
    if (id !== conn.id) return confirmWorkspace(() => useConnection(id));
  }
  async function submitConnection({key, name, postgres, file:input}) {
    const choice = formModel(key, connections, canAdd, !!demoSession);
    if (!choice.enabled) return;
    if (choice.sample) {
      form.close();
      return chooseConnection(key);
    }
    const candidate = reconnect;
    const file = choice.sqlite && input;
    const prepare = async () => {
      form.progress('Checking the connection…');
      const attempt = candidate?.attempt || uuid();
      const registration = serverFor(candidate?.workspace || project?.workspace, candidate?.id, attempt);
      const response = await (choice.sqlite
        ? sendFile(registration, name, file, uuid, percent => form.progress('Uploading SQLite file… ' + percent + '%'))
        : registration.postgres({name, ...postgres}));
      if (signal.aborted) return;
      form.progress('');
      if (!response.ok) {
        form.error(messageOf(response));
        if (!candidate) await registration.abort(attempt);
        return;
      }
      const added = response.data;
      if (candidate) {
        reconnect = null;
        form.close(() => candidate.resolve(added));
        return;
      }
      form.close();
      closeBackstage();
      const available = connections.filter(c => c.id !== added.id).concat(added);
      if (!await useConnection(added.id, {available, attempt})) await registration.abort(attempt);
    };
    if (candidate || !conn) return prepare();
    const outcome = await confirmWorkspace(prepare);
    if (outcome?.status === 'cancelled') { form.close(); closeBackstage(); }
  }

  async function askForget(id) {
    const name = connections.find(c => c.id === id).name;

    if (!await screen.forget(name)) return;
    const response = await server.forget(id);
    closeDialog();
    if (!response.ok) { toast('Could not forget the connection. Please try again.'); return; }
    connections = connections.filter(c => c.id !== id);
    if (account) prefs.saveRecent(recentFiles());

    if (conn) screen.backstagePage('openPage'); else showStart();
  }
  let publishing = false, openingId = 0;

  async function recoverGrid(api, id, token, current, retryable, shared) {
    const active = api.editor(id,uuid,false,shared);
    if (!await active.resume(token,retryable) || !current()) return;
    const view = active.current();
    if (shared && !view.grid && !view.queryId) return {query:Design.blank(),active};
    if (!view.grid || (!shared && !view.dirty)) return;
    const {design,lastColumn,description,title,sqlOnly} = view.grid;
    const layout = view.dirty ? view.grid.layout : view.draft?.layout;
    const saved = shared && view.queryId && !view.dirty && await api.query(view.queryId);
    const name = view.dirty && title || view.name || title;
    const target = {...Design.blank(),id:view.queryId,version:view.version || null,description:description || '',
      drift:saved?.data?.drift || view.drift || [],...(name ? {name} : {})};
    const hydrated = await sqlWorkflow.hydrate(design,target,current,{api,connection:id},undefined,lastColumn);
    if (!current()) return;
    if (hydrated.status !== 'design') return retryable();
    const query = hydrated.query;
    query.sqlOnly = sqlOnly ?? null;
    if (saved && sqlOnly) {
      const parsed = await api.parse(id,sqlOnly.sql);
      if (!parsed.ok) query.sqlOnly = {...sqlOnly,reason:messageOf(parsed)};
    }
    // A layout is by column ID once the query has been edited, and by position as it was saved.
    const positions = layout?.byId && query.columns.map(c=>layout.byId[c.id]);
    const placed = transition(query,'placeCards',positions ? {sources:layout.sources,
      columns:positions.map(p=>p?.width),columnProps:positions.map(p=>p?.props)} : layout).query;
    // Abandon an interrupted prompt, keeping the draft and leaving saved history untouched.
    if (view.prompt && !await applyEditor(active,{action:'CANCEL'})) return retryable();
    return {query:placed,active};
  }

  async function restoreTabs(api,id,token,current,retryable,shared) {
    const [owner,chosen=owner] = token.split('/');
    const restored = await shared.restore(owner);
    if (!restored.ok) {
      if (!restored.status || restored.status >= 500) retryable();
      return;
    }
    const entries = [];
    for (const summary of restored.data.editors) {
      const item = await recoverGrid(api,id,owner+'/'+summary.id,current,retryable,shared);
      if (!item) return;
      const view = item.active.current();
      if (!view.grid?.title && !view.name) item.query = {...item.query,name:untitled(entries)};
      entries.push({key:summary.id,q:item.query,editor:item.active,dirty:view.pendingSql?.baseDirty ?? view.dirty,
        draft:!!view.pendingSql,preview:newPreview()});
    }
    return {entries,active:entries.find(t=>t.key===chosen) || entries[0]};
  }

  async function useConnection(id, {automatic = false, destination = project, available = connections, attempt, current = () => !signal.aborted} = {}) {
    const opening = ++openingId;
    const next = available.find(c => c.id === id);

    screen.opening(next.name,!!demoSession);
    const api = attempt ? serverFor(destination?.workspace, null, attempt) : destination === project ? server : serverFor(destination.workspace);
    const outcome = await connectionVisits.open(api, id);
    if (!current() || outcome.status === 'cancelled' || !screen.isOpening()) return;
    if (attempt && outcome.status === 'opened') {
      publishing = true;
      screen.publishing(true);
      try {
        const status = await finishRegistration(api, attempt);
        if (!current() || status !== 'committed') {
          screen.opened();
          toast(status === 'unknown' ? 'Could not confirm registration. Reload before trying again.' : 'The connection was not opened.');
          return;
        }
      } finally {
        publishing = false;
        screen.publishing(false);
      }
    }
    const token = automatic && !destination && !demoSession && api.editor && prefs.draftId?.();
    const stillOpening = () => openingId === opening && current() && screen.isOpening();
    let retry = false;
    const shared = !destination && !demoSession && api.workspace?.(id,uuid);
    const recovered = token && outcome.status === 'opened' && await (shared ? restoreTabs : recoverGrid)(api,id,token,stillOpening,()=>{retry=true;},shared);
    if (!stillOpening()) return;
    // Keep the old editors inaccessible until their atomic close has finished.
    if (outcome.status === 'opened' && !demoSession && group) {
      publishing = true;
      screen.publishing(true);
      try {
        if (!await releaseTabs(tabs)) { screen.opened(); return; }
      } finally {
        publishing = false;
        screen.publishing(false);
      }
    }
    screen.opened();
    if (outcome.status === 'failed') {
      const {failure} = outcome;
      if (!conn && !demoSession) prefs.rememberConnection(null);
      if (failure.status) toast(messageOf(failure));
      return;
    }
    if (!demoSession) {
      group = shared && !recovered && token ? api.workspace(id,uuid) : shared;
      selected = null;
      tabs = [];
    }
    // Commit only after both reads succeeded. Give each visit its own identity, even on returning to the same database.
    connections = available;
    session.visit(id);
    conn = {...next};
    if (!demoSession) {
      if (destination !== project) activate(destination);
      if (project) {
        if (!project.connections.some(c => c.id === id)) project.connections.push(conn);
        if (project.activeConnection !== id) { project.activeConnection = id; projectChanged(); }
      } else prefs.rememberConnection(id);
      if (!automatic && !isSample(conn)) rememberFile(id);
    }

    preview.cancel();
    catalog = outcome.catalog;
    saved = visibleQueries(outcome.queries);
    display(); screen.connected();
    if (recovered && shared) {
      tabs = recovered.entries;
      if (recovered.active) {
        await selectTab(recovered.active);
        if (sqlDraft()) toast('Recovered unfinished SQL. Apply it or press Escape to discard the text.');
        else if (dirty) toast('Recovered your unsaved query.');
      } else emptyWindow();
    } else if (recovered) {
      screen.tableNames(options.showTableNames);
      load(recovered.query,recovered.active,true);
      const pending = recovered.active.current().pendingSql;
      if (pending) {
        await compiling;
        if (recovered.active !== editor || !current()) return;
        screen.restoreSql(pending.text);
        toast('Recovered unfinished SQL. Apply it or press Escape to discard the text.');
      } else toast('Recovered your unsaved query.');
    } else {
      load(freshQuery());
      if (retry) {
        prefs.rememberDraft(token);
        toast('Could not retrieve your draft. Reload to retry before starting a new query.');
      } else if (token) toast('The previous draft could not be reopened.');
    }
    screen.markSelection();
    if (!automatic) showAddTables();
    return true;
  }
  function visibleQueries(list) {
    return list.filter(s => s.connectionId === conn.id && (!demoSession || demoSession.owned.has(s.id)));
  }

  async function loadCatalog() {
    const source = conn;
    const r = await server.catalog(source.id);
    if (source !== conn) return false;
    if (!r.ok) { if (r.status) toast(messageOf(r)); return false; }
    catalog=r.data; display(); screen.setCatalog();
    renderSidebar();
    return true;
  }
  async function loadSaved() {
    projectChanged();
    const r = await library.list();
    if (r.status === 'failed') { toast(messageOf(r.response)); return; }
    if (r.status !== 'listed') return;
    saved = visibleQueries(r.items); display();
    renderSidebar();
  }
  function catalogTable(source) { return catalog.tables.find(t => Design.sameName(t.qualifiedName, source.table)) || null; }

  function load(query, active = createEditor(), recovered = false) {
    if (group && !demoSession && active && selected?.editor !== active) {
      selected = {key:active.current()?.id || uuid(),editor:active,preview:newPreview()};
      tabs.push(selected);
      preview = selected.preview;
    }
    if (!demoSession && !project) prefs.rememberDraft?.(recovered ? active.token() : null);
    if (metadataTimer != null) cancel(metadataTimer);
    metadataTimer = null;
    grid.reset();
    editor = active;
    sqlWorkflow.reset();
    session.replaceEditor();
    parameterValues = recall(demoSession ? 'demo' : account, project?.workspace, conn?.id,
      query.id || session.snapshot().editor);

    q = query; dirty = recovered && (active.current().pendingSql?.baseDirty ?? active.current().dirty); compiled = null; diagnostics = []; result = null;
    if (group && !demoSession && active?.token()) prefs.rememberDraft(active.token());
    preview.cancel(); display(); screen.resetEditor(); compileNow();
  }
  function untitled(entries = tabs) {
    const used = new Set(entries.map(t=>t === selected ? q.name : t.q.name));
    let name = 'Untitled query';
    for (let n=2; used.has(name); n++) name = 'Untitled query ' + n;
    return name;
  }
  // Finish the old editor's writes before reusing the canvas. Draft text may still be invalid SQL.
  async function readyToLeave() {
    if (saving) await saving;
    // The receipt belongs to this editor. Keep it selected so Save can reconcile the original request.
    if (library.unresolved()) { toast('Save not confirmed. Save again to check the original request.'); return false; }
    if (applyingSql) await applyingSql;
    if (!await flushGrid() || !await storeChanges()) return false;
    if (sqlDraft() && editor.current()?.pendingSql?.text !== screen.draft()) {
      checkpoint();
      if (!await flushGrid() || grid.behind()) return false;
    }
    const opened = await editor.ensure();
    if (!opened.ok) { toast(messageOf(opened)); return false; }
    return true;
  }
  function rememberTab() {
    if (!selected) return;
    Object.assign(selected,{q,dirty,draft:sqlDraft(),compiled,diagnostics,result,parameterValues,visuals:screen.captureVisuals()});
  }
  async function selectTab(tab) {
    if (!tab || tab === selected) return;
    if (selected && !await readyToLeave()) return;
    rememberTab();
    selected = tab;
    preview = tab.preview;
    editor = tab.editor;
    if (!tab.visuals) {
      load(tab.q,editor,true);
      const text = editor.current().pendingSql?.text;
      if (text != null) { await compiling; screen.restoreSql(text); }
      else if (editor.current().draft?.layout?.view === 'sql') { await compiling; openSqlEditor(); }
      return;
    }
    grid.reset(); sqlWorkflow.reset(); session.replaceEditor();
    ({q,dirty,compiled,diagnostics,result,parameterValues}=tab);
    prefs.rememberDraft(editor.token());
    closeSqlEditor(); display();
    screen.restoreVisuals(tab.visuals);
    screen.running(preview.running());
    if (tab.outcome) { presentRun(tab.outcome); tab.outcome = null; }
    compileNow();
  }
  function emptyWindow() {
    selected = null; editor = null;
    preview = newPreview();
    sqlWorkflow.reset(); grid.reset(); session.replaceEditor();
    q = Design.blank(); dirty = false; compiled = null; diagnostics = []; result = null;
    closeSqlEditor(); display(); screen.resetEditor();
    prefs.rememberDraft(group.current().id+'/');
  }
  async function releaseTabs(entries) {
    const closing = entries.map(t=>t.editor.current()).filter(Boolean).map(({id,revision})=>({id,revision,discard:true}));
    if (closing.length) {
      const reply = await group.close(closing);
      if (!reply.ok || reply.data.unsaved.length) {
        toast(reply.ok ? 'A query changed. Reload before closing.' : messageOf(reply));
        return false;
      }
    }
    for (const t of entries) t.preview.cancel();
    return true;
  }
  async function confirmTabs(entries) {
    if (selected && !await readyToLeave()) return false;
    for (const tab of entries) {
      if (tab !== selected && !tab.dirty && !tab.draft) continue;
      await selectTab(tab);
      if (tab !== selected) return false;
      const answer = await confirmUnsaved(()=>true);
      if (answer !== true && !answer?.value) return false;
    }
    return true;
  }
  async function confirmWorkspace(action) {
    if (!group || demoSession) return confirmUnsaved(action);
    if (await confirmTabs(tabs)) return action();
    return {status:'cancelled'};
  }
  async function closeQuery(key) {
    if (!group || demoSession) return beginQuery(key);
    const all = key === 'all';
    const entries = all ? tabs : tabs.filter(t=>t.key===(key || selected.key));
    if (!await confirmTabs(entries) || !await releaseTabs(entries)) return;
    const index = tabs.indexOf(selected);
    tabs = tabs.filter(t=>!entries.includes(t));
    if (all) screen.closeTables();
    if (!tabs.length) return emptyWindow();
    if (!tabs.includes(selected)) {
      selected = null;
      await selectTab(tabs[Math.min(index,tabs.length-1)]);
    } else display();
  }
  function edit(kind,...args) {
    const next = transition(q,kind,...args);
    q = next.query; display();
    return next.value;
  }
  function markEdited(kind = 'layout') {
    session.changed(kind);
    dirty = true; display();
  }
  /** Shows a query the server already holds as unsaved work. */
  function loadUnsaved(query, active) {
    load(query,active);
    markEdited();
    if (active) rememberDraft(active.token());
  }
  const grid = createGrid(session,()=>({api:server,connection:conn?.id,query:q,editor,
    typeOf:source=>catalogTable(source)?.type}), (query,kind)=>{
    if (editor?.current?.()?.grid) rememberDraft(editor.token());
    q = query;
    invalidate();
    if (['setCriteria','column','declareParameter','setUniqueValues','setUniqueRecords','setTop','setHeadings','setOutputAll'].includes(kind)) screen.syncTools();
    else render();
  }, response=>{ toast(messageOf(response)); render(); }, ()=>rememberDraft(editor.token()), state=>screen.syncDraft?.(state));
  session.onDispose(grid.reset);

  let metadataTimer;
  function checkpoint(defer = false) {
    if (!editor) return;
    if (metadataTimer != null) cancel(metadataTimer);
    metadataTimer = null;
    if (defer) {
      metadataTimer = schedule(()=>checkpoint(),250);
      return;
    }
    return grid.checkpoint(sqlDraft() ? screen.draft() : undefined);
  }
  async function flushGrid(quiet = false) {
    if (metadataTimer != null) checkpoint();
    if (await grid.ready()) return true;
    if (!quiet) toast('Retry the pending changes before continuing.');
    return false;
  }
  /** Save, Run and New work on the server's copy of the query, so it must have every change first. */
  async function storeChanges() { return !grid.behind() || !!await checkpoint(); }
  function userEdit(kind,...args) {
    if (kind === 'addTypedColumn' && !args[0].trim()) return null;
    if (grid.handles(kind)) return conn ? grid.submit(kind,args) : null;
    const next = transition(q,kind,...args);
    q = next.query;
    markEdited();
    checkpoint(kind === 'metadata');
    return next.value;
  }
  function invalidate() {
    result = null; markEdited('semantic'); preview.cancel(); clearResults('Query changed · run to refresh');
    scheduleCompile();
  }

  // ---- Compiling: the SQL tab and the marks on the design ----
  const sqlWorkflow = createSql(() => {
    const {visit,editor,semantic} = session.snapshot();
    return {api:server, connection:conn?.id, query:q, owner:visit + '/' + editor, semantic,
      typeOf:source => catalogTable(source)?.type};
  }, schedule, cancel);
  function scheduleCompile() { sqlWorkflow.scheduleCompile(compileNow); }
  function compileNow() { compiling = compile(); return compiling; }
  async function compile() {
    const r = await sqlWorkflow.compile(grid);
    if (!r) return null;
    if (r.empty) {
      showCompiled(null, []);
      showSql(q.sqlOnly?.sql ?? (q.sources.length ? '-- Add fields to the grid: double-click a field on a card.' : '-- Add a table to begin your query, or click here and type SQL.'));
      mark(); return null;
    }
    showCompiled(r.ok ? r.data : null, r.ok ? [] : (r.data?.diagnostics || [{element: 'design', message: messageOf(r)}]));
    showSql(r.ok ? r.data.targetSql : (r.data?.canonicalSql || '-- The design has a problem: see the marked elements.'));
    mark();
    return r;
  }

  function addSource(request, position) {
    return userEdit('addSource',{...request,autoJoin:options.autoJoin},position);
  }

  let applyingSql = null;
  function applySql() {
    applyingSql ??= applyEditedSql().finally(() => { applyingSql = null; });
    return applyingSql;
  }
  async function revertSql(close = true) {
    sqlWorkflow.stopTyping();
    const active = editor, draft = session.snapshot().draft;
    if (grid.pending() && !await flushGrid()) return;
    if (active !== editor || draft !== session.snapshot().draft) return;
    if (active?.current?.()?.pendingSql) {
      const response = await active.send({action:'REVERT_SQL'});
      if (active !== editor) return;
      if (!response.ok) { toast(messageOf(response)); return; }
      rememberDraft(group || response.data.dirty ? active.token() : null);
      if (draft !== session.snapshot().draft) return;
    }
    if (close) closeSqlEditor();
    if (conn) compileNow();
  }
  async function applyEditedSql(live = false) {
    if ((metadataTimer != null || grid.pending()) && !await flushGrid(live)) {
      // Keep text typed during the outage behind the write whose acknowledgement is missing.
      if (sqlDraft()) checkpoint();
      return;
    }
    const sql = screen.draft();
    if (live && (!screen.editing() || applyingSql)) return;
    if (sql === screen.original()) return revertSql(!live);
    if (!sql.trim()) {
      diagnostics = [{element:'sql',message:'Enter a query or press Escape to return to the design.'}];
      display(); mark(); checkpoint(); return;
    }
    const outcome = await sqlWorkflow.parse(sql,live);
    if (outcome.status === 'stale' || !screen.editing() || screen.draft() !== sql) return;
    if (outcome.status === 'failed' || outcome.status === 'advice') {
      const r = outcome.response;
      diagnostics = r ? r.data?.diagnostics || [{element:'sql',message:messageOf(r)}]
        : [{element:'sql',message:outcome.query.sqlOnly.reason + ' Press Ctrl+Enter to keep the query as SQL only.'}];
      display(); mark(); checkpoint(); return;
    }
    const applied = query => {
      // Text typed since then is not applied yet, so its editor stays open.
      if (live || screen.draft() !== sql) screen.acceptSql(sql);
      else closeSqlEditor();
      q = query;
      invalidate(); render();
    };
    if (!editor) return applied(outcome.query);
    return grid.replace(sql,held=>applied(replaced(held,outcome.query.sources)));
  }
  /** The open query with the design the server now holds. Cards the user has placed stay where they are. */
  function replaced({design,lastColumn,sqlOnly},cards) {
    if (sqlOnly) return transition(q,'options',{sqlOnly}).query;
    const places = new Map(q.sources.map(({alias,x,y})=>[alias,{x,y}]));
    return transition(q,'applyDesign',design,cards.map(card=>({...card,...places.get(card.alias)})),lastColumn).query;
  }
  async function copySql() {
    if ((metadataTimer != null || grid.pending()) && !await flushGrid()) return;
    await compileNow();
    const sql = exportText(q,compiled)?.text;
    if (!sql) { toast('There is no SQL yet: add fields, or fix the marked problems.'); return; }
    try { await files.clipboard.writeText(sql); toast('SQL copied to the clipboard.'); } catch { toast('The clipboard is not available here. Use Export to download the SQL.'); }
  }
  async function exportSql() {
    if ((metadataTimer != null || grid.pending()) && !await flushGrid()) return;
    await compileNow();
    const file = exportText(q,compiled);
    if (!file) { toast('There is no SQL yet: add fields, or fix the marked problems.'); return; }
    files.download(file.name, file.text + '\n', 'application/sql');
  }
  /**
   * A .sql file opens as a new query named after the file. Its SQL fills the canvas and grid, or the
   * query is SQL only, as edited SQL is. A file
   * with no SQL, or SQL that cannot be read, says why before anything is asked, and the open query stays.
   */
  async function importSql(file) {
    const owner = sqlWorkflow.scope();
    const sql = sqlOfFile(await files.readText(file));
    if (!owner.current()) return;
    if (!sql) { toast(`${file.name} has no SQL.`); return; }
    const candidate = {...freshQuery(),name:queryNameOfFile(file.name)};
    const outcome = await sqlWorkflow.parse(sql,false,candidate);
    if (outcome.status === 'stale') return;
    if (outcome.status === 'failed') { toast(`${file.name} could not be read as a query: ${messageOf(outcome.response)}`); return; }
    const importQuery = async () => {
      if (!owner.current()) return;
      const active = createEditor();
      const kept = await active?.edit({sql,title:candidate.name});
      if (!owner.current()) return;
      if (kept && !kept.ok) { toast(messageOf(kept)); return; }
      if (group && !demoSession) rememberTab();
      loadUnsaved(outcome.query,active);
    };
    if (!group || demoSession) return confirmUnsaved(importQuery);
    if (!selected || await readyToLeave()) return importQuery();
  }

  function newPreview() {
    return createPreview(() => {
      const {visit,editor,semantic} = session.snapshot();
      return {api:server,connection:conn?.id,owner:group && !demoSession ? visit : [visit,editor,semantic].join('/')};
    },uuid,parameterError);
  }
  let preview = newPreview();
  session.onDispose(()=>{ preview.cancel(); preview.leaveTable(); for (const tab of tabs) tab.preview.cancel(); });
  session.onDispose(()=>{ if (metadataTimer != null) cancel(metadataTimer); });

  async function run() {
    const origin = editor;
    if ((metadataTimer != null || grid.pending()) && !await flushGrid()) return;
    if (preview.running()) {
      preview.cancel();
      screen.running(false);
      clearResults('Preview cancelled');
      return;
    }
    if (screen.editing()) await applySql();
    if (sqlDraft()) { toast('Fix the SQL before running.'); return; }
    await compileNow();
    if (editor !== origin) return;
    const sql = q.sqlOnly ? q.sqlOnly.sql : compiled?.canonicalSql;
    const refused = diagnostics.length ? diagnostics.map(d => d.message).join(' ') : !sql ? 'Add fields to the grid first.' : null;
    if (refused) { screen.setView('datasheet'); screen.showRunError(refused); return; }
    const active = editor;
    if (active && !await storeChanges()) return;
    const source = preview, tab = selected;
    const outcome = await source.query({sql,parameters:q.sqlOnly ? [] : compiled.parameters,types:q.parameterTypes,
      submit:active ? request => active.run(request) : undefined},
      async (p,reason) => {
        const memory = parameterValues;
        const answer = await screen.askParameter(p,reason,memory[p.name]);
        if (answer !== undefined) memory[p.name] = answer;
        return answer;
      },() => { screen.setView('datasheet'); screen.running(true); });
    if (source !== preview) {
      if (tab && tabs.includes(tab)) tab.outcome = outcome;
      return;
    }
    presentRun(outcome);
  }
  function presentRun(outcome) {
    if (!preview.running()) screen.running(false);
    if (outcome.status === 'failed') screen.showRunError(messageOf(outcome.response));
    if (outcome.status === 'rows') { result = outcome.data; display(); screen.displayRows(result); }
  }

  async function savableSql() {
    if ((metadataTimer != null || grid.pending()) && !await flushGrid()) return null;
    if (screen.editing()) await applySql();
    if (sqlDraft()) { toast('Fix the SQL before saving.'); return null; }
    await compileNow();
    if (q.sqlOnly) return q.sqlOnly.sql;
    if (diagnostics.length || !compiled) { toast(diagnostics.length ? 'Fix the marked problems before saving.' : 'Add fields to the grid before saving.'); return null; }
    return compiled.canonicalSql;
  }
  let saving;
  function save() {
    if (!saving) saving = track(saveQuery().finally(() => { saving = null; }));
    return saving;
  }
  async function saveQuery() {
    const target = session.snapshot().editor;
    const view = screen.view() === 'sql' ? 'sql' : null;
    const sql = await savableSql();
    if (sql == null || session.snapshot().editor !== target) return false;
    const active = editor, captured = session.snapshot();
    const unchanged = () => {
      const now = session.snapshot();
      return active === editor && now.editor === target && now.edit === captured.edit && now.draft === captured.draft;
    };
    if (active && !library.unresolved()) {
      if (active.prompt() && !await applyEditor(active,{action:'CANCEL'})) return false;
      if (!unchanged() || !await storeChanges() || !unchanged()) return false;
      if (!q.id && !await applyEditor(active,{action:'SAVE'})) return false;
    }
    if (!unchanged()) return false;
    if (active ? active.prompt() === 'NAME' && !library.unresolved() : !q.id) {
      const name = await screen.askName();
      if (!name || !unchanged()) {
        if (active) await applyEditor(active,{action:'CANCEL'});
        return false;
      }
      return persist(null,sql,name,view);
    }
    return persist(q.id, sql, q.name, view);
  }
  /** An acknowledgement advances only its own document and never clears a newer edit. */
  async function persist(id, sql, name, view) {
    const owner = demoSession, target = session.snapshot().editor, originalName = q.name;
    const result = await library.write(id, {name, connectionId:conn.id, sql, layout:Design.layout(q, view),
      description:q.description, ...(id ? {baseVersion:q.version} : {})},editor,!id && q.id ? 'SAVE_AS' : 'SAVE');
    if (!id && result.id) owner?.owned.add(result.id);
    if (!result.current || session.snapshot().editor !== target) return false;
    if (result.status === 'unknown') {
      toast('Save not confirmed. Save again to check the original request.');
      return false;
    }
    if (result.status === 'failed') {
      const r = result.response;
      if (r.status === 409 && r.data?.current) {
        const current = r.data.current;
        const choice = await screen.conflict(current.author,current.version);
        if (choice === 'newer') await open(current.id);
        if (choice === 'copy') return persist(null,sql,q.name + ' (copy)',view);
      }
      else toast(messageOf(r));
      return false;
    }
    edit('metadata',{id:result.id, version:result.version, name:q.name === originalName ? result.name : q.name});
    dirty = result.dirty;
    if (!dirty && editor) rememberDraft(group ? editor.token() : null);
    display();
    if (group && !demoSession && id) await refreshDependents(id);
    await loadSaved();
    if (session.snapshot().editor !== target || dirty || sqlDraft()) return false;
    if (!id) render();
    toast(id ? 'Saved version ' + q.version + '.' : 'Saved ' + q.name + '.');
    stayIn(view);
    return true;
  }
  async function refreshDependents(id) {
    const uses = source=>source.kind === 'query' && source.table[1] === id;
    const affected = tabs.filter(t=>t !== selected && t.q.sources.some(uses));
    if (!affected.length) return;
    const updated = await server.addSource(conn.id,null,{query:id});
    if (!updated.ok) { toast(messageOf(updated)); return; }
    for (const tab of affected) {
      const sources = tab.q.sources.map((s,i)=>uses(s) ? Design.sourceOf(s,updated.data.fields,i,s) : s);
      tab.q = {...tab.q,sources};
    }
  }
  /** Saved in SQL view, the query stays in it, as in Access: the editor opens again on the SQL as saved. */
  function stayIn(view) { if (view === 'sql') openSqlEditor(); }

  async function open(id, version, replace = true) {
    const database = conn;
    const shared = group && !demoSession;
    const existing = shared && tabs.find(t=>(t === selected ? q : t.q).id===id);
    if (existing && !replace) {
      if (existing !== selected) return selectTab(existing);
      if (applyingSql) await applyingSql;
      if (!sqlDraft() && screen.view() === 'sql') openSqlEditor();
      return;
    }
    if (shared && selected && !existing && !await readyToLeave()) return;
    const candidate = existing ? editor : createEditor();
    if (existing && candidate.current().dirty && !await applyEditor(candidate,{action:'NEW'})) return;
    const read = await library.read(id, version, candidate);
    if (read.status !== 'opened' && shared && shared === group) {
      if (existing && candidate.prompt()) await applyEditor(candidate,{action:'CANCEL'});
      if (!existing && candidate.current()) await group.close([{id:candidate.current().id,revision:candidate.current().revision}]);
    }
    if (read.status === 'superseded') return;
    if (read.status === 'unavailable') { toast('The saved query could not be opened.'); return; }
    if (read.status === 'failed') { toast(messageOf(read.response)); return; }
    if (read.status === 'missing') { toast('Version ' + version + ' is no longer available.'); return; }
    const view = read.view;
    let query = {...Design.blank(), id: view.id, version: view.version, name: view.name, description: view.description || '', drift: view.drift};
    const parsed = await read.api.parse(database.id, view.sql);
    if (!read.valid()) return;
    // The server's own grid, whose column IDs later edits name. Projects and demos have only what the SQL means.
    const {design,lastColumn,sqlOnly} = view.grid ?? {...parsed.data,
      sqlOnly:parsed.data?.design ? null : {sql:view.sql, reason:parsed.data?.reason || messageOf(parsed)}};
    if (sqlOnly) query.sqlOnly = sqlOnly;
    else {
      const outcome = await sqlWorkflow.hydrate(design,query,read.valid,sqlWorkflow.scope(),parsed.data?.fields,lastColumn);
      if (outcome.status === 'stale') return;
      if (outcome.status === 'design') query = outcome.query;
      else query.sqlOnly = {sql:view.sql,reason:messageOf(outcome.response)};
    }
    if (database !== conn || !read.valid()) return;
    if (shared && !existing) rememberTab();
    (version == null ? load : loadUnsaved)(transition(query,'placeCards',view.layout).query,candidate);
    if (view.layout?.view === 'sql') { await compiling; openSqlEditor(); } // it opens in the view it was saved in
    if (version != null) toast(`Version ${version} is open. Save to restore it as the newest version.`);
  }
  // Leaving Query info invalidates any pending history request, including a return to the same query.
  let historyRequest = 0;

  function resetHistory() { historyRequest++; screen.historyState(false); }
  async function history() {
    const request = ++historyRequest;
    screen.historyState(true);
    const r = await library.history(q.id);
    if (request !== historyRequest) return;
    resetHistory();

    screen.focusHistory();
    if (!r.ok) { toast(messageOf(r)); return; }

    screen.history(r.data.map(({version,author,savedAt})=>({version,author,savedAt})));
  }
  function hasQueryContent() {
    return !!q.sqlOnly || Design.hasFields(q) || (q.outputAllFields && q.sources.length > 0);
  }
  async function applyEditor(active,intent) {
    const response = await active.send(intent);
    if (!response.ok) toast(messageOf(response));
    return response.ok;
  }

  async function beginQuery(mode) {
    if ((metadataTimer != null || grid.pending()) && !await flushGrid()) return;
    if (applyingSql) await applyingSql;
    if (group && !demoSession) {
      if (selected && !await readyToLeave()) return;
      const next = createEditor();
      if (!await applyEditor(next,{action:'NEW',outputAllFields:options.outputAllFields})) return;
      rememberTab();
      load({...freshQuery(),name:untitled()},next);
      if (mode === 'sql') screen.editQuerySql();
      else showAddTables();
      return;
    }
    const active = editor;
    const start = session.snapshot();
    const current = () => {
      const now = session.snapshot();
      return now.editor === start.editor && now.visit === start.visit &&
        now.edit === start.edit && now.draft === start.draft;
    };
    function showBlank(next) {
      if (mode === 'all') screen.closeTables();
      load(freshQuery(),next);
      if (mode === 'sql') screen.editQuerySql();
      else showAddTables();
    }
    // A pending New must never detach a saved query from its version if typing resumes. Unfinished text must be
    // resolved separately from the last applied design.
    if (!active || q.id || sqlDraft()) return confirmUnsaved(() => showBlank(createEditor()));
    if (active.prompt() && !await applyEditor(active,{action:'CANCEL'})) return;
    if (!current() || !await storeChanges()) return;
    const {outputAllFields} = options;
    if (!current() || !await applyEditor(active,{action:'NEW',outputAllFields}) || !current()) return;
    if (active.prompt() !== 'UNSAVED') {
      showBlank(active);
      return;
    }
    return session.dispatch('confirm.unsaved',async op=>{
      const allowed = hasQueryContent();
      const pendingChoice = op.ask('unsaved',allowed ? ['discard','save'] : ['discard']);
      screen.unsaved(false,allowed,session.snapshot().prompt.id);
      const choice = await pendingChoice;
      if (!current()) return;
      if (!await applyEditor(active,{action:choice === 'discard' ? 'DISCARD' : 'CANCEL',outputAllFields})) return;
      if (!op.current() || !current()) return;
      if (choice !== 'save') return showBlank(active);
      if (!await save() || !current()) return;
      const next = createEditor();
      if (next && await applyEditor(next,{action:'NEW',outputAllFields}) && current()) showBlank(next);
    });
  }

  /** Run the action once the user has dealt with unsaved changes. */
  async function confirmUnsaved(action) {
    if ((metadataTimer != null || grid.pending()) && !await flushGrid()) return;
    // Leaving SQL view starts a parse. Until it finishes even a valid edit may not have marked the design dirty.
    if (applyingSql) await applyingSql;
    const draft = sqlDraft();
    if (!dirty && !draft) return action();
    return session.dispatch('confirm.unsaved', async op => {
      const allowed = !draft && hasQueryContent();
      const pendingChoice = op.ask('unsaved',allowed ? ['discard','save'] : ['discard']);
      screen.unsaved(draft,allowed,session.snapshot().prompt.id,group && !demoSession ? q.name : null);
      const choice = await pendingChoice;
      if (!op.current()) return;
      if (choice === 'save' && !await save()) return;
      return action();
    });
  }

  const DEFAULT_OPTIONS = {showTableNames: true, autoJoin: true, outputAllFields: false};
  const options = {...DEFAULT_OPTIONS, ...prefs.options()};
  function freshQuery() {
    screen.tableNames(options.showTableNames);
    return {...Design.blank(), outputAllFields: options.outputAllFields};
  }

  function projectChanged() {
    if (project) { session.changed('project'); project.changed = true; showProject(); }
  }
  function activate(next) {
    if (project && project.workspace !== next?.workspace) documents.release(server).then(ok => { if (!ok) cleanupWarning(); });
    const sameLibrary = project && project.workspace === next?.workspace;
    project = next;
    group = null; tabs = []; selected = null;
    if (!sameLibrary) editor = null;
    server = serverFor(project?.workspace);
    prefs.rememberConnection(null);
    Object.assign(options, DEFAULT_OPTIONS, project?.settings || prefs.options());
    showProject();
  }
  function newDocument(name) {
    return {id: uuid(), name, workspace: uuid(), changed: true, settings: {...options},
      activeConnection: conn?.id, connections: conn ? [conn] : []};
  }

  const documents = Projects.createDocuments({
    newId:uuid, server:(workspace, attempt) => serverFor(workspace, null, attempt),
    reconnect:reconnectProject, remember:showRecentProjects, publish:useConnection,
    progress:busy => busy ? busyProject('Opening project…') : screen.endProgress(),
    download:file => files.download(file.name + '.qstudio', JSON.stringify(file, null, 2), 'application/json')
  });
  session.onDispose(documents.cancel);
  function cleanupWarning() { toast('The server could not remove the temporary project.'); }

  async function confirmDownload() {
    if (!project.downloadPending) return true;
    const result = await session.dispatch('project.download', op => {

      screen.downloadPrompt();
      return projectChoice(op, 'download', ['discardProject', 'confirmDownload']);
    });
    return !!result.value;
  }
  function projectChoice(op, kind, choices) {
    const answer = op.ask(kind, choices);
    const {id} = session.snapshot().prompt;

    screen.choices(id,choices);
    return answer;
  }
  function leaveProject(action) {
    return confirmWorkspace(async () => {
      if (!project) return action();
      if (project.changed) {
        const result = await session.dispatch('project.leave', op => {

          screen.leavePrompt();
          return projectChoice(op, 'leave', ['discardProject', 'keepProject']);
        });
        if (!result.value) return;
        if (result.value === 'discardProject') return action();
        if (!await writeProject(project)) return;
      }
      if (await confirmDownload()) return action();
    });
  }

  function createProject() {
    closeBackstage();
    return leaveProject(async () => {
      const name = await screen.nameProject(true);
      if (!name) return;
      const next = newDocument(name);
      if (conn) useConnection(conn.id, {destination: next, automatic: true});
      else { activate(next); showStart(); }

    });
  }
  function closeProject() {
    sqlWorkflow.reset(); session.replaceEditor();
    activate(null);
    dirty = false; closeSqlEditor(); conn = null; saved = []; q = Design.blank();
    display(); showStart();
  }

  async function saveProject(copy = false) {
    closeBackstage();
    await Promise.all([...pending, applyingSql]);
    const finish = async () => {
      if (project && !copy) return writeProject(project);

      const name = await screen.nameProject(false);
      if (name) return writeProject(project ? {...project,id:uuid(),name} : newDocument(name));
    };
    if (group) {
      const original = selected;
      for (const tab of tabs) {
        if (tab !== selected && !tab.dirty && !tab.draft) continue;
        await selectTab(tab);
        if (tab !== selected || ((dirty || sqlDraft()) && !await save())) return;
      }
      await selectTab(original);
    } else if ((dirty || sqlDraft()) && !await save()) return;
    return finish();
  }

  async function writeProject(next) {
    busyProject('Saving project…');
    const outcome = await documents.save(server, next, conn.id, options, !project);
    if (outcome.cleanupFailed) cleanupWarning();
    if (outcome.status !== 'requested') {
      projectError('Could not save the project. Your work is still open.');
      return false;
    }
    const standalone = !project;
    activate({...next, settings:outcome.file.settings, changed:false, downloadPending:outcome.confirmRequired});
    if (standalone) {
      if (q.id) await open(q.id);
      else editor = createEditor();
    }
    screen.endProgress();
    stayIn(screen.view());
    toast('Download requested for ' + next.name + '.qstudio.' + (outcome.confirmRequired ? ' Recent projects unavailable.' : ''));
    return true;
  }

  let recentRequest = 0, recentProjects = [];
  async function showRecentProjects(file) {
    const request = ++recentRequest;
    const files = await services.files.recentProjects(account, file).catch(() => null);
    if (request !== recentRequest) return false;

    recentProjects = demoSession ? [] : files || [];
    screen.recent(freeze(recentProjects.map(({id,name}) => ({id,name}))));
    return !!account && !!files;
  }

  async function importProject(file) {
    try { readProject(await files.readText(file)); }
    catch { projectError('Could not read the project file.'); }

  }
  function readProject(text) {
    closeBackstage();
    let file;
    try { file = Projects.readProject(text); }
    catch { projectError('Choose a valid Query Studio project (.qstudio version 1).'); return; }
    leaveProject(() => openProject(file));
  }

  // Reconnecting always requires a user action. The server checks the actual target and derives its ID
  // from the signed-in user and the SQLite content or PostgreSQL address, database and user.
  function reconnectProject(c, attempt, workspace) {
    form.reconnect(c);
    return new Promise(resolve => { reconnect = {resolve, id: c.id, attempt, workspace}; });
  }

  async function openProject(file) {
    const result = await documents.open(file, canAdd);
    if (result.cleanupFailed) cleanupWarning();
    if (result.status === 'unavailable') projectError('Project connection unavailable — ' + result.name);
    if (result.status === 'failed') projectError('Could not open the project. Check the file and database connections.');
  }

  function dismissPrompt() {
    const prompt = session.snapshot().prompt;
    if (prompt) session.answer(prompt.id, null);
  }

  async function keepName(id, name) {
    const s = saved.find(x => x.id === id);
    const refused = !name ? 'A query needs a name.' : saved.some(x => x.id !== id && x.name.toLowerCase() === name.toLowerCase()) ? `There is already a query named ${name}.` : null;
    if (refused || name === s.name) { renderSidebar(); if (refused) toast(refused); return; }
    const u = await library.rename(id, name);
    if (!u) return;
    if (!u.ok) { renderSidebar(); toast(messageOf(u)); return; }
    const other = !demoSession && tabs.find(t=>t !== selected && t.q.id === id);
    if (other && other.q.version + 1 === u.data.version) {
      if (await applyEditor(other.editor,{action:'RENAMED'})) other.q = {...other.q,name,version:u.data.version};
    }
    if (q.id === id) {
      // Rename writes a library version independently of any edits on the canvas.
      // Only follow that exact version. A concurrent change must still conflict on save.
      if (editor && q.version + 1 === u.data.version) {
        const active = editor;
        await active.send({action:'RENAMED'});
        if (active !== editor || q.id !== id) return;
      }
      edit('metadata',{name, version:u.data.version});
      screen.rename(name);
    }
    await loadSaved(); toast(`Renamed ${name}.`);
  }

  async function deleteSaved(id) {
    const s = saved.find(x => x.id === id);
    if (q.id === id || (!demoSession && tabs.some(t=>t !== selected && t.q.id === id))) { toast(`You can't delete the query ${s.name} while it's open. Close it, and then delete it.`); return; }

    if (!await screen.confirmDelete(s.name)) return;
    const r = await library.remove(id);
    if (!r.ok) { toast(messageOf(r)); return; }
    demoSession?.owned.delete(id);
    await loadSaved(); toast(`Deleted ${s.name}.`);
  }

  const pending = new Set();
  function track(action) {
    pending.add(action);
    action.finally(() => pending.delete(action));
    return action;
  }

  function tidy() {
    connectionVisits.cancel(); screen.tidy(); sqlWorkflow.reset(); preview.cancel();
  }
  const settle = async () => {
    await flushGrid();
    return Promise.allSettled([...pending,applyingSql,compiling]);
  };
  const suspended = suspension({
    settle:async () => { await settle(); tidy(); },
    remove:id=>server.deleteQuery(id),
    restore:kept=>{
      ({connections,conn,catalog,saved,q,dirty,compiled,diagnostics,result,project,editor,parameterValues,preview} = kept);
      Object.assign(options,kept.options);
      server = serverFor(project?.workspace);
      demoSession = null;
      session.visit(conn?.id);
      showProject();
      screen.restoreVisuals();
      if (kept.needsCompile) scheduleCompile();
    }
  });
  const tour = {
    connections:() => connections.filter(isSample),
    // Edits on their way do not count: keep() waits for them. One waiting to be retried would keep it waiting.
    busy:() => preview.running() || tabs.some(t=>t.preview.running()) || pending.size > 0 || grid.paused() || screen.busy(),
    async keep() {
      await settle();
      screen.keepVisuals();
      const state = suspended.begin({connections,conn,catalog,saved,q,dirty,compiled,diagnostics,result,project,editor,preview,
        parameterValues,options:{...options},needsCompile:sqlWorkflow.pending()});
      demoSession = {owned:state.owned,unsaved:dirty || sqlDraft(),project};
      preview = newPreview(); project = null; editor = null; server = serverFor(uuid()); showProject();
      connections = connections.filter(isSample);
    },
    async fresh(id) {
      await settle();
      tidy(); Object.assign(options, DEFAULT_OPTIONS); parameterValues = Object.create(null);
      screen.fresh();
      return useConnection(id,{automatic:true});
    },
    async restore() {
      const temporary = server;
      const failures = await suspended.stop();
      if (!await documents.release(temporary)) failures.push('Could not release the temporary demo workspace.');
      return failures;
    }
  };

  function changeConnection() {
    return confirmWorkspace(async () => {
      if (group && !demoSession) {
        if (!await releaseTabs(tabs)) return;
        group = null; selected = null; tabs = []; prefs.rememberDraft(null);
      }
      dirty = false; closeSqlEditor(); conn = null;
      sqlWorkflow.reset(); session.visit(null);
      if (!demoSession) prefs.rememberConnection(null);
      display(); showStart(); screen.focusStart();
    });
  }

  async function renameSource(from,to) {
    return !!await userEdit('renameSource',from,to);
  }

  const actions = {
    async saveFromFile() {
      if ((metadataTimer != null || grid.pending()) && !await flushGrid()) return;
      await applyingSql;
      if (sqlDraft()) return screen.saveHelp('draft');
      if (hasQueryContent()) return save();
      return screen.saveHelp(q.sources.length ? 'fields' : 'empty');
    },
    handleConnection, databaseList, resetHistory, dismissPrompt,changeConnection,
    cancelOpening:() => { if (publishing) return false; connectionVisits.cancel(); return true; },
    answer:session.answer,
    addSource,edit:userEdit,loadCatalog,save,run,applySql,copySql,exportSql,
    draft:() => { session.changed('draft'); display(); sqlWorkflow.typing(() => applyEditedSql(true)); },
    stopTyping:sqlWorkflow.stopTyping, parsed:() => applyingSql,
    revertSql, retryDraft:grid.retry,
    leaveTable:()=>preview.leaveTable(),
    table:async table => {
      const outcome = await preview.table(table);
      if (outcome.status === 'failed') toast(messageOf(outcome.response));
      return outcome.status === 'rows' ? freeze(outcome.data) : null;
    },
    /** Compiles the query with every edit in it. False if an edit waits to be retried. */
    async compile() {
      if ((metadataTimer != null || grid.pending()) && !await flushGrid()) return false;
      return compileNow();
    },
    async fillHeadings() {
      if ((metadataTimer != null || grid.pending()) && !await flushGrid()) return;
      await userEdit('setHeadings','');
      const headings = (await compileNow())?.data?.columnHeadings;
      if (headings) await userEdit('setHeadings',Design.columnHeadingsText({columnHeadings:headings}));
    },
    importSql:file => track(importSql(file)),
    importExample:() => track((async()=>{
      const owner = sqlWorkflow.scope();
      const example = await owner.api.example(owner.connection);
      if (!owner.current()) return;
      if (!example.ok) { toast(messageOf(example)); return; }
      return importSql(files.sqlFile(example.data.sql,'Product list.sql'));
    })()),
    history:() => track(history()),
    open:(id,version) => group && !demoSession && version == null ? track(open(id,version,false)) : confirmUnsaved(() => track(open(id,version))),
    selectQuery:key=>track(selectTab(tabs.find(t=>t.key===key))),
    closeQuery:key=>track(closeQuery(key)),
    saveTab:async key=>{
      const tab = tabs.find(t=>t.key===key);
      await selectTab(tab);
      if (!tab || tab === selected) return save();
    },
    newQuery:mode => track(beginQuery(mode)),
    keepName:(id,name)=>track(keepName(id,name)),
    deleteSaved:id=>track(deleteSaved(id)),
    openRecent:id => readProject(JSON.stringify(recentProjects.find(item => item.id === id))),
    showRecentProjects, createProject, importProject, saveProject, closeProject,
    leave:() => leaveProject(closeProject),
    preferences:() => ({panels:prefs.panels(), collapsed:prefs.collapsed(), zoom:prefs.zoom()}),
    panels:sizes => { if (!demoSession) prefs.savePanels(sizes); }, collapse:value=>{ if (!demoSession) prefs.collapse(value); },
    zoom:values=>{ if (!demoSession) prefs.saveZoom(values); },
    options:values=>{
      Object.assign(options,values);
      if (project) projectChanged(); else if (!demoSession) prefs.saveOptions(options);
      display();
    },
    copy:text=>files.clipboard.writeText(text), paste:()=>files.clipboard.readText(),
    functions:async () => {
      const source = conn;
      const r = await server.functions(source.id);
      return source === conn && r.ok ? freeze(r.data) : [];
    },
    renameSource,
    shouldWarn:() => !!grid.pending() || dirty || sqlDraft() || tabs.some(t=>t!==selected && (t.dirty || t.draft)) || project?.changed || project?.downloadPending || demoSession?.unsaved,
    pageHidden:() => {
      if (demoSession) server.closeProject();
      const active = project || demoSession?.project;
      if (active && !active.downloadPending && !active.changed) serverFor(active.workspace).closeProject();
    },
    picked:Design.isPicked, all:alias=>Design.selectAll(q,alias).fields,
    pickedWith:Design.pickedWith, select:(picked,alias,field,mods)=>Design.clickField(q,picked,alias,field,mods),
    oneEnd:j=>Design.oneEnd(q,j), resultProps:count=>Design.resultProps(q,count),
    fieldKind:c=>Design.fieldType(q,c), ...choices,
    top:()=>Design.topValuesText(q), headings:()=>Design.columnHeadingsText(q),
    gridKey:Design.moveInGrid, letter:Design.itemByLetter, placeholder:Design.placeholderAt,
    elements:()=>Design.builderElements(q),categories:(functions,element)=>Design.builderCategories(q,functions,element),
    values:Design.builderValues,insert:Design.builderInsert,
    tableKey, sameName:Design.sameName,tableName:Design.tableName
  };
  session.onDispose(() => {
    services.dispose(); connectionVisits.cancel(); sqlWorkflow.reset(); screen.dispose();
  });
  return {start:bootstrap,tour,dispatch:({type,args})=>actions[type](...args)};
}
