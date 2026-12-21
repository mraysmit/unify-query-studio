export const isSample = c => c.id === 'northstar' || c.id === 'northstar-secondary';

export function recentIds(connections, ids) {
  const visible = new Set(connections.filter(c => !isSample(c)).map(c => c.id));
  return [...new Set(ids)].filter(id => visible.has(id)).slice(0, 10);
}

export function connectionList(connections, current, canOpen = false, ids = null) {
  const available = connections.filter(c => !isSample(c));
  const row = c => ({
    key: c.id, title: c.name, current: c.id === current, openEnabled: true,
    subtitle: c.dialect + (c.id === current ? ' · open now' : ''),
    forgetVisible: !!c.personal && c.id !== current, forgetEnabled: c.id !== current
  });
  const recent = ids && recentIds(available, ids);
  return {
    denied: !available.length && !canOpen,
    recent: recent && recent.map(id => row(available.find(c => c.id === id))),
    rows: available.filter(c => !recent?.includes(c.id)).map(row)
  };
}

export function formModel(type, connections, personal, tour) {
  const sample = connections.some(c => c.id === type && isSample(c));
  const sqlite = type === 'sqlite', postgres = type === 'postgresql';
  return {sample, sqlite, postgres, label: sample ? 'Open' : 'Connect and open',
    enabled: sample || (personal && !tour && (sqlite || postgres))};
}

export function chooserOptions(connections, personal) {
  const samples = connections.filter(isSample).map(c => ({key: c.id, title: c.name + ' (' + c.dialect + ')'}));
  return {samples, personal, visible: personal || !!samples.length};
}
