'use strict';
const C = window.comet;
async function draw() {
  const l = await C.invoke('hist:list', $('#q').value); const box = $('#list'); box.textContent = '';
  if (!l.length) box.append(h('div', { class: 'empty' }, 'Nothing here yet. Pages you visit will show up in this list.'));
  let day = '';
  for (const x of l) {
    const dt = new Date(x.t); const day0 = (z) => new Date(z.getFullYear(), z.getMonth(), z.getDate()).getTime(); const diff = Math.round((day0(new Date()) - day0(dt)) / 864e5);
    const d = diff === 0 ? 'Today' : diff === 1 ? 'Yesterday' : dt.toLocaleDateString(undefined, { weekday: 'long', month: 'short', day: 'numeric' });
    if (d !== day) { day = d; box.append(h('h2', {}, d)); }
    box.append(h('div', { class: 'card it' }, h('span', { class: 'dim small' }, new Date(x.t).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })), favicon(x.url, 22),
      h('a', { class: 'grow ell', href: x.url, onclick: (e) => { e.preventDefault(); C.invoke('nav:go', x.url); } }, x.title || x.url), h('span', { class: 'dim small ell', style: 'max-width:200px' }, hostOf(x.url)),
      h('button', { class: 'btn ghost sm', onclick: async () => { await C.invoke('hist:remove', x.url); draw(); } }, 'Remove')));
  }
}
$('#q').addEventListener('input', draw); $('#clr').onclick = () => C.invoke('nav:go', 'comet://settings#clear');
draw();
