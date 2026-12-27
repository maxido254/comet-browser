'use strict';
const assert = require('assert');
const perms = require('../src/main/perms');
const sg = require('../src/main/suggest');

const now = Date.now();
const hist = [
  { url: 'https://github.com/', title: 'GitHub', t: now },
  { url: 'https://github.com/', title: 'GitHub', t: now - 1000 },
  { url: 'https://example.com/github-tips', title: 'Tips for GitHub', t: now - 5 * 864e5 },
  { url: 'https://news.site/a', title: 'Something else', t: now },
];
const r = sg.local('git', hist, [{ url: 'https://gitlab.com/', title: 'GitLab', t: now - 30 * 864e5 }], 6, now);
assert.strictEqual(r[0].url, 'https://github.com/');
assert.ok(r.some((x) => x.url === 'https://gitlab.com/' && x.type === 'bookmark'));
assert.ok(!r.some((x) => x.url.includes('news.site')));
assert.strictEqual(new Set(r.map((x) => x.url)).size, r.length);
assert.deepStrictEqual(sg.local('', hist, []), []);
assert.deepStrictEqual(sg.local('zzz', hist, []), []);
assert.deepStrictEqual(sg.parseRemote('["q",["one","two",5]]'), ['one', 'two']);
assert.deepStrictEqual(sg.parseRemote('garbage'), []);

assert.deepStrictEqual(perms.namesFor('media', { mediaTypes: ['video', 'audio'] }), ['camera', 'microphone']);
assert.deepStrictEqual(perms.namesFor('media', { mediaType: 'audio' }), ['microphone']);
assert.deepStrictEqual(perms.namesFor('geolocation'), ['geolocation']);
assert.strictEqual(perms.namesFor('usb'), null);
const m = {};
perms.set(m, 'https://a.com', 'camera', 'allow'); perms.set(m, 'https://a.com', 'microphone', 'block');
assert.strictEqual(perms.decide(m, 'https://a.com', ['camera']), 'allow');
assert.strictEqual(perms.decide(m, 'https://a.com', ['camera', 'microphone']), 'block');
assert.strictEqual(perms.decide(m, 'https://b.com', ['camera']), 'ask');
assert.strictEqual(perms.list(m).length, 2);
perms.set(m, 'https://a.com', 'microphone', 'ask'); assert.strictEqual(perms.list(m).length, 1);
perms.reset(m, 'https://a.com'); assert.deepStrictEqual(m, {});
assert.strictEqual(perms.question(['camera', 'microphone']), 'use your camera and microphone');
console.log('suggest+perms: all passed');
