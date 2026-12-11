'use strict';
const fs = require('fs');
const net = require('net');
const path = require('path');
const { spawn } = require('child_process');
const EventEmitter = require('events');

function freePort() {
  return new Promise((res, rej) => {
    const s = net.createServer();
    s.once('error', rej);
    s.listen(0, '127.0.0.1', () => { const p = s.address().port; s.close(() => res(p)); });
  });
}

// Runs a bundled "tor" program and reports bootstrap progress. Browser traffic is sent through its SOCKS port.
class Tor extends EventEmitter {
  constructor({ binDir, dataDir }) {
    super();
    this.binDir = binDir; this.dataDir = dataDir;
    this.proc = null; this.port = 0;
    this.state = { phase: 'idle', progress: 0, message: '' };
  }
  exe() {
    const names = process.platform === 'win32' ? ['tor/tor.exe', 'tor.exe'] : ['tor/tor', 'tor'];
    for (const n of names) { const p = path.join(this.binDir, n); if (fs.existsSync(p)) return p; }
    return null;
  }
  available() { return !!this.exe(); }
  set(s) { this.state = { ...this.state, ...s }; this.emit('state', this.state); }
  start() {
    if (this.ready) return this.ready;
    this.ready = this._start().catch((e) => { this.ready = null; this.set({ phase: 'error', message: e.message }); throw e; });
    return this.ready;
  }
  async _start() {
    const exe = this.exe();
    if (!exe) throw new Error('The Tor program is not included in this build.');
    this.port = await freePort();
    fs.mkdirSync(this.dataDir, { recursive: true });
    const geo = ['geoip', 'data/geoip'].map((n) => path.join(path.dirname(exe), n)).find((p) => fs.existsSync(p))
      || [path.join(this.binDir, 'data', 'geoip'), path.join(this.binDir, 'tor', 'data', 'geoip')].find((p) => fs.existsSync(p));
    const geo6 = geo && fs.existsSync(geo + '6') ? geo + '6' : null;
    const lines = [
      `SocksPort 127.0.0.1:${this.port}`,
      `DataDirectory ${this.dataDir}`,
      'ClientOnly 1', 'AvoidDiskWrites 1', 'SafeLogging 1', 'Log notice stdout',
    ];
    if (geo) lines.push(`GeoIPFile ${geo}`);
    if (geo6) lines.push(`GeoIPv6File ${geo6}`);
    const torrc = path.join(this.dataDir, 'torrc');
    fs.writeFileSync(torrc, lines.join('\n') + '\n');
    this.set({ phase: 'starting', progress: 0, message: 'Starting Tor…' });
    const proc = spawn(exe, ['-f', torrc], { cwd: path.dirname(exe), windowsHide: true, env: { ...process.env, LD_LIBRARY_PATH: path.dirname(exe) } });
    this.proc = proc;
    return new Promise((resolve, reject) => {
      let buf = '';
      const timer = setTimeout(() => reject(new Error('Tor took too long to connect. Check your internet connection.')), 120000);
      const onData = (d) => {
        buf += d.toString();
        let i;
        while ((i = buf.indexOf('\n')) >= 0) {
          const line = buf.slice(0, i); buf = buf.slice(i + 1);
          const m = /Bootstrapped (\d+)%[^:]*: ?(.*)$/.exec(line);
          if (m) {
            const p = Number(m[1]);
            this.set({ phase: p >= 100 ? 'ready' : 'starting', progress: p, message: m[2] });
            if (p >= 100) { clearTimeout(timer); resolve(this.port); }
          } else if (/\[err\]/.test(line)) {
            this.set({ message: line.replace(/^.*\[err\]\s*/, '') });
          }
        }
      };
      proc.stdout.on('data', onData);
      proc.stderr.on('data', onData);
      proc.once('error', (e) => { clearTimeout(timer); reject(e); });
      proc.once('exit', (code) => {
        clearTimeout(timer); this.proc = null; this.ready = null;
        if (this.state.phase !== 'ready') reject(new Error('Tor stopped (code ' + code + ').'));
        else this.set({ phase: 'idle', progress: 0, message: 'Tor stopped.' });
      });
    });
  }
  stop() { if (this.proc) { try { this.proc.kill(); } catch (_) { /* gone */ } } this.proc = null; this.ready = null; }
}
module.exports = { Tor, freePort };
