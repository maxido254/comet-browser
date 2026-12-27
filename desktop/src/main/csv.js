'use strict';
// Saved passwords as a CSV file in the same layout Chrome and Brave use: name,url,username,password,note

const quote = (v) => { const s = String(v == null ? '' : v); return /[",\r\n]/.test(s) ? '"' + s.replace(/"/g, '""') + '"' : s; };

function toCsv(rows) {
  const lines = ['name,url,username,password,note'];
  for (const r of rows) {
    let name = r.origin; try { name = new URL(r.origin).hostname.replace(/^www\./, ''); } catch (_) { /* keep origin */ }
    lines.push([name, r.origin, r.user, r.pass, ''].map(quote).join(','));
  }
  return lines.join('\r\n') + '\r\n';
}

// A small, careful CSV reader: quoted fields, doubled quotes and line breaks inside quotes.
function parse(text) {
  const rows = []; let row = []; let cell = ''; let q = false;
  const s = String(text || '').replace(/^\uFEFF/, '');
  for (let i = 0; i < s.length; i++) {
    const c = s[i];
    if (q) {
      if (c === '"') { if (s[i + 1] === '"') { cell += '"'; i++; } else q = false; } else cell += c;
    } else if (c === '"') q = true;
    else if (c === ',') { row.push(cell); cell = ''; }
    else if (c === '\n' || c === '\r') { if (c === '\r' && s[i + 1] === '\n') i++; row.push(cell); cell = ''; if (row.some((x) => x !== '')) rows.push(row); row = []; if (rows.length > 20001) break; }
    else cell += c;
  }
  if (cell !== '' || row.length) { row.push(cell); if (row.some((x) => x !== '')) rows.push(row); }
  return rows;
}

// Returns [{ url, user, pass }]. Understands Chrome, Brave, Edge and Firefox exports.
function fromCsv(text) {
  const rows = parse(text); if (rows.length < 2) return [];
  const head = rows[0].map((x) => x.trim().toLowerCase());
  const col = (...names) => head.findIndex((h) => names.includes(h));
  const iu = col('url', 'login_uri', 'website', 'origin'); const iw = col('username', 'login_username', 'user');
  const ip = col('password', 'login_password'); if (iu < 0 || ip < 0) return [];
  const out = [];
  for (const r of rows.slice(1)) {
    const url = (r[iu] || '').trim(); const pass = r[ip] || '';
    if (!url || !pass) continue;
    out.push({ url, user: iw >= 0 ? (r[iw] || '').trim() : '', pass });
    if (out.length >= 5000) break;
  }
  return out;
}

module.exports = { toCsv, fromCsv, parse };
