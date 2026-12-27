'use strict';
const C = window.comet; let all = [];
function draw() {
  const q = $('#q').value.toLowerCase(); const box = $('#list'); box.textContent = '';
  const l = all.filter((b) => !q || b.title.toLowerCase().includes(q) || b.url.toLowerCase().includes(q));
  if (!l.length) box.append(h('div', { class: 'empty' }, all.length ? 'Nothing matches that search.' : 'No bookmarks yet. Tap the star in the address bar to save a page.'));
  const names = [...new Set(all.map((x) => x.folder).filter(Boolean))].sort();
  box.append(h('datalist', { id: 'folders' }, ...names.map((n) => h('option', { value: n }))));
  for (const folder of ['', ...names]) {
    const items = l.filter((x) => (x.folder || '') === folder);
    if (!items.length) continue;
    if (folder) box.append(h('h3', {}, folder));
    for (const b of items) box.append(row(b));
  }
}
function row(b) {
  const el = h('div', { class: 'card it' });
  const move = () => {
    const name = h('input', { class: 'input', placeholder: 'Folder name (empty for none)' });
    name.setAttribute('list', 'folders'); name.value = b.folder || '';
    const save = async () => { await C.invoke('bm:move', b.url, name.value); b.folder = name.value.trim().slice(0, 80); draw(); };
    name.onkeydown = (e) => { if (e.key === 'Enter') save(); if (e.key === 'Escape') draw(); };
    el.textContent = '';
    el.append(h('span', { class: 'grow ell' }, b.title || b.url), name, h('button', { class: 'btn sm', onclick: save }, 'Save'), h('button', { class: 'btn sm', onclick: draw }, 'Cancel'));
    name.focus();
  };
  el.append(favicon(b.url, 24), h('a', { class: 'grow ell', href: b.url, onclick: (e) => { e.preventDefault(); C.invoke('nav:go', b.url); } }, b.title || b.url),
    h('span', { class: 'dim small' }, hostOf(b.url)), h('button', { class: 'btn sm', onclick: move }, 'Move'),
    h('button', { class: 'btn danger sm', onclick: async () => { await C.invoke('bm:remove', b.url); all = all.filter((x) => x.url !== b.url); draw(); } }, 'Remove'));
  return el;
}
$('#q').addEventListener('input', draw);
C.invoke('bm:list').then((l) => { all = l; draw(); }); C.on('bookmarks', (l) => { all = l; draw(); });
$('#imp').onclick = async () => { try { const r = await C.invoke('bm:import'); if (r.ok) toast(r.added ? r.added + ' bookmarks added' : 'Nothing new to add'); } catch (e) { toast(String(e.message || e).replace(/^Error invoking remote method '[^']+': (Error: )?/, '')); } };
$('#exp').onclick = async () => { try { const r = await C.invoke('bm:export'); if (r.ok) toast('Saved ' + r.count + ' bookmarks'); } catch (e) { toast('We couldn\u2019t save that file.'); } };
