import test from 'node:test';
import assert from 'node:assert/strict';
import {readdirSync, readFileSync} from 'node:fs';
import {fileURLToPath} from 'node:url';
import {join, sep} from 'node:path';
import {parse} from 'acorn';
import {violations} from './architecture.mjs';

const web = new URL('../../main/resources/META-INF/resources/', import.meta.url);

test('the two entries delegate once to the same bootstrap and contain no feature logic', () => {
  const controller = new URL('js/bootstrap.js', web);
  for (const path of ['js/main.js', 'unify/js/main.js']) {
    const entry = new URL(path, web);
    const {body} = parse(readFileSync(entry, 'utf8'), {sourceType: 'module', ecmaVersion: 'latest'});
    assert.equal(body.length, 1, path);
    assert.equal(body[0].type, 'ImportDeclaration', path);
    assert.equal(new URL(body[0].source.value, entry).href, controller.href);
  }
});

test('Unify has no private copy of the modules or their Node suites', () => {
  const scripts = readdirSync(new URL('unify/js/', web), {recursive: true});
  assert.deepEqual(scripts.filter(path => path.endsWith('.js')), ['main.js']);
  const suites = readdirSync(new URL('./', import.meta.url), {recursive: true});
  assert.deepEqual(suites.filter(path => path.startsWith('unify' + sep) && path.endsWith('.test.js')), []);
});

test('the shipped browser modules respect their declared dependencies', () => {
  const root = fileURLToPath(web);
  const sources = Object.fromEntries(readdirSync(root, {recursive: true})
    .filter(path => path.endsWith('.js'))
    .map(path => [path.split(sep).join('/'), readFileSync(join(root, path), 'utf8')]));
  assert.deepEqual(violations(sources), []);
});

test('presentation code can mount and emit intent without access to services', () => {
  assert.deepEqual(violations({
    'js/ui/menu.js': `
      import {save} from '../contracts/commands.js';
      // import {api} from '../adapters/network.js'
      const label = "window.fetch()";
      export function mount(emit, location) {
        const button = document.createElement('button');
        button.onclick = () => emit({type:save, location});
        return button;
      }`,
    'js/contracts/commands.js': "export const save = 'save';",
    'js/application/projections/list.js': 'export const rows = state => state.rows;',
    'js/presenters/list.js': "export {rows} from '../application/projections/list.js';",
    'js/adapters/network.js': "export const read = url => fetch(url);"
  }), []);
});

for (const statement of [
  "import '../adapters/network.js'",
  "import {read} from '../adapters/network.js'",
  "export * from '../adapters/network.js'",
  "export {read} from '../adapters/network.js'",
  "const lazy = () => import('../adapters/network.js?v=2')",
  "const lazy = () => import(`../adapters/network.js`)"
]) {
  test('UI cannot load an adapter through ' + statement, () => {
    const issues = violations({'js/ui/menu.js': statement, 'js/adapters/network.js': 'export const read = 1;'});
    assert.match(issues.join('\n'), /js\/ui\/menu.js.*js\/adapters\/network.js/);
  });
}

test('a transitive reverse dependency reports the entire chain', () => {
  const issues = violations({
    'js/ui/menu.js': "import '../contracts/index.js'",
    'js/contracts/index.js': "export * from './commands.js'",
    'js/contracts/commands.js': "import '../application/save.js'",
    'js/application/save.js': ''
  });
  assert.ok(issues.some(s => s.includes('js/ui/menu.js -> js/contracts/index.js -> js/contracts/commands.js -> js/application/save.js')), issues.join('\n'));
});

test('cycles through dynamic imports and re-exports are rejected', () => {
  const issues = violations({
    'js/editor/a.js': "export * from './b.js'",
    'js/editor/b.js': "const load = () => import('./a.js')"
  });
  assert.match(issues.join('\n'), /cycle.*a\.js.*b\.js.*a\.js/i);
});

for (const [path, source, reason] of [
  ['ui/grid', "const load = path => import(path)", 'dynamic import'],
  ['ui/grid', "import 'https://example.invalid/service.js'", 'external'],
  ['ui/grid', "import '../contracts/absent.js'", 'missing'],
  ['ui/grid', "import '../design.js'", 'design.js'],
  ['ui/grid', 'const request = fetch', 'fetch'],
  ['ui/grid', "const get = () => globalThis['fetch']", 'globalThis'],
  ['ui/grid', 'window.sessionStorage.clear()', 'window'],
  ['ui/grid', 'navigator.clipboard.readText()', 'navigator'],
  ['application/session', 'const doc = document', 'document'],
  ['application/session', 'setTimeout(() => {}, 1)', 'setTimeout'],
  ['editor/query', 'const id = crypto.randomUUID()', 'crypto'],
  ['projects/layout', 'const at = Date.now()', 'Date.now'],
  ['contracts/value', 'const id = Math.random()', 'Math.random'],
  ['presenters/status', 'const name = localStorage.name', 'localStorage'],
  ['tour/coordinator', 'const panel = document.body', 'document'],
  ['more/unknown', '', 'unclassified'],
  ['another', 'window.fetch()', 'unclassified']
]) {
  test(path + ' rejects ' + reason, () => {
    const issues = violations({['js/' + path + '.js']: source, 'js/design.js': ''});
    assert.ok(issues.some(issue => issue.includes(reason)), issues.join('\n'));
  });
}

test('the production composition root has no designer controller or shared application state in UI', () => {
  const scripts = readdirSync(new URL('js/',web),{recursive:true});
  assert.ok(!scripts.includes('legacy-controller.js'));
  assert.ok(scripts.includes('application' + sep + 'workspace.js'));
  for (const path of scripts.filter(s=>s.startsWith('ui'+sep) && s.endsWith('.js'))) {
    const source = readFileSync(new URL('js/'+path.split(sep).join('/'),web),'utf8');
    assert.doesNotMatch(source,/\b(?:server|api|session|services|library|prefs|sqlWorkflow|preview|documents)\.(?:\w+)\(/,path);
    assert.doesNotMatch(source,/\bq\.\w+\s*=(?!=)/,path);
  }
});

test('both pages share structural styles with a complete palette for each theme', () => {
  const text = path => readFileSync(new URL(path,web),'utf8');
  for (const [page,theme] of [['index','access'],['unify','unify']]) {
    const html = text(page+'.html');
    assert.ok(html.includes('href="css/designer.css"'),page);
    assert.ok(html.includes('href="css/'+theme+'.css"'),page);
    assert.ok(html.includes('href="css/projects.css"'),page);
    const style = text('css/'+theme+'.css');
    for (const [,name] of text('css/designer.css').matchAll(/var\((--theme-[\w-]+)\)/g)) {
      assert.ok(style.includes(name+':'),theme+' is missing '+name);
    }
  }
});
