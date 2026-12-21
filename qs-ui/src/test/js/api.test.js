// Unit tests for the page's calls to the server, against a fake fetch.
import {test} from 'node:test';
import assert from 'node:assert/strict';
import {createServer, messageOf} from '../../main/resources/META-INF/resources/js/adapters/http.js';

/** A fake fetch that records each call and answers with `status` and `text`. */
function fakeFetch(status = 200, text = '{}') {
  const calls = [];
  const fetch = async (path, options) => {
    calls.push({path, ...options});
    return {ok: status >= 200 && status < 300, status, text: async () => text};
  };
  return {fetch, calls};
}

test('a GET sends no body and no content type, with the session cookie', async () => {
  const {fetch, calls} = fakeFetch();
  await createServer(fetch).connections();
  assert.deepEqual(calls, [{path: 'api/connections', method: 'GET', credentials: 'same-origin', headers: {}, body: undefined}]);
});

test('a POST sends its body as JSON', async () => {
  const {fetch, calls} = fakeFetch();
  await createServer(fetch).parse('northstar', 'SELECT 1');
  assert.deepEqual(calls[0].headers, {'Content-Type': 'application/json'});
  assert.equal(calls[0].body, '{"sql":"SELECT 1","lastColumn":0}');
});

test('an answer is read as JSON, an empty one as no data, and other text as a message', async () => {
  assert.deepEqual(await createServer(fakeFetch(200, '{"a":1}').fetch).queries(), {kind: 'success', ok: true, status: 200, data: {a: 1}});
  assert.deepEqual(await createServer(fakeFetch(204, '').fetch).queries(), {kind: 'empty', ok: true, status: 204, data: null});
  assert.deepEqual(await createServer(fakeFetch(502, 'Bad gateway').fetch).queries(), {kind: 'error', ok: false, status: 502, data: {message: 'Bad gateway'}});
});

test('when the server cannot be reached, the call fails with status 0 and says so once', async () => {
  let told = 0;
  const server = createServer(async () => { throw new TypeError('Failed to fetch'); }, {unreachable: () => told++});
  assert.deepEqual(await server.connections(), {kind: 'unavailable', ok: false, status: 0, data: null});
  assert.equal(told, 1);
});

test('with no one to tell, a server that cannot be reached still fails the call with status 0', async () => {
  const server = createServer(async () => { throw new TypeError('Failed to fetch'); });
  assert.deepEqual(await server.connections(), {kind: 'unavailable', ok: false, status: 0, data: null});
});

test('each call goes to its endpoint, with the connection id encoded', async () => {
  const {fetch, calls} = fakeFetch();
  const server = createServer(fetch);
  const design = {sources: []};
  await server.catalog('a b');
  await server.functions('a b');
  await server.compile('a b', design);
  await server.compile('a b', design, 7);
  await server.addSource('a b', design, {table: ['Orders']});
  await server.addSource('a b', null, {query: 'q1'});
  await server.grid('a b',design,{action:'RENAME_SOURCE',source:'Customers',text:'Buyers'},3);
  await server.parse('a b', 'SELECT 1');
  await server.run('a b', {runId: 'r1', sql: 'SELECT 1'});
  await server.cancel('r1');
  await server.queries();
  await server.query('q1');
  await server.versions('q1');
  await server.createQuery({name: 'n'});
  await server.saveQuery('q1', {name: 'n'});
  await server.deleteQuery('q1');
  assert.deepEqual(calls.map(c => `${c.method} ${c.path}`), [
    'GET api/connections/a%20b/catalog',
    'GET api/connections/a%20b/functions',
    'POST api/v1/connections/a%20b/design:compile',
    'POST api/v1/connections/a%20b/design:compile?revision=7',
    'POST api/connections/a%20b/design:add-source',
    'POST api/connections/a%20b/design:add-source',
    'POST api/v1/connections/a%20b/edits',
    'POST api/v1/connections/a%20b/sql:parse',
    'POST api/v1/connections/a%20b/runs',
    'DELETE api/runs/r1',
    'GET api/queries',
    'GET api/queries/q1',
    'GET api/queries/q1/versions',
    'POST api/queries',
    'PUT api/queries/q1',
    'DELETE api/queries/q1']);
  assert.deepEqual(JSON.parse(calls[4].body), {design, table: ['Orders']});
  assert.deepEqual(JSON.parse(calls[5].body), {design: null, query: 'q1'});
  assert.deepEqual(JSON.parse(calls[7].body),{sql:'SELECT 1',lastColumn:0});
  assert.deepEqual(JSON.parse(calls[6].body), {design,edit:{action:'RENAME_SOURCE',source:'Customers',text:'Buyers'},revision:3});
});

test('messageOf gives the server\'s message, else its diagnostics, else the status', () => {
  assert.equal(messageOf({status: 400, data: {message: 'No such table.'}}), 'No such table.');
  assert.equal(messageOf({status: 422, data: {diagnostics: [{message: 'A.'}, {message: 'B.'}]}}), 'A. B.');
  assert.equal(messageOf({status: 500, data: null}), 'The server answered 500.');
});
