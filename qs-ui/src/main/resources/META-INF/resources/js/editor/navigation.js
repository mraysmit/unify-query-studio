// ---- Selecting fields on a card

/** Every field of a source, as double-clicking its header selects them. */
export function selectAll(q, alias) { return {source: alias, fields: q.sources.find(s => s.alias === alias).fields.map(f => f.name)}; }
export function isPicked(picked, alias, field) { return picked?.source === alias && picked.fields.includes(field); }
/** What a field brings to the grid: the whole selection if it is part of it, otherwise the field alone. */
export function pickedWith(picked, alias, field) { return isPicked(picked, alias, field) ? picked.fields : [field]; }

/**
 * The selection after a click on a field, as in Access's field lists: a click selects the field alone,
 * Ctrl-click adds it or takes it out, and Shift-click selects the range from the last field clicked
 * (the anchor). A selection belongs to one source and keeps the card's order; none is left as null.
 */
export function clickField(q, picked, alias, field, {ctrl = false, shift = false} = {}) {
  const order = q.sources.find(s => s.alias === alias).fields.map(f => f.name);
  const same = picked?.source === alias;
  if (shift && same && picked.anchor) {
    const [a, b] = [order.indexOf(picked.anchor), order.indexOf(field)].sort((x, y) => x - y);
    return {source: alias, fields: order.slice(a, b + 1), anchor: picked.anchor};
  }
  if (ctrl && same) {
    const fields = picked.fields.includes(field) ? picked.fields.filter(f => f !== field) : [...picked.fields, field];
    return fields.length ? {source: alias, fields: order.filter(f => fields.includes(f)), anchor: field} : null;
  }
  return {source: alias, fields: [field], anchor: field};
}

// ---- Moving between grid cells

const STEPS = {ArrowRight: [1, 0], ArrowLeft: [-1, 0], ArrowDown: [0, 1], ArrowUp: [0, -1]};
/**
 * The grid cell a key moves to, as in Access's design grid: an arrow key to the next cell that way, Tab along
 * the row and on to the next row, Shift+Tab back. `cells[col][row]` says whether a cell can take the focus;
 * null when there is nowhere to go.
 */
/** The item a letter chooses in a grid list: the next that starts with it, round from the last, as in a Windows list; -1 for none. */
export function itemByLetter(labels, current, letter) {
  for (let i = 1; i <= labels.length; i++) {
    const at = (current + i) % labels.length;
    if (labels[at].toLowerCase().startsWith(letter.toLowerCase())) return at;
  }
  return -1;
}
export function moveInGrid(cells, at, key) {
  if (key === 'Tab' || key === 'Shift+Tab') {
    const rows = cells[0].length, order = [];
    for (let row = 0; row < rows; row++) for (let col = 0; col < cells.length; col++) order.push({col, row});
    const step = key === 'Tab' ? 1 : -1;
    for (let i = order.findIndex(p => p.col === at.col && p.row === at.row) + step; i >= 0 && i < order.length; i += step) {
      if (cells[order[i].col][order[i].row]) return order[i];
    }
    return null;
  }
  if (key === 'Ctrl+ArrowUp' || key === 'Ctrl+ArrowDown') {
    const rows = cells[at.col].map((cell, row) => cell ? row : -1).filter(row => row >= 0);
    const row = key === 'Ctrl+ArrowUp' ? rows[0] : rows.at(-1);
    return row === at.row ? null : {col: at.col, row};
  }
  const [dc, dr] = STEPS[key] ?? [0, 0];
  if (!dc && !dr) return null;
  for (let col = at.col + dc, row = at.row + dr; cells[col]?.[row] !== undefined; col += dc, row += dr) {
    if (cells[col][row]) return {col, row};
  }
  return null;
}

