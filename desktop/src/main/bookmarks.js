'use strict';
// Bookmark folders, plus import and export in the standard "Netscape" HTML file that Chrome, Brave,
// Edge and Firefox all read and write.

const esc = (s) => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
const unesc = (s) => String(s).replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&#0*39;|&apos;/g, "'")
  .replace(/&#(\d+);/g, (_, n) => { try { return String.fromCodePoint(Number(n)); } catch (_e) { return ''; } })
  .replace(/&#x([0-9a-f]+);/gi, (_, n) => { try { return String.fromCodePoint(parseInt(n, 16)); } catch (_e) { return ''; } })
  .replace(/&amp;/g, '&');
const clean = (s, n) => unesc(String(s).replace(/<[^>]*>/g, '')).replace(/\s+/g, ' ').trim().slice(0, n);
const webUrl = (u) => /^https?:\/\//i.test(String(u || '').trim());

// list: [{url, title, t, folder}]   (folder is '' for the bookmarks bar / top level)
function toHtml(list, folders) {
  const out = ['<!DOCTYPE NETSCAPE-Bookmark-file-1>', '<META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8">', '<TITLE>Bookmarks</TITLE>', '<H1>Bookmarks</H1>', '<DL><p>'];
  const item = (b, pad) => pad + '<DT><A HREF="' + esc(b.url) + '" ADD_DATE="' + Math.floor((b.t || Date.now()) / 1000) + '">' + esc(b.title || b.url) + '</A>';
  for (const b of list.filter((x) => !x.folder)) out.push(item(b, '    '));
  const names = [...new Set([...(folders || []), ...list.map((x) => x.folder).filter(Boolean)])];
  for (const f of names) {
    out.push('    <DT><H3>' + esc(f) + '</H3>', '    <DL><p>');
    for (const b of list.filter((x) => x.folder === f)) out.push(item(b, '        '));
    out.push('    </DL><p>');
  }
  out.push('</DL><p>');
  return out.join('\n') + '\n';
}

// Returns { items: [{url,title,t,folder}], folders: [name] }. Only web addresses are kept.
function fromHtml(html) {
  const text = String(html || '').slice(0, 20 * 1024 * 1024);
  const re = /<DL\b[^>]*>|<\/DL>|<H3\b([^>]*)>([\s\S]*?)<\/H3>|<A\b([^>]*)>([\s\S]*?)<\/A>/gi;
  const stack = []; let pending = null; const items = []; const folders = new Set();
  let m;
  while ((m = re.exec(text))) {
    const tag = m[0].slice(0, 3).toLowerCase();
    if (tag === '<dl') { stack.push(pending === null ? '' : pending); pending = null; }
    else if (tag === '</d') stack.pop();
    else if (tag === '<h3') {
      const attrs = m[1] || '';
      // Chrome's own "Bookmarks bar" holds the top-level items; "Other bookmarks" is a normal folder here.
      pending = /PERSONAL_TOOLBAR_FOLDER\s*=\s*"true"/i.test(attrs) ? '' : clean(m[2], 60) || 'Imported';
    } else if (tag === '<a ' || tag === '<a\t' || tag === '<a\n' || /^<a\b/i.test(m[0])) {
      const href = /HREF\s*=\s*"([^"]*)"/i.exec(m[3] || '') || /HREF\s*=\s*'([^']*)'/i.exec(m[3] || '');
      if (!href) continue;
      const url = unesc(href[1]).trim();
      if (!webUrl(url) || url.length > 2000) continue;
      const add = /ADD_DATE\s*=\s*"?(\d+)/i.exec(m[3] || '');
      const path = stack.filter(Boolean);
      const folder = path.slice(-2).join(' / ').slice(0, 80);
      if (folder) folders.add(folder);
      items.push({ url, title: clean(m[4], 200) || url, t: add ? Number(add[1]) * 1000 : Date.now(), folder });
      if (items.length >= 20000) break;
    }
  }
  return { items, folders: [...folders] };
}

// Adds imported items, skipping addresses that are already saved. Returns how many were new.
function merge(existing, imported) {
  const have = new Set(existing.map((b) => b.url)); let added = 0;
  for (const b of imported) if (!have.has(b.url)) { have.add(b.url); existing.push(b); added++; }
  return added;
}

module.exports = { toHtml, fromHtml, merge };
