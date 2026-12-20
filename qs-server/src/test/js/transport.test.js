import {test} from 'node:test';
import assert from 'node:assert/strict';
import {createServer} from '../../main/resources/META-INF/resources/js/adapters/http.js';

for (const [body, status, kind] of [
  ['<html>Sign in</html>', 200, 'authentication'],
  ['{', 200, 'invalid'],
  ['null', 200, 'invalid'],
  ['[]', 200, 'success'],
  [null, 204, 'empty'],
  [null, 202, 'accepted'],
  ['{"version":5}', 409, 'conflict'],
  ['{"design":{"sources":[]},"diagnostics":[{"message":"cell"}]}', 422, 'validation']
]) {
  test('classify ' + status + ' as ' + kind + ' (' + body + ')', async () => {
    const transport = createServer(async () => new Response(body, {status}));
    const result = await transport.queries();
    assert.equal(result.kind, kind);
    assert.equal(result.ok, ['success', 'empty', 'accepted'].includes(kind));
    if (status === 409 || status === 422) assert.deepEqual(result.data, JSON.parse(body));
  });
}
test('rejected body read becomes a single transport failure', async () => {
  const response = new Response('[]');
  await response.text();
  let notices = 0;
  const result = await createServer(async () => response, {unreachable: () => ++notices}).queries();
  assert.equal(result.kind, 'unavailable');
  assert.equal(notices, 1);
});

test('bind workspace and reconnect identity at creation and isolate them to the intended operations', async () => {
  const scope = {workspace: 'copy', expectedId: 'target'};
  const requests = [];
  const server = createServer(async (url, init) => {
    requests.push(new Request('https://example.test/' + url, init));
    return new Response(null, {status: 202});
  }, scope);
  scope.expectedId = 'different';
  scope.workspace = 'next';
  await server.sqlite('a+b', 'upload', 0, 2, new Blob(['ab']));
  await server.postgres({name: 'target'});
  await server.queries();
  await server.forget('other');
  assert.deepEqual(requests.map(r => r.headers.get('X-Query-Studio-Project')), Array(4).fill('copy'));
  assert.deepEqual(requests.map(r => r.headers.get('X-Query-Studio-Reconnect')), ['target', 'target', null, null]);
  assert.equal(await requests[0].text(), 'ab');
  assert.equal(new URL(requests[0].url).searchParams.get('name'), 'a+b');
});

test('registration outcome lookup is a read bound to the project and escaped attempt ID',async()=>{
  const requests = [];
  const client = createServer(async (url,options) => {
    requests.push([url,options.method,options.headers]);
    return new Response('{"status":"cancelled"}');
  },{workspace:'project'});
  assert.equal((await client.outcome('a/b')).data.status,'cancelled');
  assert.deepEqual(requests,[['api/personal/attempts/a%2Fb','GET',{'X-Query-Studio-Project':'project'}]]);
});
