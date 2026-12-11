'use strict';
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { JsonStore } = require('./store');
const { Vault } = require('./vault');

const COLORS = ['#8FD6FF', '#FFC98A', '#B79CFF', '#7EE0B0', '#FF9AA8', '#F2E394'];
const DEFAULT_SHORTCUTS = [
  { title: 'YouTube', url: 'https://www.youtube.com/' },
  { title: 'Reddit', url: 'https://www.reddit.com/' },
  { title: 'X', url: 'https://x.com/' },
  { title: 'Internet Archive', url: 'https://archive.org/' },
  { title: 'MP4Moviez', url: 'https://mp4moviez.in/' },
  { title: 'Wikipedia', url: 'https://www.wikipedia.org/' },
  { title: 'GitHub', url: 'https://github.com/' },
  { title: 'Google', url: 'https://www.google.com/' },
];

class Profiles {
  constructor(root, safeStorage) {
    this.root = root;
    this.safeStorage = safeStorage;
    this.index = new JsonStore(path.join(root, 'profiles.json'), { profiles: [], last: null });
    this.open = new Map();
    if (!this.index.get('profiles').length) this.create('Me');
  }
  list() { return this.index.get('profiles'); }
  get(id) { return this.list().find((p) => p.id === id); }
  last() { return this.get(this.index.get('last')) || this.list()[0]; }
  setLast(id) { this.index.set('last', id); }
  dir(id) { return path.join(this.root, 'profiles', id); }
  create(name) {
    const clean = String(name || '').trim().slice(0, 30) || 'Profile';
    const list = this.list();
    const p = { id: crypto.randomBytes(5).toString('hex'), name: clean, color: COLORS[list.length % COLORS.length] };
    list.push(p);
    this.index.set('profiles', list);
    if (!this.index.get('last')) this.index.set('last', p.id);
    return p;
  }
  rename(id, name) {
    const p = this.get(id); if (!p) return;
    p.name = String(name || '').trim().slice(0, 30) || p.name;
    this.index.set('profiles', this.list());
  }
  remove(id) {
    const list = this.list();
    if (list.length < 2) throw new Error('You need at least one profile.');
    this.index.set('profiles', list.filter((p) => p.id !== id));
    if (this.index.get('last') === id) this.index.set('last', this.list()[0].id);
    this.open.delete(id);
    try { fs.rmSync(this.dir(id), { recursive: true, force: true }); } catch (_) { /* ignore */ }
  }
  // Per-profile data (opened lazily, kept for the session).
  data(id) {
    if (this.open.has(id)) return this.open.get(id);
    const d = this.dir(id);
    const data = {
      vault: new Vault(path.join(d, 'vault.json'), this.safeStorage),
      lib: new JsonStore(path.join(d, 'library.json'), { bookmarks: [], history: [], shortcuts: DEFAULT_SHORTCUTS }),
    };
    this.open.set(id, data);
    return data;
  }
  partition(id) { return 'persist:p-' + id; }
  flushAll() { for (const d of this.open.values()) { d.vault.store.flush(); d.lib.flush(); } this.index.flush(); }
}
module.exports = { Profiles, DEFAULT_SHORTCUTS };
