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
const MEDIA_SKIP = /mpegurl|mp2t|dash\+xml/i;

class Hooks {
  constructor({ file, getSettings, onVideo }) {
    this.file = file; this.getSettings = getSettings; this.onVideo = onVideo;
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
    ses.webRequest.onBeforeRequest((d, cb) => {
      try {
        if (this.getSettings().adblock && d.resourceType !== 'mainFrame' && this.set.size) {
          const u = new URL(d.url);
          if ((u.protocol === 'http:' || u.protocol === 'https:') && isBlocked(this.set, u.hostname)) { this.blockedCount++; return cb({ cancel: true }); }
        }
      } catch (_) { /* ignore bad urls */ }
      cb({});
    });
    ses.webRequest.onHeadersReceived((d, cb) => {
      try {
        if (d.webContentsId && (d.statusCode === 200 || d.statusCode === 206)) {
          const h = {}; for (const k of Object.keys(d.responseHeaders || {})) h[k.toLowerCase()] = [].concat(d.responseHeaders[k])[0];
          const type = String(h['content-type'] || '').split(';')[0].trim().toLowerCase();
          if ((type.startsWith('video/') || type.startsWith('audio/')) && !MEDIA_SKIP.test(type) && /^https?:/i.test(d.url) && !/[?&](range|bytestart)=|videoplayback/i.test(d.url)) {
            const cr = /\/(\d+)$/.exec(h['content-range'] || '');
            const size = cr ? Number(cr[1]) : Number(h['content-length'] || 0);
            if (size === 0 || size > 300 * 1024) this.onVideo(d.webContentsId, { url: d.url, mime: type, size });
          }
        }
      } catch (_) { /* never break page loads */ }
      cb({});
    });
  }
}
module.exports = { Hooks, parseHosts, isBlocked };
