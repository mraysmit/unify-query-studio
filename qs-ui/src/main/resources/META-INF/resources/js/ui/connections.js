import {esc, ico} from '../contracts/markup.js';

function buttons(rows) {
  return rows.map(row => {
    const button = `<button class="connection" data-connection="${esc(row.key)}"${row.current ? ' aria-current="true"' : ''}${row.openEnabled ? '' : ' disabled'}>${ico('database')}<span><strong>${esc(row.title)}</strong><small>${esc(row.subtitle)}</small></span></button>`;
    if (!row.forgetVisible) return button;
    return `<div class="personal-row">${button}<button class="forget" data-forget="${esc(row.key)}" aria-label="Forget ${esc(row.title)}"${row.forgetEnabled ? '' : ' disabled'}>Forget</button></div>`;
  }).join('');
}

export function renderRows({denied, rows, recent}) {
  if (denied) return '<p>You may not use any connection yet. Ask an administrator for access.</p>';
  if (!recent) return buttons(rows);
  const clear = recent.length ? '<button type="button" data-clear-recent title="Clear history and keep all connections">Clear list</button>' : '';
  return `<section class="recent-files" aria-label="Recent files"><div class="recent-head"><h3>Recent files</h3>${clear}</div>
    ${buttons(recent) || '<p>No recent files</p>'}</section>`
    + (rows.length ? '<h3 class="other-databases">Other databases</h3>' + buttons(rows) : '');
}

export function mountRows(host, emit) {
  let model;
  function click(event) {
    const button = event.target.closest('button');
    if (!button || button.disabled) return;
    const {connection, forget, clearRecent} = button.dataset;
    if (clearRecent !== undefined && model.recent?.length) {
      emit({type: 'connection.clearRecent'});
      host.querySelector('button')?.focus();
      return;
    }
    const row = [...model.rows, ...model.recent || []].find(r => r.key === (connection ?? forget));
    if (row?.openEnabled && connection) emit({type:'connection.openRequested', key: connection});
    if (row?.forgetVisible && row.forgetEnabled && forget) emit({type:'connection.forgetRequested', key: forget});
  }
  host.addEventListener('click', click);
  return {
    update(value) { model = value; host.innerHTML = renderRows(model); },
    dispose() { host.removeEventListener('click', click); }
  };
}

export function mountConnectionForm(root, emit) {
  const $ = id => root.getElementById(id);
  const form = $('connectionForm'), dialog = $('newConnection'), type = $('connectionType');
  let model;
  function change() { emit({type: 'connection.type', key: type.value}); }
  type.onchange = change;
  $('connectionFile').onchange = () => emit({type: 'connection.file'});
  for (const button of root.querySelectorAll('[data-new-connection]')) {
    button.onclick = () => { form.reset(); change(); dialog.showModal(); };
  }
  $('cancelConnection').onclick = () => dialog.close();
  dialog.onclose = () => {
    form.reset();
    type.disabled = false;
    $('newConnectionTitle').textContent = 'Open database';
    emit({type: 'connection.dismiss'});
  };
  dialog.oncancel = event => { if ($('connectionFields').disabled) event.preventDefault(); };
  form.onsubmit = event => {
    event.preventDefault();
    if (!model.enabled || $('connectionFields').disabled) return;
    const value = key => $('connection' + key).value;
    const intent = {type: 'connection.submit', key: type.value, name: value('Name').trim()};
    if (model.postgres) intent.postgres = {host: value('Host').trim(), port: Number(value('Port')),
      database: value('Database').trim(), username: value('User').trim(), password: value('Password')};
    $('connectionPassword').value = '';
    emit(intent);
  };
  return {
    configure({samples, personal, visible}) {
      if (!personal) type.replaceChildren();
      if (samples.length) {
        const group = document.createElement('optgroup');
        group.label = 'Demo databases';
        for (const s of samples) group.append(new Option(s.title, s.key));
        type.append(group);
      }
      for (const button of root.querySelectorAll('[data-new-connection]')) button.hidden = !visible;
    },
    update(next) {
      model = next;
      $('sqliteSettings').hidden = $('connectionFile').disabled = !model.sqlite;
      $('postgresSettings').hidden = $('postgresSettings').disabled = !model.postgres;
      $('connectionName').parentElement.hidden = $('connectionName').disabled = $('personalNote').hidden = model.sample;
      $('connectDatabase').textContent = model.label;
      $('connectDatabase').disabled = !model.enabled;
      $('connectionPassword').value = '';
      $('connectionError').textContent = '';
    },
    setName(name) { $('connectionName').value = name; },
    progress(message) {
      $('connectionFields').disabled = $('cancelConnection').disabled = !!message;
      $('connectDatabase').disabled = !!message || !model.enabled;
      $('connectionProgress').textContent = message;
      $('connectionError').textContent = '';
    },
    error(message) { $('connectionError').textContent = message; },
    close(done) {
      if (done) dialog.addEventListener('close', done, {once: true});
      dialog.close();
    },
    reconnect({dialect, name, postgres}) {
      form.reset();
      type.value = dialect;
      type.disabled = true;
      change();
      $('newConnectionTitle').textContent = 'Reconnect ' + name;
      $('connectionName').value = name;
      if (postgres) {
        $('connectionHost').value = postgres.host;
        $('connectionPort').value = postgres.port;
        $('connectionDatabase').value = postgres.database;
        $('connectionUser').value = postgres.username;
      }
      dialog.showModal();
    }
  };
}
