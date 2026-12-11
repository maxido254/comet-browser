'use strict';
const path = require('path');

// Pure helpers for "Install as app": naming, picking an icon, building shortcut files.

const idFor = (url) => {
  let h = 5381; const s = String(url);
  for (let i = 0; i < s.length; i++) h = ((h << 5) + h + s.charCodeAt(i)) >>> 0;
  return h.toString(36);
};

const cap = (s) => (s ? s[0].toUpperCase() + s.slice(1) : s);

// Prefer the site's own name (og:site_name etc.); otherwise the main part of the host name.
function pickName(meta, url) {
  const given = String((meta && meta.name) || '').trim();
  if (given && given.length <= 40) return given;
  let host = '';
  try { host = new URL(url).hostname.replace(/^(www|m|mobile|web)\./, ''); } catch (_) { /* ignore */ }
  const parts = host.split('.');
  const main = parts.length > 2 && parts[parts.length - 2].length <= 3 ? parts[parts.length - 3] : parts[Math.max(0, parts.length - 2)] || host;
  return cap(main || 'App').slice(0, 40);
}

// Biggest icons first; touch icons are usually the sharpest. Fallbacks are tried last.
function rankIcons(icons, url) {
  const out = [];
  let origin = '';
  try { origin = new URL(url).origin; } catch (_) { return out; }
  const list = (icons || []).filter((i) => i && /^https?:/i.test(i.href || ''));
  list.sort((a, b) => (b.touch - a.touch) || (b.size - a.size));
  for (const i of list) if (!out.includes(i.href)) out.push(i.href);
  for (const f of [origin + '/apple-touch-icon.png', origin + '/favicon.ico', 'https://www.google.com/s2/favicons?sz=128&domain=' + new URL(url).hostname]) if (!out.includes(f)) out.push(f);
  return out;
}

// A .ico file that holds one PNG picture (supported since Windows Vista).
function pngToIco(png, size = 256) {
  const head = Buffer.alloc(22);
  head.writeUInt16LE(0, 0); head.writeUInt16LE(1, 2); head.writeUInt16LE(1, 4);
  head[6] = size >= 256 ? 0 : size; head[7] = size >= 256 ? 0 : size; head[8] = 0; head[9] = 0;
  head.writeUInt16LE(1, 10); head.writeUInt16LE(32, 12);
  head.writeUInt32LE(png.length, 14); head.writeUInt32LE(22, 18);
  return Buffer.concat([head, png]);
}

const execQuote = (s) => '"' + String(s).replace(/(["`$\\])/g, '\\$1') + '"';
function desktopEntry(app, exe, iconPath) {
  const name = String(app.name).replace(/[\r\n]/g, ' ');
  return ['[Desktop Entry]', 'Type=Application', 'Name=' + name, 'Comment=' + name + ' (Comet app)', 'Exec=' + execQuote(exe) + ' --app=' + app.id,
    'Icon=' + iconPath, 'Terminal=false', 'Categories=Network;', 'StartupWMClass=comet-app-' + app.id, ''].join('\n');
}

const safeFile = (name) => String(name).replace(/[^\p{L}\p{N} ._-]/gu, '').trim().slice(0, 40) || 'App';
const appIdArg = (argv) => { const a = (argv || []).find((x) => /^--app=[a-z0-9]+$/.test(x)); return a ? a.slice(6) : ''; };

module.exports = { idFor, pickName, rankIcons, pngToIco, desktopEntry, safeFile, appIdArg, execQuote };
