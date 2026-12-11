'use strict';
const assert = require('assert'); const fs = require('fs'); const os = require('os'); const path = require('path');
const { Adblock, LISTS } = require('../src/main/adblock');
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'ab-'));
const lib = { FiltersEngine: {
  parse: (t) => ({ serialize: () => new Uint8Array([1, 2, 3]), n: t.split('\n').length, match: () => ({ match: true }) }),
  deserialize: () => ({ serialize: () => new Uint8Array([1]), match: () => ({ match: false }) }),
}, Request: { fromRawDetails: (d) => d } };
(async () => {
  const body = '! Title\n' + 'a'.repeat(600) + '\n||ads.example.com^\n##.banner\n';
  const a = new Adblock({ file: path.join(dir, 'e.bin'), lib });
  let events = 0; a.onChange = () => { events++; };
  a.fetchFn = async (url) => (url.includes('easyprivacy') ? { ok: false, status: 500 } : { ok: true, text: async () => body });
  const info = await a.update();
  assert.strictEqual(a.ready, true);
  assert.ok(info.message.includes('Failed: EasyPrivacy'), info.message);
  assert.strictEqual(info.lists.find((l) => l.id === 'easyprivacy').ok, false);
  assert.strictEqual(info.lists.find((l) => l.id === 'easylist').ok, true);
  assert.ok(info.rules >= (LISTS.length - 1) * 2, 'rule counts');
  assert.ok(events > LISTS.length);
  assert.ok(fs.existsSync(path.join(dir, 'e.bin')) && fs.existsSync(path.join(dir, 'filters', 'easylist.txt')));
  assert.ok(a.match('https://ads.example.com/x.js', 'https://site.com/', 'script'));
  // a second object starts from the cache
  const b = new Adblock({ file: path.join(dir, 'e.bin'), lib });
  b.readCachedInfo(); assert.ok(b.info().rules > 0);
  console.log('adblock: all passed'); process.exit(0);
})();
