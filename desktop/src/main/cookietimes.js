'use strict';
// Electron doesn't say when a cookie was made, so note the first time each one appears.
const fs = require('fs');
const path = require('path');

const jars = new WeakMap();
const keyOf = (c) => [c.domain, c.path, c.name].join('\t');

function watch(ses) {
  if (jars.has(ses)) return;
  const file = ses.storagePath ? path.join(ses.storagePath, 'cookie-times.json') : null;
  let times = new Map();
  try { times = new Map(JSON.parse(fs.readFileSync(file, 'utf8'))); } catch (_) { /* first run */ }
  let timer = null;
  const save = () => {
    if (!file || timer) return;
    timer = setTimeout(() => { timer = null; fs.writeFile(file, JSON.stringify([...times]), () => {}); }, 2000);
  };
  jars.set(ses, times);
  ses.cookies.on('changed', (_e, c, cause, removed) => {
    const k = keyOf(c);
    if (!removed) { if (!times.has(k)) { times.set(k, Date.now()); save(); } } else if (cause !== 'overwrite') { times.delete(k); save(); }
  });
}

// Removes only the cookies first seen at or after `since`. Older and unknown ones stay.
async function clearSince(ses, since) {
  const times = jars.get(ses);
  if (!times) return;
  for (const c of await ses.cookies.get({})) {
    if (!(times.get(keyOf(c)) >= since)) continue;
    const url = (c.secure ? 'https://' : 'http://') + c.domain.replace(/^\./, '') + c.path;
    try { await ses.cookies.remove(url, c.name); } catch (_) { /* already gone */ }
  }
}

module.exports = { watch, clearSince };
