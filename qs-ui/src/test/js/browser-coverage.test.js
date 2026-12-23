import test from 'node:test';
import assert from 'node:assert/strict';
import {spawnSync} from 'node:child_process';
import {copyFileSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {dirname, join} from 'node:path';
import {pathToFileURL} from 'node:url';

const code = 'const answer = ready ? 42 : 0;\n';
const modules = ['js/main.js', 'unify/js/main.js', 'js/application/open.js', 'js/editor/open.js'];

// Exercise the CLI against an isolated web root and precise coverage in the format emitted by V8.
function report(t, change, afterCapture = () => {}, options = []) {
  const dir = mkdtempSync(join(tmpdir(), 'qs coverage '));
  t.after(() => rmSync(dir, {recursive: true, force: true}));
  const cli = join(dir, 'test/js/browser-coverage.mjs');
  const root = join(dir, 'main/resources/META-INF/resources');
  mkdirSync(dirname(cli), {recursive: true});
  copyFileSync(new URL('./browser-coverage.mjs', import.meta.url), cli);
  const result = modules.map(name => {
    const path = join(root, name);
    mkdirSync(dirname(path), {recursive: true});
    writeFileSync(path, code);
    return {url: 'http://localhost:8081/' + name, functions: [
      {ranges: [{startOffset: 0, endOffset: code.length, count: 1}]}
    ]};
  });
  change(result, root);
  const begin = () => {
    const init = spawnSync(process.execPath, [cli, '--begin', dir], {encoding: 'utf8'});
    assert.equal(init.status, 0, init.stderr);
    return init.stdout.trim();
  };
  const capture = begin();
  writeFileSync(join(capture, 'run.json'), JSON.stringify({result}));
  afterCapture(root, begin, capture, result);
  const run = spawnSync(process.execPath, [cli, dir, '--check', '--parts', ...options], {encoding: 'utf8'});
  assert.ifError(run.error);
  return run;
}

test('unloaded production scripts remain in the report, including the second theme entry', t => {
  const run = report(t, scripts => scripts.splice(1, 2));
  assert.match(run.stdout, /unify\/js\/main\.js: lines 0\.0%/);
  assert.match(run.stdout, /js\/application\/open\.js: lines 0\.0%/);
  assert.equal(run.status, 1, run.stderr);
});

function matrixReport(t, second) {
  return report(t, () => {}, (_, begin, capture, scripts) => {
    writeFileSync(join(capture, 'browser-matrix.tsv'), [
      'route\tprofile\tsuite\tmethod\ttargets',
      '/\tdefault\tProjectTest\tf1_save\tSQLite',
      '/unify.html\tdefault\tProjectTest\tf1_save\tSQLite'
    ].join('\r\n'));
    writeFileSync(join(capture, 'ProjectTest-f1_save.json'), JSON.stringify({result: [scripts[0]]}));
    if (second !== null) writeFileSync(join(capture, 'UnifyProjectTest-f1_save-1.json'),
      JSON.stringify({result: [scripts[second]]}));
  }, ['--matrix']);
}

test('combined full coverage cannot conceal an omitted browser test', t => {
  const run = matrixReport(t, null);
  assert.match(run.stderr, /Missing browser execution: \/unify.html default ProjectTest.f1_save/);
  assert.equal(run.status, 1);
});

test('a test loading the wrong page cannot satisfy its discovery row', t => {
  const run = matrixReport(t, 0);
  assert.match(run.stderr, /Missing browser execution: \/unify.html default ProjectTest.f1_save/);
  assert.equal(run.status, 1);
});

test('a reload belongs to its original test and counts only once', t => {
  const run = matrixReport(t, 1);
  assert.equal(run.status, 0, run.stderr);
  assert.match(run.stdout, /Browser cases: 2 of 2/);
});

test('a capture without the discovery report fails the full matrix gate', t => {
  const run = report(t, () => {}, () => {}, ['--matrix']);
  assert.match(run.stderr, /Missing browser matrix/);
  assert.equal(run.status, 1);
});

test('uncommitted same-length edits invalidate earlier results', t => {
  const run = report(t, () => {}, root => {
    writeFileSync(join(root, modules[2]), code.replace('42', '73'));
  });
  assert.match(run.stderr, /Stale coverage/);
  assert.equal(run.status, 1);
});

test('a new run cannot inherit any hit from the preceding run', t => {
  const run = report(t, () => {}, (_, begin) => {
    writeFileSync(join(begin(), 'partial.json'), JSON.stringify({result: []}));
  });
  assert.match(run.stdout, /js\/main\.js: lines 0\.0%/);
  assert.equal(run.status, 1);
});

test('a covered namesake cannot mask an unexecuted nested module', t => {
  const run = report(t, scripts => { scripts[2].functions[0].ranges[0].count = 0; });
  assert.match(run.stdout, /js\/application\/open\.js: lines 0\.0%/);
  assert.match(run.stdout, /js\/editor\/open\.js: lines 100\.0%/);
  assert.equal(run.status, 1, run.stderr);
});

test('a partial branch in a nested module fails even when its line ran', t => {
  const run = report(t, scripts => {
    const startOffset = code.indexOf('42');
    scripts[3].functions[0].ranges.push({startOffset, endOffset: startOffset + 2, count: 0});
  });
  assert.match(run.stdout, /js\/editor\/open\.js: lines 100\.0%.*\n\s*1 in part: 42/);
  assert.equal(run.status, 1, run.stderr);
});

test('browser queries, escaped file URLs and Windows separators map to the same web root', t => {
  const run = report(t, (scripts, root) => {
    scripts[0].url += '?v=2#entry';
    scripts[2].url = pathToFileURL(join(root, modules[2])).href;
    scripts[3].url = join(root, modules[3]).replaceAll('/', '\\');
  });
  assert.equal(run.status, 0, run.stderr);
  for (const name of modules) assert.ok(run.stdout.includes(name + ': lines 100.0%'), run.stdout);
});

test('a similarly named script outside the web root cannot supply missing coverage', t => {
  const run = report(t, (scripts, root) => {
    scripts[0].url = pathToFileURL(join(root, '../other/js/main.js')).href;
  });
  assert.match(run.stdout, /^js\/main\.js: lines 0\.0%/m);
  assert.equal(run.status, 1, run.stderr);
});

test('a deleted page entry fails even if every remaining script ran', t => {
  const run = report(t, (scripts, root) => {
    rmSync(join(root, 'unify/js/main.js'));
    scripts.splice(1, 1);
  });
  assert.match(run.stderr, /Missing page entry: unify\/js\/main\.js/);
  assert.equal(run.status, 1, run.stderr);
});

test('Node coverage cannot substitute for loading each page in the browser', t => {
  const run = report(t, (scripts, root) => {
    scripts[1].url = pathToFileURL(join(root, modules[1])).href;
  });
  assert.match(run.stdout, /Browser entry \/: executed/);
  assert.match(run.stdout, /Browser entry \/unify\.html: missing/);
  assert.equal(run.status, 1, run.stderr);
});

test('the report is also kept in the file named, complete even when the check fails', t => {
  const dir = mkdtempSync(join(tmpdir(), 'qs report '));
  t.after(() => rmSync(dir, {recursive: true, force: true}));
  const out = join(dir, 'kept/coverage.txt');
  const run = report(t, scripts => scripts.splice(1, 2), () => {}, ['--out=' + out]);
  assert.equal(run.status, 1, run.stderr);
  const kept = readFileSync(out, 'utf8');
  assert.match(kept, /js\/application\/open\.js: lines 0\.0%/);
  assert.match(kept, /Not every line and branch/);
});
