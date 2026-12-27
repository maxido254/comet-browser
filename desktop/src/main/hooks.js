'use strict';
const fs = require('fs');
const path = require('path');

const HOSTS_URL = 'https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts';

function parseHosts(text) {
  const set = new Set();
  for (const raw of String(text).split('\n')) {
    const line = raw.split('#')[0].trim();
    if (!line) continue;
    const p = line.split(/\s+/);
    if ((p[0] === '0.0.0.0' || p[0] === '127.0.0.1') && p[1] && p[1] !== 'localhost' && p[1] !== '0.0.0.0' && p[1].includes('.')) set.add(p[1].toLowerCase());
  }
  return set;
}
function isBlocked(set, host) {
  let h = String(host || '').toLowerCase();
  while (h.includes('.')) { if (set.has(h)) return true; h = h.slice(h.indexOf('.') + 1); }
  return false;
}
const TRACK_PARAMS = /^(utm_[a-z0-9_]+|fbclid|gclid|gclsrc|dclid|msclkid|yclid|twclid|igshid|mc_eid|mc_cid|_hsenc|_hsmi|mkt_tok|ref_src|spm|vero_id|oly_enc_id|oly_anon_id)$/i;
function cleanUrl(url) {
  try {
    const u = new URL(url); let changed = false;
    for (const k of [...u.searchParams.keys()]) if (TRACK_PARAMS.test(k)) { u.searchParams.delete(k); changed = true; }
    return changed ? u.toString() : null;
  } catch (_) { return null; }
}
const PRIVATE_HOST = /^(localhost|127\.|10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|\[?::1\]?$|.*\.local$|[^.]+$)/i;
function upgradeUrl(url) {
  try { const u = new URL(url); if (u.protocol !== 'http:' || PRIVATE_HOST.test(u.hostname)) return null; u.protocol = 'https:'; if (u.port === '80') u.port = ''; return u.toString(); } catch (_) { return null; }
}
const TWO_LEVEL = new Set(['co.uk', 'org.uk', 'ac.uk', 'gov.uk', 'com.au', 'co.nz', 'co.za', 'co.ke', 'co.in', 'com.br', 'co.jp', 'com.ng', 'com.mx', 'com.tr']);
function siteOf(host) {
  const p = String(host || '').toLowerCase().split('.'); if (p.length <= 2) return p.join('.');
  const last2 = p.slice(-2).join('.'); return TWO_LEVEL.has(last2) ? p.slice(-3).join('.') : last2;
}
function isThirdParty(topUrl, reqUrl) {
  try { return siteOf(new URL(topUrl).hostname) !== siteOf(new URL(reqUrl).hostname); } catch (_) { return false; }
}
const MEDIA_SKIP = /mpegurl|mp2t|dash\+xml/i;

