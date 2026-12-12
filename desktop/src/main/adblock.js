'use strict';
const fs = require('fs');
const path = require('path');

// The full filter engine (EasyList / uBlock-style rules: match by file type, third-party, exceptions,
// redirects, page cleanup and scriptlets). If it cannot load, the caller falls back to the simple domain list.
const TYPE = { mainFrame: 'main_frame', subFrame: 'sub_frame', stylesheet: 'stylesheet', script: 'script', image: 'image', font: 'font',
  object: 'object', xhr: 'xhr', ping: 'ping', cspReport: 'csp_report', media: 'media', webSocket: 'websocket', other: 'other' };

const LISTS = [
  { id: 'easylist', name: 'EasyList (ads)', url: 'https://easylist.to/easylist/easylist.txt' },
  { id: 'easyprivacy', name: 'EasyPrivacy (trackers)', url: 'https://easylist.to/easylist/easyprivacy.txt' },
  { id: 'ublock', name: 'uBlock filters', url: 'https://ublockorigin.github.io/uAssets/filters/filters.txt' },
  { id: 'ublock-privacy', name: 'uBlock privacy', url: 'https://ublockorigin.github.io/uAssets/filters/privacy.txt' },
  { id: 'ublock-badware', name: 'uBlock badware', url: 'https://ublockorigin.github.io/uAssets/filters/badware.txt' },
  { id: 'ublock-quick', name: 'uBlock quick fixes (YouTube and others)', url: 'https://ublockorigin.github.io/uAssets/filters/quick-fixes.txt' },
  { id: 'ublock-unbreak', name: 'uBlock unbreak (stops sites breaking)', url: 'https://ublockorigin.github.io/uAssets/filters/unbreak.txt' },
  { id: 'ublock-annoy', name: 'uBlock annoyances (pop-ups, overlays)', url: 'https://ublockorigin.github.io/uAssets/filters/annoyances-others.txt' },
  { id: 'ublock-cookies', name: 'uBlock cookie notices', url: 'https://ublockorigin.github.io/uAssets/filters/annoyances-cookies.txt' },
  { id: 'ublock-abuse', name: 'uBlock resource abuse', url: 'https://ublockorigin.github.io/uAssets/filters/resource-abuse.txt' },
  { id: 'adguard-tracking', name: 'AdGuard tracking protection', url: 'https://filters.adtidy.org/extension/ublock/filters/3.txt' },
  { id: 'adguard-popups', name: 'AdGuard pop-up blocker', url: 'https://filters.adtidy.org/extension/ublock/filters/19.txt' },
  { id: 'adguard-mobile', name: 'AdGuard mobile ads', url: 'https://filters.adtidy.org/extension/ublock/filters/11.txt' },
  { id: 'adaway', name: 'AdAway hosts', url: 'https://adaway.org/hosts.txt' },
  { id: 'peterlowe', name: 'Peter Lowe ad servers', url: 'https://pgl.yoyo.org/adservers/serverlist.php?hostformat=adblockplus&showintro=1&mimetype=plaintext' },
  { id: 'adguard-base', name: 'AdGuard base', url: 'https://filters.adtidy.org/extension/ublock/filters/2_without_easylist.txt' },
];
const DAY = 864e5;

