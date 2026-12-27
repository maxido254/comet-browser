'use strict';
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const EventEmitter = require('events');
const { spawn } = require('child_process');
const ft = require('./filetypes');

// Saves streamed videos (HLS ".m3u8"). Pieces are fetched in order, decrypted when the stream uses plain AES-128,
// joined, and (when ffmpeg is bundled) repacked into an MP4. Live and copy-protected (DRM) streams are refused.

const resolve = (base, ref) => { try { return new URL(ref.trim(), base).toString(); } catch (_) { return ref.trim(); } };
function attrs(line) {
  const out = {}; const re = /([A-Z0-9-]+)=("[^"]*"|[^,]*)/g; let m;
  const s = line.slice(line.indexOf(':') + 1);
  while ((m = re.exec(s))) out[m[1]] = m[2].replace(/^"|"$/g, '');
  return out;
}
function parseMaster(text, base) {
  const lines = text.split(/\r?\n/).map((l) => l.trim()); const out = [];
  lines.forEach((l, i) => {
    if (!l.startsWith('#EXT-X-STREAM-INF')) return;
    const a = attrs(l); const uri = lines.slice(i + 1).find((x) => x && !x.startsWith('#')); if (!uri) return;
    out.push({ url: resolve(base, uri), bandwidth: Number(a.BANDWIDTH) || 0, height: Number((a.RESOLUTION || '').split('x')[1]) || 0 });
  });
  return out.sort((x, y) => y.height - x.height || y.bandwidth - x.bandwidth);
}
function parseMedia(text, base) {
  const segs = []; let seq = 0; let key = null; let iv = null; let init = null;
  for (const raw of text.split(/\r?\n/)) {
    const line = raw.trim();
    if (line.startsWith('#EXT-X-MEDIA-SEQUENCE:')) seq = Number(line.split(':')[1]) || 0;
    else if (line.startsWith('#EXT-X-KEY:')) {
      const a = attrs(line);
      if (a.METHOD === 'NONE') { key = null; iv = null; }
      else if (a.METHOD === 'AES-128' && a.URI) { key = resolve(base, a.URI); iv = a.IV ? Buffer.from(a.IV.replace(/^0x/i, '').padStart(32, '0'), 'hex') : null; }
      else throw new Error('This video is copy-protected and can’t be saved.');
    } else if (line.startsWith('#EXT-X-MAP:')) { const a = attrs(line); if (a.URI) init = resolve(base, a.URI); }
    else if (line && !line.startsWith('#')) { segs.push({ url: resolve(base, line), seq, key, iv }); seq++; }
  }
  return { segs, init, live: !text.includes('#EXT-X-ENDLIST') };
}

function ffmpegPath() {
  try {
    const p = require('ffmpeg-static');
    if (!p) return null;
    const q = String(p).replace('app.asar' + path.sep, 'app.asar.unpacked' + path.sep);
    return fs.existsSync(q) ? q : null;
  } catch (_) { return null; }
}

