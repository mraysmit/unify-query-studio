export function mountCommands(elements, emit) {
  let actions;
  function send(key) {
    if (!actions[key]) return false;
    emit({type:actions[key]});
    return true;
  }
  for (const element of elements) element.onclick = () => send(element.dataset.command || element.id);
  return {
    update(model) {
      actions = model;
      for (const element of elements) element.disabled = !actions[element.dataset.command || element.id];
    },
    shortcut(e) { return send(e.key === 'Escape' ? 'escape' : 'shortcut'); }
  };
}

export function mountRibbon($) {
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
return {RIBBON_TABS,chooseTab};
}

export function mountBackstage($,emit) {
let backstageOpener;
function backstage(from, item) {
  emit({type:'file.open'});
  backstageOpener = from;
  $('backstage').hidden = false;
  document.querySelector('.app').inert = true;
  $('fileTab').setAttribute('aria-expanded', 'true');
  emit({type:'file.page',page:item.dataset.page});
  item.focus();
}
function closeBackstage() {
  if ($('backstage').hidden) return;
  emit({type:'file.leave'});
  $('backstage').hidden = true;
  document.querySelector('.app').inert = false;
  $('fileTab').setAttribute('aria-expanded', 'false');
  backstageOpener.focus();
}
function backstagePage(id) {
  for (const b of document.querySelectorAll('.bs-item[data-page]')) { const on = b.dataset.page === id; b.setAttribute('aria-current', on ? 'page' : 'false'); $(b.dataset.page).hidden = !on; }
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
for (const b of document.querySelectorAll('.bs-item[data-page]')) b.onclick = () => emit({type:'file.page',page:b.dataset.page});
// New, Save, Close and Options leave Backstage as they act; History's versions open a query, which leaves it too.
$('backstage').addEventListener('click', e => { if (e.target.closest('#newQuery, #backstageSave, #changeConnection, #optionsButton')) closeBackstage(); }, true);
// The database's name in the title bar leads to the same list.
$('databaseName').onclick = () => backstage($('databaseName'), $('openItem'));
return {close:closeBackstage,select:backstagePage};
}
