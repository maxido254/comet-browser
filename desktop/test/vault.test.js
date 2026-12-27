'use strict';
const assert = require('assert');
const fs = require('fs'); const os = require('os'); const path = require('path');
const { Vault } = require('../src/main/vault');
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'cv-'));
const fake = { isEncryptionAvailable: () => true, encryptString: (s) => Buffer.from('X' + s), decryptString: (b) => b.toString().slice(1) };
const none = { isEncryptionAvailable: () => false };

let v = new Vault(path.join(dir, 'a.json'), fake);
assert.strictEqual(v.status().mode, 'os');
v.save({ origin: 'https://a.com', user: 'bob', pass: 'pw1' });
v.save({ origin: 'https://a.com', user: 'bob', pass: 'pw2' });
assert.strictEqual(v.list().length, 1);
assert.strictEqual(v.reveal(v.list()[0].id), 'pw2');
assert.ok(v.has('https://a.com', 'bob', 'pw2'));
assert.ok(!JSON.stringify(v.store.data).includes('pw2'));
v.store.flush();
// switching to master password re-seals
v.setupMaster('secret1');
assert.strictEqual(v.mode, 'master');
assert.strictEqual(v.reveal(v.list()[0].id), 'pw2');
v.store.flush();
let v2 = new Vault(path.join(dir, 'a.json'), fake);
assert.ok(v2.status().locked);
assert.ok(!v2.unlock('wrong'));
assert.ok(v2.unlock('secret1'));
assert.strictEqual(v2.reveal(v2.list()[0].id), 'pw2');
// no OS store -> must set a master password first
let v3 = new Vault(path.join(dir, 'b.json'), none);
assert.ok(v3.status().needsSetup);
assert.throws(() => v3.save({ origin: 'https://b.com', user: 'u', pass: 'p' }));
v3.setupMaster('abcdef');
v3.save({ origin: 'https://b.com', user: 'u', pass: 'p' });
assert.ok(!JSON.stringify(v3.store.data).includes('"p"'));
v3.remove(v3.list()[0].id);
assert.strictEqual(v3.list().length, 0);
// update vs new, export and import
let v4 = new Vault(path.join(dir, 'c.json'), fake);
assert.strictEqual(v4.save({ origin: 'https://c.com', user: 'amy', pass: 'one' }), 'new');
assert.ok(v4.hasUser('https://c.com', 'amy')); assert.ok(!v4.hasUser('https://c.com', 'zed'));
assert.strictEqual(v4.save({ origin: 'https://c.com', user: 'amy', pass: 'two' }), 'updated');
assert.deepStrictEqual(v4.exportAll(), [{ origin: 'https://c.com', user: 'amy', pass: 'two' }]);
assert.strictEqual(v4.importMany([{ origin: 'https://c.com', user: 'amy', pass: 'two' }, { origin: 'https://d.com', user: '', pass: 'x' }, { origin: '', pass: 'y' }]), 1);
assert.strictEqual(v4.list().length, 2);
v4.neverFor('https://n.com'); assert.deepStrictEqual(v4.neverList(), ['https://n.com']);
v4.removeNever('https://n.com'); assert.ok(!v4.isNever('https://n.com'));
console.log('vault: all passed');
