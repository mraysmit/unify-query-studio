import {esc} from '../contracts/markup.js';

export function mountMenus($, listen, emit) {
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
  closeMenu(true); emit(it[1]); // the focus goes back first, as in Access, so the command acts where the menu was opened
}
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
return {openMenu,closeMenu};
}
