// Reports how much of the page's script modules the tests ran, from V8's precise coverage: the browser
// tests' (Chromium) and, if given, the unit tests' (Node), counted together.
//
//   mvn -pl qs-api test -Dtest='BrowserMatrixTest,ApiArchitectureTest,com.unify.querystudio.server.ui.*Test,com.unify.querystudio.server.unifyui.*Test' -Dui.js-coverage=target/js-coverage
//   cd qs-ui
//   node src/test/js/unit-coverage.mjs target/js-unit-coverage
//   node src/test/js/browser-coverage.mjs ../qs-api/target/js-coverage target/js-unit-coverage --matrix --parts --check --out=../test-reports/qs-ui/browser-coverage.txt
//
// BrowserTest writes one file per test when ui.js-coverage is set. A character counts as run if any test
// ran it; a line counts as run if any of its code ran. Lines no test ran are listed by file; --parts lists
// the code no test ran on lines that ran in part, and --check fails unless every module is fully run.
import {createHash, randomUUID} from 'node:crypto';
import {existsSync, mkdirSync, readdirSync, readFileSync, writeFileSync} from 'node:fs';
import {basename, dirname, join, relative, sep} from 'node:path';
import {fileURLToPath} from 'node:url';

// The page's modules by their path under the served root: js/… for the page at /, unify/js/… for /unify.html.
const root = fileURLToPath(new URL('../../main/resources/META-INF/resources/', import.meta.url));
const dirs = process.argv.slice(2).filter(a => !a.startsWith('--'));
if (!dirs.length) { console.error('Usage: node browser-coverage.mjs <coverage directory>... [--parts] [--check]'); process.exit(2); }

// Derive the denominator from disk. V8 never reports a module that no test loaded.
const files = new Map();
const entries = new Map([['js/main.js', '/'], ['unify/js/main.js', '/unify.html']]);
const browserEntries = new Set();
const hash = createHash('sha256');
for (const path of readdirSync(root, {recursive: true}).sort()) {
  if (!/\.(js|html|css)$/.test(path)) continue;
  const name = path.split(sep).join('/');
  // Preserve the original line endings so the offsets match Chromium and Node.
  const source = readFileSync(join(root, path), 'utf8');
  hash.update(JSON.stringify([name, source]));
  if (name.endsWith('.js')) files.set(name, {source, covered: new Array(source.length).fill(false)});
}

// The bytes of the web build identify the revision, including local changes between commits.
// Isolate runs even when their builds match. Never remove files from a user-supplied directory.
const revision = hash.digest('hex');
if (process.argv.includes('--begin')) {
  const id = randomUUID();
  const run = join(dirs[0], id);
  mkdirSync(run, {recursive: true});
  writeFileSync(join(run, 'revision'), revision);
  writeFileSync(join(dirs[0], 'current'), id);
  console.log(run);
  process.exit(0);
}

function currentRun(dir) {
  const marker = join(dir, 'current');
  const id = existsSync(marker) && readFileSync(marker, 'utf8');
  const stamp = id && /^[a-f0-9-]{36}$/.test(id) && join(dir, id, 'revision');
  if (!stamp || !existsSync(stamp) || readFileSync(stamp, 'utf8') !== revision) {
    console.error('Stale coverage or missing revision in ' + dir + '. Run the tests again.');
    process.exit(1);
  }
  return join(dir, id);
}

