// Reports how much of the page's script modules the browser tests ran, from Chromium's precise coverage.
//
//   mvn -pl qs-server test -Dtest='com.unify.querystudio.server.ui.*Test' -Dui.js-coverage=target/js-coverage
//   node src/test/js/browser-coverage.mjs target/js-coverage
//
// BrowserTest writes one file per test when ui.js-coverage is set. A character counts as run if any test
// ran it; a line counts as run if any of its code ran. Lines no test ran are listed by file.
import {readdirSync, readFileSync} from 'node:fs';
import {join} from 'node:path';

const MODULES = new URL('../../main/resources/META-INF/resources/js/', import.meta.url);
const dir = process.argv[2];
if (!dir) { console.error('Usage: node browser-coverage.mjs <coverage directory>'); process.exit(2); }

const files = new Map(); // module name -> {source, covered: boolean[]}
for (const name of readdirSync(dir).filter(n => n.endsWith('.json'))) {
  for (const script of JSON.parse(readFileSync(join(dir, name), 'utf8')).result) {
    const module = script.url.match(/\/js\/([\w-]+\.js)$/)?.[1];
    if (!module) continue;
    if (!files.has(module)) {
      const source = readFileSync(new URL(module, MODULES), 'utf8').replace(/\r\n/g, '\n');
      files.set(module, {source, covered: new Array(source.length).fill(false)});
    }
    const {source, covered} = files.get(module);
    const counts = new Array(source.length).fill(0);
    // Ranges nest, and an inner range comes after the one around it, so later ones win.
    for (const fn of script.functions) {
      for (const r of fn.ranges) counts.fill(r.count, r.startOffset, Math.min(r.endOffset, source.length));
    }
    counts.forEach((c, i) => { if (c > 0) covered[i] = true; });
  }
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
  console.log(`${module}: lines ${(100 * runLines / codeLines).toFixed(1)}% (${codeLines - runLines} of ${codeLines} not run), code ${(100 * runChars / codeChars).toFixed(1)}%`);
  const ranges = [];
  for (const n of unrun) {
    const last = ranges.at(-1);
    if (last && n === last[1] + 1) last[1] = n; else ranges.push([n, n]);
  }
  for (const [a, b] of ranges) console.log(`  ${a === b ? a : `${a}-${b}`}: ${lines[a - 1].trim().slice(0, 100)}`);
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
      if (parts.length && !comment && !unrun.includes(n + 1)) console.log(`  ${n + 1} in part: ${parts.map(p => p.slice(0, 80)).join(' | ')}`);
      offset += line.length + 1;
    });
  }
}

