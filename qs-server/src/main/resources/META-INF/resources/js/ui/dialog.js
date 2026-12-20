export function mountDialog($, dismiss) {
  const host = $('dialog'), body = $('dialogBody');
  host.oncancel = dismiss;
  function close() {
    dismiss();
    if (host.open) host.close();
  }
  host.addEventListener('click', e => { if (e.target.closest('[data-close]')) close(); });
  function show(title, markup, foot) {
    $('dialogTitle').textContent = title;
    body.innerHTML = markup;
    body.onclick = body.onchange = null;
    $('dialogFoot').innerHTML = foot || '<button class="btn primary" data-close>OK</button>';
    if (!host.open) host.showModal();
  }
  return {dialog:show,closeDialog:close};
}
