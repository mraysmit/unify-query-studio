import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {createDemo} from '../../main/resources/META-INF/resources/js/tour/driver.js';

const read = path => readFileSync(new URL(path, import.meta.url), 'utf8');
const spec = read('../../../../docs/FUNCTIONAL_DESIGN.md').split('## Behaviour checklist')[1];
const retired = new Set(['C6', 'G15', 'R11', ...Array.from({length: 9}, (_, i) => 'U' + (i + 1))]);
const active = [...spec.matchAll(/^- ([A-Z]\d+)\./gm)].map(m => m[1]).filter(id => !retired.has(id));

test('each active behaviour has a walkthrough or an explicit browser-only assignment on both pages', () => {
  const map = read('../../../../docs/IMPLEMENTATION_PLAN.md').split('## Automated demo coverage')[1];
  const rows = [...map.matchAll(/^\| `(\w+)` \| ([A-Z0-9 ,]+) \|/gm)];
  const assigned = rows.flatMap(m => m[2].split(', '));
  assert.deepEqual(assigned.sort(), [...active].sort(), 'assign every active checklist item exactly once');
  const scenarios = rows.map(m => m[1]).filter(id => id !== 'browser');
  const {scenarios: registered} = createDemo();
  assert.deepEqual(registered.map(s => s.id).sort(), [...scenarios].sort(), 'shared scenarios match the map');
  for (const scenario of registered) {
    assert.ok(scenario.title.trim(), scenario.id);
    assert.equal(typeof scenario.run, 'function', scenario.id);
  }
});

test('checklist entries have corresponding browser tests', () => {
  // BrowserMatrixTest verifies these assignments against JUnit, including inherited methods.
  const rows = read('../../../../qs-api/src/test/resources/browser-baseline.tsv').trim().split(/\r?\n/).slice(1);
  for (const page of ['/', '/unify.html']) {
    const covered = new Set();
    for (const row of rows) {
      const [ids, routes, suites, method] = row.split('\t');
      assert.ok(suites && method, row);
      if (ids === '-' || (routes !== 'both' && routes !== page)) continue;
      for (const id of ids.split(',')) covered.add(id);
    }
    const expected = active.filter(id => page !== '/' || !['U10', 'U11'].includes(id));
    assert.deepEqual([...covered].sort(), expected.sort(), page);
  }
});
