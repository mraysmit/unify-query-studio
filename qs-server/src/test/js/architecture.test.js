import test from 'node:test';
import assert from 'node:assert/strict';
import {readdirSync, readFileSync} from 'node:fs';
import {fileURLToPath} from 'node:url';
import {join, sep} from 'node:path';
import {violations} from './architecture.mjs';

test('the shipped browser modules respect their declared dependencies', () => {
  const root = fileURLToPath(new URL('../../main/resources/META-INF/resources/', import.meta.url));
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