class Hooks {
  constructor({ file, getSettings, onVideo, onBlock, topUrl, onUpgrade, onHls, adblock }) {
    this.adblock = adblock || null;
    this.onHls = onHls || (() => {});
    this.file = file; this.getSettings = getSettings; this.onVideo = onVideo; this.onBlock = onBlock || (() => {}); this.topUrl = topUrl || (() => ''); this.onUpgrade = onUpgrade || (() => {});
    this.set = new Set(); this.blockedCount = 0;
  }
  async load(fetchFn) {
    try { this.set = parseHosts(fs.readFileSync(this.file, 'utf8')); } catch (_) { /* none yet */ }
    let stale = true;
    try { stale = Date.now() - fs.statSync(this.file).mtimeMs > 3 * 864e5; } catch (_) { /* missing */ }
    if (!stale && this.set.size) return;
    try {
      const r = await fetchFn(HOSTS_URL);
      if (!r.ok) return;
      const text = await r.text();
      const parsed = parseHosts(text);
      if (parsed.size > 1000) { this.set = parsed; fs.mkdirSync(path.dirname(this.file), { recursive: true }); fs.writeFileSync(this.file, text); }
    } catch (_) { /* offline: keep what we have */ }
  }
  attach(ses) {
    require('./cookietimes').watch(ses);
    ses.webRequest.onBeforeRequest((d, cb) => {
      try {
        const st = this.getSettings();
        if (d.resourceType === 'mainFrame') {
          if (st.stripTracking) { const c = cleanUrl(d.url); if (c) return cb({ redirectURL: c }); }
          if (st.httpsFirst) { const up = upgradeUrl(d.url); if (up) { this.onUpgrade(d.webContentsId, up, d.url); return cb({ redirectURL: up }); } }
        } else if (st.adblock && !(st.shieldOff || []).includes(((u) => { try { return new URL(u).hostname.replace(/^www\./, ''); } catch (_) { return ''; } })(this.topUrl(d.webContentsId) || d.referrer))) {
          if (this.adblock && this.adblock.ready) {
            if (/^https?:/i.test(d.url)) {
              const r = this.adblock.match(d.url, this.topUrl(d.webContentsId) || d.referrer, d.resourceType);
              if (r) { if (r.redirect) return cb({ redirectURL: r.redirect }); this.onBlock(d.webContentsId); this.blockedCount++; return cb({ cancel: true }); }
            }
          } else if (this.set.size) {
            const u = new URL(d.url);
            if ((u.protocol === 'http:' || u.protocol === 'https:') && isBlocked(this.set, u.hostname)) { this.onBlock(d.webContentsId); this.blockedCount++; return cb({ cancel: true }); }
          }
        }
      } catch (_) { /* ignore bad urls */ }
      cb({});
    });
    ses.webRequest.onBeforeSendHeaders((d, cb) => {
      try {
        const st = this.getSettings(); const h = d.requestHeaders;
        if (st.gpc) { h['Sec-GPC'] = '1'; h.DNT = '1'; }
        if (st.blockThirdPartyCookies && d.resourceType !== 'mainFrame' && h.Cookie && isThirdParty(this.topUrl(d.webContentsId), d.url)) delete h.Cookie;
      } catch (_) { /* never break page loads */ }
      cb({ requestHeaders: d.requestHeaders });
    });
    ses.webRequest.onHeadersReceived((d, cb) => {
      try {
        if (d.webContentsId && (d.statusCode === 200 || d.statusCode === 206)) {
          const h = {}; for (const k of Object.keys(d.responseHeaders || {})) h[k.toLowerCase()] = [].concat(d.responseHeaders[k])[0];
          const type = String(h['content-type'] || '').split(';')[0].trim().toLowerCase();
          if ((/mpegurl/.test(type) || /\.m3u8(\?|#|$)/i.test(d.url)) && /^https?:/i.test(d.url) && d.resourceType !== 'mainFrame') this.onHls(d.webContentsId, d.url);
          if ((type.startsWith('video/') || type.startsWith('audio/')) && !MEDIA_SKIP.test(type) && /^https?:/i.test(d.url) && !/[?&](range|bytestart)=|videoplayback/i.test(d.url)) {
            const cr = /\/(\d+)$/.exec(h['content-range'] || '');
            const size = cr ? Number(cr[1]) : Number(h['content-length'] || 0);
            if (size === 0 || size > 300 * 1024) this.onVideo(d.webContentsId, { url: d.url, mime: type, size });
          }
        }
      } catch (_) { /* never break page loads */ }
      try {
        const st = this.getSettings();
        let rh = null;
        if (st.blockThirdPartyCookies && d.resourceType !== 'mainFrame' && isThirdParty(this.topUrl(d.webContentsId), d.url)) {
          rh = d.responseHeaders || {}; for (const k of Object.keys(rh)) if (k.toLowerCase() === 'set-cookie') delete rh[k];
        }
        if (st.adblock && this.adblock && this.adblock.ready && (d.resourceType === 'mainFrame' || d.resourceType === 'subFrame') && /^https?:/i.test(d.url)) {
          const dirs = this.adblock.csp(d.url, d.resourceType === 'mainFrame' ? undefined : (this.topUrl(d.webContentsId) || d.referrer), d.resourceType);
          if (dirs) {
            rh = rh || d.responseHeaders || {};
            const key = Object.keys(rh).find((k) => k.toLowerCase() === 'content-security-policy') || 'Content-Security-Policy';
            rh[key] = [].concat(rh[key] || []).concat(dirs);
          }
        }
        if (rh) return cb({ responseHeaders: rh });
      } catch (_) { /* ignore */ }
      cb({});
    });
  }
}
module.exports = { siteOf, Hooks, parseHosts, isBlocked, cleanUrl, upgradeUrl, isThirdParty };
