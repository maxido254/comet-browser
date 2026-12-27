'use strict';
const C = window.comet;
$('#si').innerHTML = icon('search');
let info = null;
function greet(name) {
  const hr = new Date().getHours(); const g = hr < 5 ? 'Good evening' : hr < 12 ? 'Good morning' : hr < 18 ? 'Good afternoon' : 'Good evening';
  return g + (name ? ', ' + name : '');
}
$('#f').addEventListener('submit', (e) => { e.preventDefault(); const v = $('#q').value.trim(); if (v) C.invoke('nav:go', v); });
async function drawShortcuts() {
  const list = await C.invoke('short:list'); const grid = $('#grid'); grid.textContent = '';
  const canEdit = info.kind === 'normal';
  for (const s of list) {
    const t = h('a', { class: 'tile', href: s.url, title: s.url, onclick: (e) => { e.preventDefault(); C.invoke('nav:go', s.url); } }, favicon(s.url, 36), h('span', { class: 'n' }, s.title));
    if (canEdit) t.append(h('button', { class: 'rm', title: 'Remove', html: icon('x'), onclick: async (e) => { e.preventDefault(); e.stopPropagation(); await C.invoke('short:remove', s.url); drawShortcuts(); } }));
    grid.append(t);
  }
  if (canEdit) grid.append(h('a', { class: 'tile add', href: '#', onclick: async (e) => {
    e.preventDefault(); e.currentTarget.replaceWith(addBox());
  } }, h('span', { html: icon('plus'), style: 'width:36px;height:36px;display:flex;align-items:center;justify-content:center' }), h('span', { class: 'n' }, 'Add shortcut')));
}
function addBox() {
  const u = h('input', { class: 'input', placeholder: 'Web address', style: 'padding:6px 10px;font-size:12px' });
  const box = h('div', { class: 'tile' }, u, h('button', { class: 'btn sm', onclick: async () => { if (u.value.trim()) { await C.invoke('short:add', hostOf(/^https?:/.test(u.value) ? u.value : 'https://' + u.value), u.value.trim()); drawShortcuts(); } } }, 'Add'));
  setTimeout(() => u.focus(), 0); u.addEventListener('keydown', (e) => { if (e.key === 'Enter') box.querySelector('button').click(); });
  return box;
}
(async () => {
  info = await C.invoke('app:info');
  $('#greet').textContent = greet(info.kind === 'normal' ? info.profile.name : '');
  $('#q').placeholder = 'Search Google or type a web address';
  if (info.kind === 'tor') { $('#note').hidden = false; $('#note').innerHTML = '<b>Tor window.</b> Your traffic goes through the Tor network, and nothing is saved when you close this window. This isn\u2019t the Tor Browser, so it doesn\u2019t hide things like your screen size. Try not to sign in to accounts that know who you are.'; }
  if (info.kind === 'private') { $('#note').hidden = false; $('#note').innerHTML = '<b>Private window.</b> Your history, cookies and passwords are forgotten when you close it.'; }
  $('#foot').innerHTML = 'Comet — Version ' + info.version + ' (64-bit) • <a href="#" id="pv">Privacy</a> • <a href="#" id="st">Settings</a>';
  $('#st').onclick = (e) => { e.preventDefault(); C.invoke('nav:go', 'comet://settings'); };
  $('#pv').onclick = (e) => { e.preventDefault(); C.invoke('nav:go', 'comet://settings#privacy'); };
  drawShortcuts();
})();
