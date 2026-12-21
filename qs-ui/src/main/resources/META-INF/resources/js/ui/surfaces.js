function selection(host, type, emit) {
  host.addEventListener('click', e => {
    const item = e.target.closest('[data-' + type + ']');
    if (item && !item.disabled) emit({type,key:item.dataset[type]});
  });
}
export const mountNavigation = (host, emit) => selection(host,'table',emit);
export const mountBuilder = (host,emit) => selection(host,'choice',emit);

export function mountInspector(host, emit) {
  host.addEventListener('change', ({target}) => {
    if (target.dataset.property) emit({type:'property',key:target.dataset.property,value:target.value});
  });
}

export function mountSql(host, emit) {
  host.addEventListener('input', () => emit({type:'draft',text:host.value}));
  host.addEventListener('keydown', e => {
    if ((e.ctrlKey || e.metaKey) && e.key === 'Enter') {
      e.preventDefault(); e.stopPropagation(); emit({type:'apply'});
    }
    if (e.key === 'Escape') { e.preventDefault(); emit({type:'escape'}); }
  });
  host.addEventListener('blur', e => { if (!e.relatedTarget?.closest('#contextMenu, #retryDraft')) emit({type:'apply'}); });
}

// Replacing an active input forces a change event, submitting unfinished text.
// Update the siblings of the active column and cell without detaching the input.
function updateSiblings(live, next) {
  while (live.previousSibling) live.previousSibling.remove();
  while (live.nextSibling) live.nextSibling.remove();
  while (next.previousSibling) live.parentNode.prepend(next.previousSibling);
  while (next.nextSibling) live.parentNode.append(next.nextSibling);
}

function keepActiveCell(host, html) {
  const input = host.ownerDocument?.activeElement;
  if (input?.type !== 'text' || !host.contains(input)) return false;
  const column = input.closest('.grid-column');
  const cell = input.closest('[data-row]');
  if (!column || !cell) return false;
  const markup = host.ownerDocument.createElement('template');
  markup.innerHTML = html;
  const selector = column.dataset.column ? '[data-column="'+CSS.escape(column.dataset.column)+'"]' : '.grid-column.blank';
  const next = markup.content.querySelector(selector);
  const nextCell = next?.querySelector('[data-row="'+CSS.escape(cell.dataset.row)+'"]');
  const nextInput = nextCell?.querySelector('input');
  if (!nextInput || nextInput.disabled || nextInput.defaultValue !== input.defaultValue) return false;
  column.className = next.className;
  updateSiblings(column,next);
  updateSiblings(cell,nextCell);
  return true;
}

export function mountGrid(host, emit) {
  host.addEventListener('input', ({target}) => {
    const col = target.closest('[data-column]');
    if (col && target.dataset.criteria != null) emit({type:'criteria',id:col.dataset.column,
      row:Number(target.dataset.criteria),value:target.value});
  });
  host.addEventListener('change', ({target}) => {
    if (!target.dataset.prop) return;
    const id = target.closest('[data-column]').dataset.column;
    const checked = target.type === 'checkbox';
    const accepted = emit({type:target.dataset.prop,id,value:checked ? target.checked : target.value});
    if (checked && accepted === false) target.checked = !target.checked;
  });
  return {update({html,template}, preserveFocus = true) {
    host.style.gridTemplateColumns = template;
    if (!preserveFocus || !keepActiveCell(host,html)) host.innerHTML = html;
  }};
}

export function mountCanvas(host,emit,redraw = () => {}) {
  let drag;
  host.addEventListener('pointerdown', e => {
    if (e.button !== 0) return;
    const grip = e.target.closest('.resize-e, .resize-s, .resize-se');
    const head = e.target.closest('.table-head');
    if (!grip && (!head || e.target.closest('button'))) return;
    const card = grip ? grip.closest('.table-card') : head.parentElement;
    drag = {card,grip,x:e.clientX,y:e.clientY,left:card.offsetLeft,top:card.offsetTop,w:card.offsetWidth,h:card.offsetHeight};
    (grip || head).setPointerCapture(e.pointerId);
    if (grip) e.preventDefault(); else card.style.zIndex = 3;
  });
  host.addEventListener('pointermove', e => {
    if (!drag) return;
    const {card,grip,x,y,left,top,w,h} = drag, alias = card.dataset.alias;
    if (grip) {
      const width = Math.round(Math.max(160,Math.min(2000,w + (grip.matches('.resize-s') ? 0 : e.clientX-x))));
      const height = Math.round(Math.max(80,Math.min(2000,h + (grip.matches('.resize-e') ? 0 : e.clientY-y))));
      drag.edit = {type:'resizeCard',alias,width,height};
      Object.assign(card.style,{width:width+'px',height:height+'px'});
    } else {
      const clamp = n => Math.max(0,Math.min(10000,n));
      drag.edit = {type:'position',alias,x:clamp(left+e.clientX-x),y:clamp(top+e.clientY-y)};
      Object.assign(card.style,{left:drag.edit.x+'px',top:drag.edit.y+'px'});
    }
    redraw();
  });
  function finish() {
    if (!drag) return;
    drag.card.style.zIndex = '';
    if (drag.edit) emit(drag.edit);
    drag = null;
  }
  host.addEventListener('pointerup',finish);
  host.addEventListener('pointercancel',finish);
}

export function mountResults(host) {
let resultWidths = new Map();
function resultTable() { return host.querySelector('.result-table'); }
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
host.addEventListener('pointerdown', e => {
  const handle = e.target.closest('.col-resize'); if (!handle || e.button !== 0) return;
  e.preventDefault(); handle.setPointerCapture(e.pointerId); handle.classList.add('dragging');
  columnDrag = {handle, th: handle.parentElement, x: e.clientX, w: handle.parentElement.offsetWidth};
});
host.addEventListener('pointermove', e => { if (columnDrag) setColumnWidth(columnDrag.th, columnDrag.w + e.clientX - columnDrag.x); });
function endColumnDrag() { if (!columnDrag) return; columnDrag.handle.classList.remove('dragging'); columnDrag = null; }
host.addEventListener('pointerup', endColumnDrag); host.addEventListener('pointercancel', endColumnDrag);
host.addEventListener('keydown', e => {
  const handle = e.target.closest('.col-resize'); if (!handle || (e.key !== 'ArrowLeft' && e.key !== 'ArrowRight')) return;
  e.preventDefault(); setColumnWidth(handle.parentElement, handle.parentElement.offsetWidth + (e.key === 'ArrowRight' ? 10 : -10));
});

return {resultTable,keepColumnWidths,setColumnWidth,
    get widths() { return resultWidths; }, set widths(value) { resultWidths = value; }};
}
