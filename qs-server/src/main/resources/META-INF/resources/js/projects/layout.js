const types = new Set(['VARCHAR','INTEGER','BIGINT','DECIMAL','DOUBLE','DATE','TIME','TIMESTAMP','BOOLEAN']);

function requireValue(ok) {
  if (!ok) throw Error('Invalid project layout.');
}
function record(value) {
  requireValue(value && typeof value === 'object' && !Array.isArray(value));
  return value;
}
function dimension(value, min) {
  requireValue(Number.isFinite(value) && value >= min && value <= Number.MAX_SAFE_INTEGER);
  return value;
}
function properties(value) {
  if (value === null) return null;
  const props = {};
  record(value);
  for (const key of ['caption','description','format']) {
    if (value[key] === undefined) continue;
    requireValue(typeof value[key] === 'string');
    props[key] = value[key];
  }
  if (value.decimals !== undefined) {
    requireValue(Number.isInteger(value.decimals) && value.decimals >= 0 && value.decimals <= 20);
    props.decimals = value.decimals;
  }
  return props;
}

// Reconstruct each level. A document cannot supply a run's parameter values or runtime state.
export function layoutOf(input) {
  if (input == null) return null;
  const {sources, parameters, columns, columnProps, view, headingsFromData} = record(input);
  const result = {};
  if (sources !== undefined) {
    result.sources = Object.fromEntries(Object.entries(record(sources)).map(([alias, card]) => {
      const {x, y, w, h} = record(card);
      const position = {x:dimension(x, 0), y:dimension(y, 0)};
      if (w !== undefined || h !== undefined) {
        position.w = dimension(w, 1);
        position.h = dimension(h, 1);
      }
      return [alias, position];
    }));
  }
  if (columns !== undefined) {
    requireValue(Array.isArray(columns));
    result.columns = columns.map(n => n === null ? null : dimension(n, 1));
  }
  if (columnProps !== undefined) {
    requireValue(Array.isArray(columnProps));
    result.columnProps = columnProps.map(properties);
  }
  if (parameters !== undefined) {
    result.parameters = Object.fromEntries(Object.entries(record(parameters)).map(([key, type]) => {
      requireValue(key.trim() && types.has(type));
      return [key, type];
    }));
  }
  if (view !== undefined) {
    requireValue(view === 'sql' || view === 'design');
    result.view = view;
  }
  if (headingsFromData !== undefined) {
    requireValue(typeof headingsFromData === 'boolean');
    result.headingsFromData = headingsFromData;
  }
  return result;
}
