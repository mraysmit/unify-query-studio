import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync, readdirSync} from 'node:fs';

const read = path => readFileSync(new URL(path, import.meta.url), 'utf8');
const spec = read('../../../../docs/ui-concept-specification.md').split('## Behaviour checklist')[1];
const retired = new Set(['C6', 'G15', 'R11', ...Array.from({length: 9}, (_, i) => 'U' + (i + 1))]);
const active = [...spec.matchAll(/^- ([A-Z]\d+)\./gm)].map(m => m[1]).filter(id => !retired.has(id));

test('each active behaviour has a walkthrough or an explicit browser-only assignment on both pages', () => {
  const map = read('../../../../docs/demo-coverage.md');
  const rows = [...map.matchAll(/^\| `(\w+)` \| ([A-Z0-9 ,]+) \|/gm)];
  const assigned = rows.flatMap(m => m[2].split(', '));
  assert.deepEqual(assigned.sort(), [...active].sort(), 'assign every active checklist item exactly once');
  const scenarios = rows.map(m => m[1]).filter(id => id !== 'browser');
  for (const prefix of ['', 'unify/']) {
    const demo = read('../../main/resources/META-INF/resources/' + prefix + 'js/demo.js');
    const registered = [...demo.matchAll(/^\s*id: '(\w+)', title: .*run: async/gm)].map(m => m[1]);
    assert.deepEqual(registered.sort(), [...scenarios].sort(), prefix + 'demo scenarios match the map');
  }
});

test('checklist entries have corresponding browser tests', () => {
  for (const page of ['ui', 'unifyui']) {
    const dir = new URL('../java/com/unify/querystudio/server/' + page + '/', import.meta.url);
    const suites = readdirSync(dir).filter(name => name.endsWith('Test.java')).map(name => read(new URL(name, dir))).join('\n');
    const methods = new Set([...suites.matchAll(/void ([a-z]\d+)_/g)].map(m => m[1].toUpperCase()));
    // Unify's layout test includes both logos. The full run and SQL test exercise the headings scenario.
    const shared = {U11: 'U10', D10: 'D1'};
    for (const id of active) {
      if (page === 'ui' && ['U10', 'U11'].includes(id)) continue;
      assert.ok(methods.has(shared[id] || id), page + ' is missing a test for ' + id);
    }
  }
});
