'use strict';
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { spawn } = require('child_process');
const EventEmitter = require('events');
const { freePort } = require('./tor');
const ft = require('./filetypes');

// Download + torrent engine: a bundled aria2c process driven over local JSON-RPC.
class Aria extends EventEmitter {
  constructor({ binDir, dataDir, trackersFile, getSettings }) {
    super();
    this.binDir = binDir; this.dataDir = dataDir; this.trackersFile = trackersFile; this.getSettings = getSettings;
    this.proc = null; this.port = 0; this.secret = crypto.randomBytes(16).toString('hex');
    this.items = new Map(); this.meta = new Map(); this.poller = null; this.reqId = 0;
  }
  exe() {
    const n = process.platform === 'win32' ? 'aria2c.exe' : 'aria2c';
    const p = path.join(this.binDir, n);
    return fs.existsSync(p) ? p : null;
  }
  available() { return !!this.exe(); }
  trackers() {
    try { return fs.readFileSync(this.trackersFile, 'utf8').split(/\s+/).filter((t) => /^(udp|http|https|ws):\/\//.test(t)).slice(0, 80).join(','); } catch (_) { return ''; }
  }
  async start() {
    if (this.proc) return;
    const exe = this.exe();
    if (!exe) throw new Error('Download engine missing');
    fs.mkdirSync(this.dataDir, { recursive: true });
    const session = path.join(this.dataDir, 'aria2.session');
    if (!fs.existsSync(session)) fs.writeFileSync(session, '');
    this.port = await freePort();
    const s = this.getSettings();
    const args = [
      '--enable-rpc', `--rpc-listen-port=${this.port}`, `--rpc-secret=${this.secret}`, '--rpc-listen-all=false', '--rpc-allow-origin-all=false',
      '--check-certificate=true', '--continue=true', '--auto-file-renaming=true', '--allow-overwrite=false',
      `--max-connection-per-server=${s.connections}`, `--split=${s.connections}`, '--min-split-size=1M',
      `--max-concurrent-downloads=${s.simultaneous}`, '--file-allocation=none', '--disk-cache=64M',
      '--enable-dht=true', '--enable-dht6=true', '--bt-enable-lpd=true', '--enable-peer-exchange=true',
      '--bt-max-peers=80', '--bt-min-crypto-level=arc4', '--bt-request-peer-speed-limit=10M',
      '--seed-ratio=1.0', '--bt-save-metadata=true', '--bt-detach-seed-only=true',
      '--follow-torrent=true', '--max-overall-upload-limit=' + (s.uploadLimit || '0'),
      `--dht-file-path=${path.join(this.dataDir, 'dht.dat')}`, `--dht-file-path6=${path.join(this.dataDir, 'dht6.dat')}`,
      `--save-session=${session}`, `--input-file=${session}`, '--save-session-interval=20',
      '--console-log-level=warn', '--summary-interval=0', '--enable-color=false', '--user-agent=Comet/1.0',
    ];
    const tr = this.trackers();
    if (tr) args.push('--bt-tracker=' + tr);
    this.proc = spawn(exe, args, { windowsHide: true, stdio: ['ignore', 'ignore', 'pipe'] });
    this.proc.stderr.on('data', (d) => { this.lastErr = d.toString().slice(-300); });
    this.proc.once('exit', () => {
      this.proc = null; clearInterval(this.poller); this.poller = null;
      // If the engine dies on its own, start it again (a few times) so downloads do not silently stop.
      if (!this.stopping && (this.restarts = (this.restarts || 0) + 1) <= 5) setTimeout(() => this.start().catch(() => {}), 1500);
    });
    // wait until RPC answers
    for (let i = 0; i < 50; i++) {
      try { await this.rpc('aria2.getVersion'); break; } catch (_) { await new Promise((r) => setTimeout(r, 120)); }
      if (!this.proc) throw new Error('Download engine stopped: ' + (this.lastErr || ''));
    }
    this.poller = setInterval(() => { if (this.polling) return; this.polling = true; this.poll().catch(() => {}).finally(() => { this.polling = false; }); }, 1000); // never overlap polls
  }
  async rpc(method, params = []) {
    const res = await fetch(`http://127.0.0.1:${this.port}/jsonrpc`, {
      method: 'POST', headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ jsonrpc: '2.0', id: String(++this.reqId), method, params: ['token:' + this.secret, ...params] }),
      signal: AbortSignal.timeout(10000),
    });
    const j = await res.json();
    if (j.error) throw new Error(j.error.message);
    return j.result;
  }
  applySettings() {
    if (!this.proc) return;
    const s = this.getSettings();
    this.rpc('aria2.changeGlobalOption', [{
      'max-concurrent-downloads': String(s.simultaneous), 'max-overall-upload-limit': String(s.uploadLimit || '0'),
    }]).catch(() => {});
  }
  dir() { return this.getSettings().folder; }

