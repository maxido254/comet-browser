'use strict';
const C = window.comet; let all = [];
function draw() {
  const q = $('#q').value.toLowerCase(); const box = $('#list'); box.textContent = '';
  const l = all.filter((b) => !q || b.title.toLowerCase().includes(q) || b.url.toLowerCase().includes(q));
  if (!l.length) box.append(h('div', { class: 'empty' }, all.length ? 'Nothing matches' : 'No bookmarks yet'));
  for (const b of l) box.append(h('div', { class: 'card it' }, favicon(b.url, 24), h('a', { class: 'grow ell', href: b.url, onclick: (e) => { e.preventDefault(); C.invoke('nav:go', b.url); } }, b.title || b.url),
    h('span', { class: 'dim small' }, hostOf(b.url)), h('button', { class: 'btn danger sm', onclick: async () => { await C.invoke('bm:remove', b.url); all = all.filter((x) => x.url !== b.url); draw(); } }, 'Remove')));
}
$('#q').addEventListener('input', draw);
C.invoke('bm:list').then((l) => { all = l; draw(); }); C.on('bookmarks', (l) => { all = l; draw(); });
