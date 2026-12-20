import {parse} from 'acorn';
import {simple} from 'acorn-walk';
import {analyze} from 'eslint-scope';

// Each edge points to a permitted source dependency. The composition root wires the layers.
const allowed = {
  contracts: [],
  editor: ['contracts'],
  projects: ['contracts'],
  ports: ['contracts'],
  projections: ['contracts', 'editor', 'projects'],
  application: ['contracts', 'editor', 'projects', 'projections', 'ports'],
  adapters: ['contracts', 'ports', 'projects'],
  presenters: ['contracts', 'projections'],
  ui: ['contracts'],
  tour: ['contracts'],
  bootstrap: ['contracts', 'application', 'adapters', 'presenters', 'ui', 'tour']
};

// Each legacy exception expires when its owner is extracted.
const legacy = new Map();
for (const entry of ['js/main.js', 'unify/js/main.js']) {
  legacy.set(entry, {task: 'M19', imports: ['js/bootstrap.js'], globals: []});
}
const add = (name, task, imports, globals) => legacy.set('js/' + name + '.js',
  {task, imports: imports.map(n => 'js/' + n + '.js'), globals: globals.split(' ')});
add('text', 'M13', ['ui/markup', 'contracts/types'], 'navigator');
add('view', 'M13', ['editor/design', 'text', 'ui/markup'], '');
add('demo', 'M14', [], 'CSS Event KeyboardEvent MouseEvent Node document setTimeout window');
add('legacy-controller', 'M13', ['adapters/http', 'ui/connections', 'application/connections', 'application/library', 'application/projections/connections', 'demo', 'editor/design', 'text', 'view', 'ui/dialog', 'ui/shell', 'ui/menu', 'application/projections/commands', 'application/preview', 'application/sql', 'application/documents', 'editor/transition'],
  'CSS Event Option document getComputedStyle getSelection innerHeight innerWidth requestAnimationFrame window');

function layer(path) {
  if (legacy.has(path)) return 'legacy';
  if (path === 'js/bootstrap.js') return 'bootstrap';
  const [root, group, sub] = path.split('/');
  if (root !== 'js' || !sub) return;
  if (group === 'application' && ['ports', 'projections'].includes(sub)) return sub;
  if (Object.hasOwn(allowed, group) && !['bootstrap', 'ports', 'projections'].includes(group)) return group;
}

const language = new Set(('Array ArrayBuffer BigInt Boolean Date Error EvalError Infinity Intl JSON Map Math NaN Number Object Promise Proxy RangeError ReferenceError Reflect RegExp Set String Symbol SyntaxError TextEncoder TypeError URIError WeakMap WeakSet ' +
  'decodeURI decodeURIComponent encodeURI encodeURIComponent isFinite isNaN parseFloat parseInt undefined structuredClone').split(' '));
const presentation = new Set(('document CSS Node Element HTMLElement Event KeyboardEvent MouseEvent PointerEvent Option ' +
  'ResizeObserver getComputedStyle getSelection requestAnimationFrame cancelAnimationFrame innerWidth innerHeight').split(' '));

function inspect(path, source, issues) {
  const group = layer(path);
  const exception = legacy.get(path);
  if (!group) issues.add('unclassified browser module: ' + path);
  const ast = parse(source, {ecmaVersion: 'latest', sourceType: 'module', ranges: true});
  const globals = analyze(ast, {ecmaVersion: 2022, sourceType: 'module'}).globalScope.through;
  const dom = group === 'ui' || ['js/tour/panel.js', 'js/tour/driver.js'].includes(path);
  const free = new Set(globals.map(ref => ref.identifier));
  for (const {name} of free) {
    if (language.has(name) || group === 'adapters' || exception?.globals.includes(name)) continue;
    if (dom && presentation.has(name)) continue;
    issues.add(path + ' uses forbidden global ' + name);
  }

  const imports = new Set();
  function dependency({source}) {
    if (!source) return; // local export
    const specifier = source.type === 'TemplateLiteral' && !source.expressions.length
      ? source.quasis[0].value.cooked : source.value;
    if (typeof specifier !== 'string') {
      issues.add(path + ' has an unresolved dynamic import');
    } else if (!/^\.{1,2}\//.test(specifier)) {
      issues.add(path + ' has an external or non-relative import: ' + specifier);
    } else {
      imports.add(decodeURIComponent(new URL(specifier, 'https://app.invalid/' + path).pathname.slice(1)));
    }
  }
  simple(ast, {
    ImportDeclaration: dependency, ImportExpression: dependency,
    ExportNamedDeclaration: dependency, ExportAllDeclaration: dependency,
    MemberExpression(node) {
      if (group === 'adapters' || exception || !free.has(node.object)) return;
      const name = node.object.name + '.' + (node.computed ? node.property.value : node.property.name);
      if (['Date.now', 'Math.random'].includes(name)) issues.add(path + ' uses ' + name);
    }
  });
  return imports;
}

export function violations(sources) {
  const issues = new Set();
  const graph = new Map(Object.entries(sources).map(([path, source]) => [path, inspect(path, source, issues)]));
  const done = new Set();
  function visit(path, chain) {
    if (chain.includes(path)) {
      issues.add('Import cycle: ' + [...chain, path].join(' -> '));
      return;
    }
    if (done.has(path)) return;
    const from = layer(path);
    const next = [...chain, path];
    for (const target of graph.get(path)) {
      const to = layer(target);
      const trace = [...next, target].join(' -> ');
      if (!graph.has(target)) {
        issues.add('missing module: ' + trace);
        continue;
      }
      // M13 removes this single migration edge when the last surface is extracted.
      const bridge = path === 'js/bootstrap.js' && target === 'js/legacy-controller.js';
      const permitted = from === 'legacy' ? legacy.get(path).imports.includes(target)
        : bridge || from === to || allowed[from]?.includes(to);
      if (!permitted) issues.add('Forbidden dependency: ' + trace);
      visit(target, next);
    }
    done.add(path);
  }
  // Start at consumers so a forbidden dependency inside a helper includes its caller.
  const imported = new Set([...graph.values()].flatMap(edges => [...edges]));
  for (const path of graph.keys()) if (!imported.has(path)) visit(path, []);
  for (const path of graph.keys()) visit(path, []);
  return [...issues];
}
