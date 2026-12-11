'use strict';
const fs = require('fs');
const path = require('path');

// A small JSON file store. Writes go to a temp file first so a crash never leaves a half-written file.
class JsonStore {
  constructor(file, defaults = {}) {
    this.file = file;
    this.data = JSON.parse(JSON.stringify(defaults));
    this.timer = null;
    try {
      const raw = JSON.parse(fs.readFileSync(file, 'utf8'));
      if (raw && typeof raw === 'object') this.data = Object.assign(this.data, raw);
    } catch (_) { /* first run or unreadable: keep defaults */ }
  }
  get(k, d) { return this.data[k] === undefined ? d : this.data[k]; }
  set(k, v) { this.data[k] = v; this.save(); }
  save() {
    clearTimeout(this.timer);
    this.timer = setTimeout(() => this.flush(), 200);
  }
  flush() {
    clearTimeout(this.timer);
    try {
      fs.mkdirSync(path.dirname(this.file), { recursive: true });
      const tmp = this.file + '.tmp';
      fs.writeFileSync(tmp, JSON.stringify(this.data), { mode: 0o600 });
      fs.renameSync(tmp, this.file);
    } catch (e) { console.error('store save failed', this.file, e.message); }
  }
}
module.exports = { JsonStore };