class Adblock {
  // `lib` is only replaced in tests.
  constructor({ file, dir, lib }) {
    this.file = file; this.dir = dir || path.join(path.dirname(file), 'filters');
    this.engine = null; this.lib = lib || null; this.state = 'loading'; this.error = '';
    this.updated = 0; this.matched = 0; this.updating = false; this.lists = LISTS.map((l) => ({ id: l.id, name: l.name, ok: null, rules: 0, bytes: 0 }));
    this.useWorker = !lib; this.message = ''; this.onChange = () => {};
  }
  get ready() { return this.state === 'ready' && !!this.engine; }
  info() { return { state: this.state, updated: this.updated, updating: this.updating, message: this.message, error: this.error, lists: this.lists, rules: this.lists.reduce((n, l) => n + l.rules, 0) }; }
  changed() { try { this.onChange(this.info()); } catch (_) { /* ignore */ } }
  lib_() { if (!this.lib) this.lib = require('@ghostery/adblocker'); return this.lib; }
  async load(fetchFn) {
    try { this.lib_(); } catch (e) { this.state = 'unavailable'; this.error = e.message; this.changed(); return; }
    this.fetchFn = fetchFn;
    this.readCachedInfo();
    try {
      const st = fs.statSync(this.file);
      this.engine = this.lib.FiltersEngine.deserialize(new Uint8Array(fs.readFileSync(this.file)));
      this.state = 'ready'; this.updated = st.mtimeMs; this.changed();
    } catch (_) { /* no usable cache yet */ }
    if (!this.engine) await this.quickStart();
    if (!this.engine || Date.now() - this.updated > 3 * DAY || !this.lists.some((l) => l.ok)) await this.update();
    setInterval(() => { if (!this.updating && Date.now() - this.updated > 3 * DAY) this.update(); }, 6 * 3600 * 1000).unref();
  }
  readCachedInfo() {
    for (const l of this.lists) {
      try { const f = path.join(this.dir, l.id + '.txt'); const st = fs.statSync(f); l.bytes = st.size; l.ok = true; l.rules = this.countRules(fs.readFileSync(f, 'utf8')); } catch (_) { /* not downloaded */ }
    }
  }
  countRules(text) { let n = 0; for (const line of text.split('\n')) { const c = line.charCodeAt(0); if (line.length > 3 && c !== 33 && c !== 91 && c !== 35) n++; } return n; }
  // Building the engine from all lists takes a while, so it runs on another thread and the browser stays responsive.
  async build(text) {
    const lib = this.lib_();
    if (!this.useWorker) return lib.FiltersEngine.parse(text, { enableCompression: true });
    try {
      const { Worker } = require('worker_threads');
      const bytes = await new Promise((resolve, reject) => {
        const w = new Worker(path.join(__dirname, 'adblock-worker.js'), { workerData: { text } });
        w.once('message', resolve); w.once('error', reject);
        w.once('exit', (c) => { if (c !== 0) reject(new Error('worker exit ' + c)); });
      });
      return lib.FiltersEngine.deserialize(new Uint8Array(bytes));
    } catch (_) { return lib.FiltersEngine.parse(text, { enableCompression: true }); }
  }
  // An engine that cannot stop a plain Google ad script is broken, whatever it claims.
  sane(e) {
    try { return !!e.match(this.lib_().Request.fromRawDetails({ url: 'https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js', sourceUrl: 'https://example.com/', type: 'script' })).match; } catch (_) { return false; }
  }
  // The ready-made engine, so blocking works within seconds even before the lists finish downloading.
  async quickStart() {
    try {
      const e = await this.lib_().FiltersEngine.fromPrebuiltAdsAndTracking(this.fetchFn);
      this.prebuilt = e;
      if (this.sane(e)) { this.engine = e; this.state = 'ready'; if (!this.updated) this.updated = Date.now(); this.changed(); }
    } catch (err) { if (!this.engine) { this.state = 'failed'; this.error = err.message; } }
  }
  async download(l) {
    const ctl = new AbortController(); const t = setTimeout(() => ctl.abort(), 45000);
    try {
      const r = await this.fetchFn(l.url, { signal: ctl.signal });
      if (!r.ok) throw new Error('HTTP ' + r.status);
      const text = await r.text();
      if (text.length < 500) throw new Error('empty');
      fs.mkdirSync(this.dir, { recursive: true }); fs.writeFileSync(path.join(this.dir, l.id + '.txt'), text);
      return true;
    } finally { clearTimeout(t); }
  }
  // Downloads every list, then rebuilds the engine from whatever is on disk.
  async update() {
    if (this.updating) return this.info();
    this.updating = true; this.message = 'Updating…'; this.changed();
    let ok = 0; const failed = [];
    for (const l of LISTS) {
      const row = this.lists.find((x) => x.id === l.id);
      try { await this.download(l); ok++; } catch (e) { failed.push(l.name); if (row) row.ok = false; }
      this.readCachedInfo(); if (row && !failed.includes(l.name)) row.ok = true;
      this.message = 'Updating… ' + (ok + failed.length) + ' of ' + LISTS.length; this.changed();
    }
    try {
      let text = '';
      for (const l of LISTS) { try { text += fs.readFileSync(path.join(this.dir, l.id + '.txt'), 'utf8') + '\n'; } catch (_) { /* skip */ } }
      text += '\n' + this.getCustom() + '\n';
      if (text.length > 1000) {
        const e = await this.build(text);
        try { const src = this.prebuilt || this.engine; if (src && src.resources) e.resources = src.resources; } catch (_) { /* scriptlets optional */ }
        if (!this.sane(e)) throw new Error('the downloaded rules did not load correctly');
        this.engine = e; this.state = 'ready'; this.error = '';
        if (ok > 0) this.updated = Date.now();
        try { fs.mkdirSync(path.dirname(this.file), { recursive: true }); fs.writeFileSync(this.file, Buffer.from(e.serialize())); } catch (_) { /* cache is optional */ }
      } else if (!this.engine) await this.quickStart();
    } catch (err) {
      this.error = err.message;
      if (!this.engine) await this.quickStart();
    }
    this.message = failed.length === 0 ? 'Updated ' + ok + ' lists' : ok === 0 ? 'Could not download the lists. Check your connection.' : 'Updated ' + ok + ' lists. Failed: ' + failed.join(', ');
    this.updating = false; this.changed();
    return this.info();
  }
  // Content-Security-Policy additions from "$csp" filters (they switch off inline ad scripts on a page).
  csp(url, sourceUrl, resourceType) {
    if (!this.ready || typeof this.engine.getCSPDirectives !== 'function') return null;
    try {
      const d = this.engine.getCSPDirectives(this.lib.Request.fromRawDetails({ url, sourceUrl: sourceUrl || undefined, type: TYPE[resourceType] || 'other' }));
      return d && d.length ? d : null;
    } catch (_) { return null; }
  }
  // The person's own filters ("My filters"): one rule per line, applied at once without rebuilding everything.
  customFile() { return path.join(this.dir, 'custom.txt'); }
  getCustom() { try { return fs.readFileSync(this.customFile(), 'utf8'); } catch (_) { return ''; } }
  setCustom(text) {
    const clean = (t) => String(t || '').split(/\r?\n/).map((l) => l.trim()).filter((l) => l && l.length < 500 && !l.startsWith('!'));
    const before = clean(this.getCustom()); const after = clean(text).slice(0, 5000);
    fs.mkdirSync(this.dir, { recursive: true }); fs.writeFileSync(this.customFile(), after.join('\n'));
    if (this.ready && typeof this.engine.updateFromDiff === 'function') {
      try { this.engine.updateFromDiff({ added: after.filter((l) => !before.includes(l)), removed: before.filter((l) => !after.includes(l)) }); } catch (_) { /* applied on next rebuild */ }
    }
    try { fs.writeFileSync(this.file, Buffer.from(this.engine.serialize())); } catch (_) { /* cache optional */ }
    return after.length;
  }
  // Returns null (allow) or { redirect } / {} (block).
  match(url, sourceUrl, resourceType) {
    if (!this.ready) return null;
    try {
      const req = this.lib.Request.fromRawDetails({ url, sourceUrl: sourceUrl || undefined, type: TYPE[resourceType] || 'other' });
      const r = this.engine.match(req);
      if (r && r.redirect) { this.matched++; return { redirect: r.redirect }; }
      if (r && r.match) { this.matched++; return {}; }
    } catch (_) { /* never break page loads */ }
    return null;
  }
  // Page-hiding rules chosen by what the page really contains (class names, ids, links): this is how generic
  // rules such as "##.ad-banner" or "###sponsored" get applied. Returns CSS or ''.
  domCosmetics(url, domainOf, d) {
    if (!this.ready || !d) return '';
    try {
      const u = new URL(url); if (!/^https?:$/.test(u.protocol)) return '';
      const clean = (a) => (Array.isArray(a) ? a.filter((x) => typeof x === 'string' && x.length < 300).slice(0, 4000) : []);
      const r = this.engine.getCosmeticsFilters({
        url, hostname: u.hostname, domain: domainOf(u.hostname),
        classes: clean(d.classes), ids: clean(d.ids), hrefs: clean(d.hrefs),
        getBaseRules: false, getInjectionRules: false, getExtendedRules: false, getRulesFromDOM: true, getRulesFromHostname: false,
      });
      return (r && r.styles) || '';
    } catch (_) { return ''; }
  }
  // { styles, scripts } to put into a page, or null.
  cosmetics(url, domainOf) {
    if (!this.ready) return null;
    try {
      const u = new URL(url); if (!/^https?:$/.test(u.protocol)) return null;
      const r = this.engine.getCosmeticsFilters({
        url, hostname: u.hostname, domain: domainOf(u.hostname),
        classes: [], hrefs: [], ids: [], getBaseRules: true, getInjectionRules: true, getExtendedRules: false, getRulesFromDOM: false, getRulesFromHostname: true,
      });
      return { styles: r.styles || '', scripts: r.scripts || [] };
    } catch (_) { return null; }
  }
}
module.exports = { Adblock, TYPE, LISTS };