function moduleName(url) {
  if (/^https?:\/\//.test(url)) return decodeURIComponent(new URL(url).pathname.slice(1));
  if (url.startsWith('file:')) return relative(root, fileURLToPath(url)).split(sep).join('/');
  if (/^(?:[A-Za-z]:)?[\\/]/.test(url)) return relative(root, url.replaceAll('\\', '/')).split(sep).join('/');
}

// The report goes to the console and, with --out, to a file that outlives target/.
const out = process.argv.find(a => a.startsWith('--out='))?.slice('--out='.length);
const report = [];
const say = text => { report.push(text); console.log(text); };
const complain = text => { report.push(text); console.error(text); };

const runs = dirs.map(currentRun);
const executed = new Set();
for (const name of runs.flatMap(dir => readdirSync(dir).filter(n => n.endsWith('.json')).map(n => join(dir, n)))) {
  for (const script of JSON.parse(readFileSync(name, 'utf8')).result) {
    const module = moduleName(script.url);
    const file = files.get(module);
    if (!file) continue;
    const {source, covered} = file;
    const counts = new Array(source.length).fill(0);
    // Ranges nest, and an inner range comes after the one around it, so later ones win.
    for (const fn of script.functions) {
      for (const r of fn.ranges) counts.fill(r.count, r.startOffset, Math.min(r.endOffset, source.length));
    }
    if (entries.has(module) && /^https?:\/\//.test(script.url) && counts.some(c => c > 0)) {
      browserEntries.add(module);
      if (dirname(name) === runs[0]) {
        const test = basename(name, '.json').replace(/-\d+$/, '');
        executed.add(entries.get(module) + ' ' + test);
      }
    }
    counts.forEach((c, i) => { if (c > 0) covered[i] = true; });
  }
}

let full = true;
if (process.argv.includes('--matrix')) {
  const matrix = join(runs[0], 'browser-matrix.tsv');
  const rows = existsSync(matrix) ? readFileSync(matrix, 'utf8').trim().split(/\r?\n/).slice(1) : [];
  if (!rows.length) {
    complain('Missing browser matrix. Include BrowserMatrixTest in this Maven run.');
    full = false;
  }
  let found = 0;
  for (const row of rows) {
    const [route, profile, suite, method] = row.split('\t');
    const prefix = route === '/unify.html' ? 'Unify' : '';
    if (executed.has(route + ' ' + prefix + suite + '-' + method)) found++;
    else {
      complain('Missing browser execution: ' + route + ' ' + profile + ' ' + suite + '.' + method);
      full = false;
    }
  }
  say('Browser cases: ' + found + ' of ' + rows.length);
}
for (const [module, route] of entries) {
  if (!files.has(module)) complain('Missing page entry: ' + module);
  const ran = browserEntries.has(module);
  say('Browser entry ' + route + ': ' + (ran ? 'executed' : 'missing'));
  if (!ran) full = false;
}
for (const [module, {source, covered}] of [...files].sort()) {
  const lines = source.split('\n');
  let offset = 0, codeLines = 0, runLines = 0, codeChars = 0, runChars = 0;
  const unrun = [];
  lines.forEach((line, n) => {
    const code = [...line].map((ch, i) => offset + i).filter(i => !/\s/.test(source[i]));
    const comment = /^\s*(\/\/|\/\*|\*)/.test(line);
    if (code.length && !comment) {
      codeLines++;
      codeChars += code.length;
      const ran = code.filter(i => covered[i]).length;
      runChars += ran;
      if (ran) runLines++; else unrun.push(n + 1);
    }
    offset += line.length + 1;
  });
  if (runLines < codeLines || runChars < codeChars) full = false;
  say(`${module}: lines ${(100 * runLines / codeLines).toFixed(1)}% (${codeLines - runLines} of ${codeLines} not run), code ${(100 * runChars / codeChars).toFixed(1)}%`);
  const ranges = [];
  for (const n of unrun) {
    const last = ranges.at(-1);
    if (last && n === last[1] + 1) last[1] = n; else ranges.push([n, n]);
  }
  for (const [a, b] of ranges) say(`  ${a === b ? a : `${a}-${b}`}: ${lines[a - 1].trim().slice(0, 100)}`);
  if (process.argv.includes('--parts')) {
    // Lines that ran in part: the code on them that no test ran, such as an untaken branch.
    offset = 0;
    lines.forEach((line, n) => {
      const parts = [];
      let part = '';
      [...line].forEach((ch, i) => {
        const at = offset + i;
        if (!/\s/.test(ch) && !covered[at]) part += ch;
        else if (/\s/.test(ch) && part && !covered[at + 1]) part += ch;
        else if (part) { parts.push(part.trim()); part = ''; }
      });
      if (part) parts.push(part.trim());
      const comment = /^\s*(\/\/|\/\*|\*)/.test(line);
      if (parts.length && !comment && !unrun.includes(n + 1)) say(`  ${n + 1} in part: ${parts.map(p => p.slice(0, 80)).join(' | ')}`);
      offset += line.length + 1;
    });
  }
}
const failed = process.argv.includes('--check') && !full;
if (failed) complain('Not every line and branch of the page\'s modules was run.');
if (out) {
  mkdirSync(dirname(out), {recursive: true});
  writeFileSync(out, report.join('\n') + '\n');
}
if (failed) process.exit(1);
