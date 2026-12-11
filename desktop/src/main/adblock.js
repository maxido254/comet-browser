'use strict';
const fs = require('fs');
const path = require('path');

// The full filter engine (EasyList / uBlock-style rules: match by file type, third-party, exceptions,
// redirects, page cleanup and scriptlets). If it cannot load, the caller falls back to the simple domain list.
const TYPE = { mainFrame: 'main_frame', subFrame: 'sub_frame', stylesheet: 'stylesheet', script: 'script', image: 'image', font: 'font',
  object: 'object', xhr: 'xhr', ping: 'ping', cspReport: 'csp_report', media: 'media', webSocket: 'websocket', other: 'other' };

class Adblock {
  constructor({ file }) { this.file = file; this.engine = null; this.lib = null; this.state = 'loading'; this.error = ''; this.updated = 0; this.matched = 0; }
  get ready() { return this.state === 'ready' && !!this.engine; }
  async load(fetchFn) {
    try { this.lib = require('@ghostery/adblocker'); } catch (e) { this.state = 'unavailable'; this.error = e.message; return; }
    let fresh = false;
    try {
      const st = fs.statSync(this.file);
      this.engine = this.lib.FiltersEngine.deserialize(new Uint8Array(fs.readFileSync(this.file)));
      this.state = 'ready'; this.updated = st.mtimeMs; fresh = Date.now() - st.mtimeMs < 3 * 864e5;
    } catch (_) { /* no usable cache yet */ }
    if (fresh) return;
    try {
      const e = await this.lib.FiltersEngine.fromPrebuiltAdsAndTracking(fetchFn);
      this.engine = e; this.state = 'ready'; this.updated = Date.now();
      fs.mkdirSync(path.dirname(this.file), { recursive: true });
      fs.writeFileSync(this.file, Buffer.from(e.serialize()));
    } catch (err) { this.error = err.message; if (!this.engine) this.state = 'failed'; }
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
module.exports = { Adblock, TYPE };
