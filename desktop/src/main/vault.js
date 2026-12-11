'use strict';
const crypto = require('crypto');
const { JsonStore } = require('./store');

// Saved passwords. Two ways to protect them:
//  "os"     - Electron safeStorage (Windows DPAPI / macOS Keychain / Linux Secret Service or kwallet)
//  "master" - the user's own master password (scrypt -> AES-256-GCM), used when the OS has no safe store
class Vault {
  constructor(file, safeStorage) {
    this.store = new JsonStore(file, { mode: null, salt: null, check: null, items: [] });
    this.ss = safeStorage;
    this.key = null; // master mode key, only in memory
    if (!this.store.get('mode')) this.store.data.mode = this.osAvailable() ? 'os' : 'master-pending';
    if (this.store.get('mode') === 'master-pending' && this.osAvailable()) this.store.data.mode = 'os';
  }
  osAvailable() {
    try {
      if (!this.ss || !this.ss.isEncryptionAvailable()) return false;
      if (typeof this.ss.getSelectedStorageBackend === 'function') {
        if (this.ss.getSelectedStorageBackend() === 'basic_text') return false;
      }
      return true;
    } catch (_) { return false; }
  }
  get mode() { return this.store.get('mode'); }
  status() {
    const mode = this.mode;
    return { mode, needsSetup: mode === 'master-pending', locked: mode === 'master' && !this.key, count: this.store.get('items').length };
  }
  deriveKey(pw, salt) { return crypto.scryptSync(String(pw), salt, 32, { N: 16384, r: 8, p: 1 }); }
  seal(key, text) {
    const iv = crypto.randomBytes(12);
    const c = crypto.createCipheriv('aes-256-gcm', key, iv);
    const ct = Buffer.concat([c.update(String(text), 'utf8'), c.final()]);
    return Buffer.concat([iv, c.getAuthTag(), ct]).toString('base64');
  }
  open(key, b64) {
    const b = Buffer.from(b64, 'base64');
    const d = crypto.createDecipheriv('aes-256-gcm', key, b.subarray(0, 12));
    d.setAuthTag(b.subarray(12, 28));
    return Buffer.concat([d.update(b.subarray(28)), d.final()]).toString('utf8');
  }
  setupMaster(pw) {
    if (String(pw).length < 6) throw new Error('Use at least 6 characters.');
    if (this.mode === 'master') throw new Error('A master password is already set.');
    const items = this.store.get('items');
    if (items.length && this.mode === 'os') {
      // switching from OS protection: re-seal everything under the new key
      const salt = crypto.randomBytes(16);
      const key = this.deriveKey(pw, salt);
      const plain = items.map((i) => ({ ...i, pass: this.ss.decryptString(Buffer.from(i.pass, 'base64')) }));
      this.store.data.items = plain.map((i) => ({ ...i, pass: this.seal(key, i.pass) }));
      this.store.data.salt = salt.toString('base64');
      this.store.data.check = this.seal(key, 'comet');
      this.store.data.mode = 'master';
      this.key = key; this.store.flush(); return;
    }
    const salt = crypto.randomBytes(16);
    this.key = this.deriveKey(pw, salt);
    this.store.data.salt = salt.toString('base64');
    this.store.data.check = this.seal(this.key, 'comet');
    this.store.data.mode = 'master';
    this.store.flush();
  }
  unlock(pw) {
    if (this.mode !== 'master') return true;
    const key = this.deriveKey(pw, Buffer.from(this.store.get('salt'), 'base64'));
    try { if (this.open(key, this.store.get('check')) !== 'comet') return false; } catch (_) { return false; }
    this.key = key; return true;
  }
  lock() { this.key = null; }
  ready() { const s = this.status(); return !s.needsSetup && !s.locked; }
  encrypt(text) {
    if (this.mode === 'os') return this.ss.encryptString(String(text)).toString('base64');
    return this.seal(this.key, text);
  }
  decrypt(b64) {
    if (this.mode === 'os') return this.ss.decryptString(Buffer.from(b64, 'base64'));
    return this.open(this.key, b64);
  }
  list() {
    return this.store.get('items').map((i) => ({ id: i.id, origin: i.origin, user: i.user, created: i.created }));
  }
  forOrigin(origin) { return this.list().filter((i) => i.origin === origin); }
  save({ origin, user, pass }) {
    if (!this.ready()) throw new Error('Vault is locked.');
    if (!origin || !pass) throw new Error('Nothing to save.');
    const items = this.store.get('items');
    const found = items.find((i) => i.origin === origin && i.user === user);
    if (found) { found.pass = this.encrypt(pass); found.updated = Date.now(); }
    else items.push({ id: crypto.randomUUID(), origin, user: user || '', pass: this.encrypt(pass), created: Date.now() });
    this.store.save();
  }
  reveal(id) {
    if (!this.ready()) throw new Error('Vault is locked.');
    const it = this.store.get('items').find((i) => i.id === id);
    return it ? this.decrypt(it.pass) : null;
  }
  has(origin, user, pass) {
    if (!this.ready()) return false;
    const it = this.store.get('items').find((i) => i.origin === origin && i.user === user);
    if (!it) return false;
    try { return this.decrypt(it.pass) === pass; } catch (_) { return false; }
  }
  remove(id) { this.store.data.items = this.store.get('items').filter((i) => i.id !== id); this.store.save(); }
  neverFor(origin) { const n = this.store.get('never', []); if (!n.includes(origin)) { n.push(origin); this.store.set('never', n); } }
  isNever(origin) { return this.store.get('never', []).includes(origin); }
}
module.exports = { Vault };