  // Look at the first bytes of the link so the saved file gets its real extension.
  // Redirects are followed by hand so cookies only go to the original site and https never drops to http.
  async probe(url, headers, cookie) {
    const out = { mime: '', disposition: '', head: null, size: 0 };
    const origin = new URL(url);
    let cur = url;
    try {
      for (let hop = 0; hop < 6; hop++) {
        const u = new URL(cur);
        if (origin.protocol === 'https:' && u.protocol !== 'https:') throw new Error('Refused: the link tried to move this download from https to plain http.');
        const h = { ...headers, Range: 'bytes=0-1023' };
        if (cookie && u.hostname === origin.hostname) h.Cookie = cookie;
        const ctl = new AbortController();
        const t = setTimeout(() => ctl.abort(), 8000);
        const res = await fetch(cur, { headers: h, signal: ctl.signal, redirect: 'manual' });
        if (res.status >= 300 && res.status < 400 && res.headers.get('location')) {
          cur = new URL(res.headers.get('location'), cur).toString(); clearTimeout(t); continue;
        }
        out.mime = res.headers.get('content-type') || '';
        out.disposition = res.headers.get('content-disposition') || '';
        const cr = /\/(\d+)$/.exec(res.headers.get('content-range') || '');
        out.size = cr ? Number(cr[1]) : Number(res.headers.get('content-length') || 0);
        out.finalUrl = cur;
        const reader = res.body.getReader();
        const chunks = []; let n = 0;
        while (n < 1024) { const { value, done } = await reader.read(); if (done) break; chunks.push(Buffer.from(value)); n += value.length; }
        try { await reader.cancel(); } catch (_) { /* done */ }
        clearTimeout(t);
        out.head = Buffer.concat(chunks).subarray(0, 1024);
        break;
      }
    } catch (e) { if (/Refused/.test(e.message)) throw e; }
    return out;
  }
  // cookies: [{name,value,domain,path,secure,expirationDate}] already limited to this link by the browser's cookie jar.
  async addUrl({ url, referer, cookies, userAgent, suggested, mime, disposition, ask }) {
    await this.start();
    if (!/^https?:\/\//i.test(url)) throw new Error('Only http and https links can be downloaded.');
    const headers = {};
    if (referer) headers.Referer = referer;
    if (userAgent) headers['User-Agent'] = userAgent;
    const cookieHeader = (cookies || []).map((c) => c.name + '=' + c.value).join('; ');
    const info = await this.probe(url, headers, cookieHeader);
    const name = ft.resolveName({ suggested, url, mime: info.mime || mime, disposition: info.disposition || disposition, head: info.head });
    let out = name;
    const dir = this.dir();
    const sameUrl = [...this.items.values()].some((it) => (this.meta.get(it.gid) || {}).url === url && it.status !== 'error' && it.status !== 'removed');
    const exists = fs.existsSync(path.join(dir, name)) || [...this.items.values()].some((it) => it.name === name && it.status !== 'error');
    if (sameUrl || exists) {
      const choice = ask ? await ask({ name, sameUrl, path: path.join(dir, name) }) : 'again';
      if (choice === 'cancel') return null;
      if (choice === 'open') return 'dup:' + path.join(dir, name);
      const ext = path.extname(name); const base = name.slice(0, name.length - ext.length); let i = 1;
      const taken = (n) => fs.existsSync(path.join(dir, n)) || [...this.items.values()].some((it) => it.name === n);
      while (taken(`${base} (${i})${ext}`)) i++;
      out = `${base} (${i})${ext}`;
    }
    const opts = { dir, out };
    if (referer) opts.referer = referer;
    if (userAgent) opts['user-agent'] = userAgent;
    let cfile = null;
    if (cookies && cookies.length) {
      // Netscape cookie file: aria2 only sends each cookie to the host it belongs to, even after a redirect.
      const dir = path.join(this.dataDir, 'cookies'); fs.mkdirSync(dir, { recursive: true });
      cfile = path.join(dir, crypto.randomBytes(6).toString('hex') + '.txt');
      const far = Math.floor(Date.now() / 1000) + 86400;
      const lines = cookies.map((c) => [c.domain || new URL(url).hostname, String(c.domain || '').startsWith('.') ? 'TRUE' : 'FALSE', c.path || '/', c.secure ? 'TRUE' : 'FALSE', Math.floor(c.expirationDate || far), c.name, c.value].join('\t'));
      fs.writeFileSync(cfile, '# Netscape HTTP Cookie File\n' + lines.join('\n') + '\n', { mode: 0o600 });
      opts['load-cookies'] = cfile;
    }
    const gid = await this.rpc('aria2.addUri', [[url], opts]);
    this.meta.set(gid, { name: out, kind: 'http', cookieFile: cfile, url });
    return gid;
  }
  async addMagnet(uri) {
    await this.start();
    if (!/^magnet:\?/i.test(uri)) throw new Error('That is not a magnet link.');
    const gid = await this.rpc('aria2.addUri', [[uri], { dir: this.dir() }]);
    this.meta.set(gid, { kind: 'torrent' });
    return gid;
  }
  async addTorrentFile(buf) {
    await this.start();
    const gid = await this.rpc('aria2.addTorrent', [Buffer.from(buf).toString('base64'), [], { dir: this.dir() }]);
    this.meta.set(gid, { kind: 'torrent' });
    return gid;
  }
  map(t) {
    const bt = t.bittorrent;
    const total = Number(t.totalLength), done = Number(t.completedLength), speed = Number(t.downloadSpeed);
    let name = bt && bt.info && bt.info.name;
    if (!name && t.files && t.files[0]) {
      const p = t.files[0].path || ''; name = p ? path.basename(bt ? path.dirname(p) === '.' ? p : p.split(/[\\/]/).slice(-2)[0] : p) : '';
      if (!name && t.files[0].uris && t.files[0].uris[0]) name = decodeURIComponent(path.basename(t.files[0].uris[0].uri.split('?')[0])) || 'download';
    }
    let state = t.status;
    if (bt && t.status === 'active' && String(t.seeder) === 'true') state = 'seeding';
    return {
      gid: t.gid, kind: bt ? 'torrent' : 'http', name: name || (bt ? 'Getting torrent info…' : 'download'),
      status: state, total, done, speed, up: Number(t.uploadSpeed || 0), uploaded: Number(t.uploadLength || 0),
      eta: speed > 0 && total > done ? Math.round((total - done) / speed) : 0,
      peers: Number(t.connections || 0), seeders: Number(t.numSeeders || 0),
      error: t.status === 'error' ? (t.errorMessage || 'Failed') : '',
      path: t.files && t.files[0] ? t.files[0].path : '', dir: t.dir,
    };
  }
  async poll() {
    if (!this.proc) return;
    const keys = ['gid', 'status', 'totalLength', 'completedLength', 'downloadSpeed', 'uploadSpeed', 'uploadLength', 'connections', 'numSeeders', 'seeder', 'files', 'bittorrent', 'errorMessage', 'dir', 'followedBy', 'following'];
    const [a, w, s] = await Promise.all([
      this.rpc('aria2.tellActive', [keys]), this.rpc('aria2.tellWaiting', [0, 100, keys]), this.rpc('aria2.tellStopped', [0, 100, keys]),
    ]);
    const list = [];
    for (const t of [...a, ...w, ...s]) {
      // A magnet link first downloads a small "[METADATA]" task; the real torrent follows it. Show only the real one.
      if (t.followedBy && t.followedBy.length) continue;
      const m = this.map(t);
      if (this.meta.get(t.gid) && this.meta.get(t.gid).name && m.kind === 'http') m.name = this.meta.get(t.gid).name;
      list.push(m);
    }
    this.items = new Map(list.map((x) => [x.gid, x]));
    for (const x of list) if ((x.status === 'complete' || x.status === 'error') && !(this.doneAt || (this.doneAt = new Map())).has(x.gid)) this.doneAt.set(x.gid, Date.now());
    for (const x of list) { const m = this.meta.get(x.gid); if (m && m.cookieFile && (x.status === 'complete' || x.status === 'error')) { try { fs.rmSync(m.cookieFile, { force: true }); } catch (_) { /* ignore */ } m.cookieFile = null; } }
    this.emit('update', list);
  }
  list() { return [...this.items.values()]; }
  async pause(gid) { await this.rpc('aria2.forcePause', [gid]); }
  async resume(gid) { await this.rpc('aria2.unpause', [gid]); }
  async pauseAll() { await this.rpc('aria2.forcePauseAll'); }
  async resumeAll() { await this.rpc('aria2.unpauseAll'); }
  async remove(gid, deleteFiles) {
    const it = this.items.get(gid);
    try { await this.rpc('aria2.forceRemove', [gid]); } catch (_) { /* already stopped */ }
    try { await this.rpc('aria2.removeDownloadResult', [gid]); } catch (_) { /* none */ }
    if (deleteFiles && it && it.path) { try { fs.rmSync(it.path, { force: true }); fs.rmSync(it.path + '.aria2', { force: true }); } catch (_) { /* ignore */ } }
  }
  async clearFinished(since = 0) {
    if (!since) return this.rpc('aria2.purgeDownloadResult');
    for (const [gid, at] of this.doneAt || []) if (at >= since) { try { await this.rpc('aria2.removeDownloadResult', [gid]); } catch (_) { /* already gone */ } this.doneAt.delete(gid); }
  }
  sweepCookies() { try { fs.rmSync(path.join(this.dataDir, 'cookies'), { recursive: true, force: true }); } catch (_) { /* ignore */ } }
  async stop() {
    this.stopping = true;
    clearInterval(this.poller); this.sweepCookies();
    if (this.proc) { try { await this.rpc('aria2.shutdown'); } catch (_) { try { this.proc.kill(); } catch (__) { /* gone */ } } }
  }
}
module.exports = { Aria };
