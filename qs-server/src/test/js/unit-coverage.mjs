// Runs the unit tests with V8's precise coverage written to the directory given, for browser-coverage.mjs
// to count with the browser tests' coverage.
//
//   node src/test/js/unit-coverage.mjs target/js-unit-coverage
import {spawnSync} from 'node:child_process';
import {rmSync} from 'node:fs';
import {resolve} from 'node:path';

const dir = process.argv[2];
if (!dir) { console.error('Usage: node unit-coverage.mjs <coverage directory>'); process.exit(2); }
rmSync(dir, {recursive: true, force: true});
const run = spawnSync(process.execPath, ['--test', 'src/test/js/**/*.test.js'],
  {stdio: 'inherit', env: {...process.env, NODE_V8_COVERAGE: resolve(dir)}});
process.exit(run.status ?? 1);
