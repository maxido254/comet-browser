'use strict';
// Drives the Aria class against a fake JSON-RPC server (no aria2c needed).
const assert = require('assert');
const http = require('http');
const { Aria } = require('../src/main/aria');
const calls = [];
const srv = http.createServer((req, res) => {
  let b = ''; req.on('data', (d) => b += d); req.on('end', () => {
    const j = JSON.parse(b); calls.push(j);
    const r = { jsonrpc: '2.0', id: j.id };
    const f = (o) => ({ gid: 'g', status: 'active', totalLength: '1000', completedLength: '250', downloadSpeed: '50', uploadSpeed: '0', connections: '3', files: [{ path: '/d/x.mp4' }], dir: '/d', ...o });
    if (j.method === 'aria2.tellActive') r.result = [f({ gid: 'm1', followedBy: ['t1'], bittorrent: {} }), f({ gid: 't1', bittorrent: { info: { name: 'Ubuntu ISO' } } }), f({ gid: 'h1' })];
    else if (j.method === 'aria2.tellWaiting') r.result = [];
    else if (j.method === 'aria2.tellStopped') r.result = [f({ gid: 'e1', status: 'error', errorMessage: 'boom' })];
    else r.result = 'ok';
    res.end(JSON.stringify(r));
  });
});
srv.listen(0, '127.0.0.1', async () => {
  const a = new Aria({ binDir: '/nope', dataDir: '/tmp', trackersFile: '/nope', getSettings: () => ({}) });
  a.port = srv.address().port; a.proc = {};
  let got; a.on('update', (l) => { got = l; });
  await a.poll();
  assert.strictEqual(got.length, 3, 'the [METADATA] task is hidden');
  const t = got.find((x) => x.gid === 't1');
  assert.strictEqual(t.kind, 'torrent'); assert.strictEqual(t.name, 'Ubuntu ISO'); assert.strictEqual(t.eta, 15);
  assert.strictEqual(got.find((x) => x.gid === 'e1').error, 'boom');
  assert.ok(calls[0].params[0].startsWith('token:'));
  assert.strictEqual(a.exe(), null);
  await assert.rejects(() => a.addUrl({ url: 'ftp://x/y' }), /Only http/);
  srv.close(); console.log('aria: all passed');
});