class Hls extends EventEmitter {
  constructor({ getFolder, headersFor, ffmpeg }) {
    super();
    this.getFolder = getFolder; this.headersFor = headersFor || (() => ({}));
    this.ffmpeg = ffmpeg === undefined ? ffmpegPath() : ffmpeg;
    this.items = new Map(); this.seq = 0; this.timer = null;
  }
  async get(url, headers, signal) {
    const res = await fetch(url, { headers: this.hdr(url, headers), signal, redirect: 'follow' });
    if (!res.ok) throw new Error('HTTP ' + res.status);
    return Buffer.from(await res.arrayBuffer());
  }
  // Cookies go only to the host the person was on; Referer and User-Agent go everywhere.
  hdr(url, h) {
    const o = { ...h }; if (o.Cookie && o['X-Cookie-Host']) { try { if (new URL(url).hostname !== o['X-Cookie-Host']) delete o.Cookie; } catch (_) { delete o.Cookie; } }
    delete o['X-Cookie-Host']; return o;
  }
  // [{label,url}] for what can be saved from a playlist link (empty if nothing can).
  async probe(url, headers) {
    try {
      const text = (await this.get(url, headers)).toString('utf8');
      if (!text.startsWith('#EXTM3U')) return [];
      if (text.includes('#EXT-X-STREAM-INF')) {
        const seen = new Set();
        return parseMaster(text, url).filter((v) => !seen.has(v.url) && seen.add(v.url)).map((v) => ({ url: v.url, label: v.height ? v.height + 'p' : v.bandwidth ? Math.round(v.bandwidth / 1000) + ' kbps' : '' }));
      }
      const m = parseMedia(text, url);
      return m.live || !m.segs.length ? [] : [{ url, label: '' }];
    } catch (_) { return []; }
  }
  list() { return [...this.items.values()].map((i) => i.pub); }
  add({ url, name, headers }) {
    const id = 'hls-' + (++this.seq);
    const base = ft.sanitize(String(name || 'video').replace(/\.(mp4|ts|m3u8)$/i, '')) || 'video';
    const it = { id, url, headers: headers || {}, base, ctl: null, pub: { gid: id, kind: 'http', name: base + '.mp4', status: 'active', total: 0, done: 0, speed: 0, up: 0, eta: 0, peers: 0, error: '', path: '', stream: true } };
    this.items.set(id, it); this.run(it); this.tick();
    return id;
  }
  tick() { if (!this.timer) this.timer = setInterval(() => { this.emit('update'); if (![...this.items.values()].some((i) => i.pub.status === 'active')) { clearInterval(this.timer); this.timer = null; } }, 1000); }
  push() { for (const it of this.items.values()) if ((it.pub.status === 'complete' || it.pub.status === 'error') && !it.pub.finished) it.pub.finished = Date.now(); this.emit('update'); }
  async run(it) {
    const p = it.pub; const ctl = new AbortController(); it.ctl = ctl;
    p.status = 'active'; p.error = '';
    try {
      let base = it.url; let text = (await this.get(base, it.headers, ctl.signal)).toString('utf8');
      if (!text.startsWith('#EXTM3U')) throw new Error('This is not a video playlist.');
      if (text.includes('#EXT-X-STREAM-INF')) { const v = parseMaster(text, base)[0]; if (!v) throw new Error('No video found in the playlist.'); base = v.url; text = (await this.get(base, it.headers, ctl.signal)).toString('utf8'); }
      const media = parseMedia(text, base);
      if (media.live) throw new Error('Live streams can’t be saved.');
      if (!media.segs.length) throw new Error('The playlist is empty.');
      const dir = this.getFolder(); fs.mkdirSync(dir, { recursive: true });
      const ext = media.init ? 'mp4' : 'ts';
      const part = path.join(dir, `.${it.base}.${it.id}.part`);
      const out = fs.createWriteStream(part);
      const keys = new Map(); let bytes = 0; const t0 = Date.now(); p.name = it.base + '.' + ext;
      const write = (buf) => new Promise((res, rej) => out.write(buf, (e) => (e ? rej(e) : res())));
      try {
        if (media.init) await write(await this.get(media.init, it.headers, ctl.signal));
        for (let i = 0; i < media.segs.length; i += 6) {
          const chunk = media.segs.slice(i, i + 6);
          const parts = await Promise.all(chunk.map((s) => this.seg(s, it.headers, keys, ctl.signal)));
          for (const b of parts) { await write(b); bytes += b.length; }
          const n = i + chunk.length;
          p.done = bytes; p.total = Math.round(bytes * media.segs.length / n); p.speed = Math.round(bytes * 1000 / Math.max(1, Date.now() - t0));
          p.eta = p.speed ? Math.round((p.total - p.done) / p.speed) : 0;
        }
      } finally { await new Promise((r) => out.end(r)); }
      let final = this.unique(dir, it.base, ext);
      if (ext === 'ts' && this.ffmpeg) {
        const mp4 = this.unique(dir, it.base, 'mp4'); p.name = path.basename(mp4); p.eta = 0;
        if (await this.remux(part, mp4)) { fs.rmSync(part, { force: true }); final = mp4; }
        else { fs.rmSync(mp4, { force: true }); final = this.unique(dir, it.base, 'ts'); fs.renameSync(part, final); }
      } else fs.renameSync(part, final);
      p.name = path.basename(final); p.path = final; p.status = 'complete'; p.speed = 0; p.eta = 0; p.done = p.total = fs.statSync(final).size;
    } catch (e) {
      if (ctl.signal.aborted) { if (p.status === 'active') p.status = 'paused'; } else { p.status = 'error'; p.error = e.message || 'Failed'; }
      p.speed = 0; p.eta = 0;
      try { for (const f of fs.readdirSync(this.getFolder())) if (f.startsWith('.' + it.base + '.' + it.id)) fs.rmSync(path.join(this.getFolder(), f), { force: true }); } catch (_) { /* ignore */ }
    }
    this.push();
  }
  async seg(s, headers, keys, signal) {
    let data = await this.get(s.url, headers, signal);
    if (!s.key) return data;
    if (!keys.has(s.key)) keys.set(s.key, await this.get(s.key, headers, signal));
    const key = keys.get(s.key); if (key.length !== 16) throw new Error('Unsupported key');
    let iv = s.iv; if (!iv) { iv = Buffer.alloc(16); iv.writeBigUInt64BE(BigInt(s.seq), 8); }
    const d = crypto.createDecipheriv('aes-128-cbc', key, iv);
    return Buffer.concat([d.update(data), d.final()]);
  }
  unique(dir, base, ext) {
    let p = path.join(dir, base + '.' + ext); let i = 1;
    while (fs.existsSync(p)) p = path.join(dir, `${base} (${i++}).${ext}`);
    return p;
  }
  remux(src, dst) {
    return new Promise((res) => {
      const pr = spawn(this.ffmpeg, ['-y', '-loglevel', 'error', '-i', src, '-c', 'copy', '-bsf:a', 'aac_adtstoasc', '-f', 'mp4', dst], { windowsHide: true });
      pr.once('error', () => res(false)); pr.once('exit', (c) => res(c === 0 && fs.existsSync(dst) && fs.statSync(dst).size > 0));
    });
  }
  pause(id) { const it = this.items.get(id); if (it && it.pub.status === 'active') { it.pub.status = 'paused'; it.ctl.abort(); } }
  resume(id) { const it = this.items.get(id); if (it && (it.pub.status === 'paused' || it.pub.status === 'error')) { it.pub.done = 0; this.run(it); this.tick(); } }
  remove(id) { const it = this.items.get(id); if (!it) return; if (it.pub.status === 'active') { it.pub.status = 'removed'; it.ctl.abort(); } this.items.delete(id); this.push(); }
  clearFinished(since = 0) { for (const [id, it] of this.items) if ((it.pub.status === 'complete' || it.pub.status === 'error') && (!since || it.pub.finished >= since)) this.items.delete(id); this.push(); }
}
module.exports = { Hls, parseMaster, parseMedia, ffmpegPath };
