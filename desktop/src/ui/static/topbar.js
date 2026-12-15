'use strict';
const C = window.comet; let S = null; let editing = false;
const set = (id, ic) => { $('#' + id).innerHTML = icon(ic); };
[['back', 'back'], ['fwd', 'fwd'], ['rel', 'reload'], ['inst', 'install'], ['star', 'star'], ['share', 'share'], ['vid', 'video'], ['bk', 'book'], ['dl', 'down'], ['more', 'more'], ['shield', 'shield']].forEach(([a, b]) => set(a, b));
if (C.platform === 'win32') document.body.classList.add('win');
const urlEl = $('#url');
$('#back').onclick = () => C.invoke('nav:back'); $('#fwd').onclick = () => C.invoke('nav:forward');
$('#rel').onclick = () => C.invoke(S && S.loading ? 'nav:stop' : 'nav:reload');
$('#inst').onclick = () => C.invoke('app:install'); $('#star').onclick = () => C.invoke('bm:toggle'); $('#share').onclick = () => C.invoke('nav:copy');
$('#shield').onclick = (e) => { const r = e.currentTarget.getBoundingClientRect(); C.invoke('menu:shield', r.left, r.bottom); };
$('#vid').onclick = () => C.invoke('vid:toggle'); $('#bk').onclick = () => C.invoke('sidebar:toggle');
$('#dl').onclick = () => C.invoke('dlpop:toggle');
C.on('downloads', (l) => {
  const n = l.filter((i) => i.kind !== 'torrent' && (i.status === 'active' || i.status === 'waiting')).length; const b = $('#dl');
  const old = b.querySelector('.badge'); if (old) old.remove();
  if (n) b.append(h('span', { class: 'badge' }, String(n)));
});
C.invoke('dl:list').then((l) => { const n = l.filter((i) => i.kind !== 'torrent' && (i.status === 'active' || i.status === 'waiting')).length; if (n) $('#dl').append(h('span', { class: 'badge' }, String(n))); });
$('#more').onclick = (e) => { const r = e.currentTarget.getBoundingClientRect(); C.invoke('menu:more', r.left, r.bottom); };
$('#prof').onclick = (e) => { const r = e.currentTarget.getBoundingClientRect(); C.invoke('menu:profiles', r.left, r.bottom); };
urlEl.addEventListener('focus', () => { editing = true; urlEl.select(); });
urlEl.addEventListener('blur', () => { editing = false; if (S) urlEl.value = S.url; });
urlEl.addEventListener('keydown', (e) => { if (e.key === 'Enter') { C.invoke('nav:go', urlEl.value); urlEl.blur(); } if (e.key === 'Escape') urlEl.blur(); });
C.on('focusUrl', () => urlEl.focus());

function renderTabs() {
  const box = $('#tabs'); box.textContent = '';
  for (const t of S.tabs) {
    const fv = h('span', { class: 'fv' }, (t.title || 'N')[0].toUpperCase());
    if (t.favicon) { const im = new Image(); im.onload = () => { fv.textContent = ''; fv.append(im); }; im.src = t.favicon; }
    const el = h('div', { class: 'tab' + (t.active ? ' active' : ''), title: t.title, onmousedown: (e) => { if (e.button === 1) { e.preventDefault(); C.invoke('tab:close', t.id); } else if (e.button === 0 && !t.active) C.invoke('tab:activate', t.id); } },
      t.loading ? h('span', { class: 'spin' }) : fv, h('span', { class: 't' }, t.title || 'New Tab'),
      h('button', { class: 'cl', title: 'Close tab', html: icon('x'), onmousedown: (e) => { e.stopPropagation(); }, onclick: (e) => { e.stopPropagation(); C.invoke('tab:close', t.id); } }));
    box.append(el);
  }
  box.append(h('button', { id: 'plus', title: 'New tab', html: icon('plus'), onclick: () => C.invoke('tab:new') }));
}
function renderInfo() {
  const el = $('#info'); const b = S.infobar; el.textContent = ''; el.classList.toggle('show', !!b);
  if (!b) return;
  if (b.needsSetup || b.locked) {
    const pw = h('input', { type: 'password', placeholder: b.needsSetup ? 'Choose a master password' : 'Master password' });
    el.append(h('span', {}, (b.needsSetup ? 'Protect saved passwords with a master password to save for ' : 'Unlock to save the password for ') + b.host), pw,
      h('button', { class: 'btn sm', onclick: async () => { try { const r = await C.invoke('infobar:unlock', pw.value); if (!r.ok) pw.style.borderColor = 'var(--danger)'; } catch (e) { pw.style.borderColor = 'var(--danger)'; pw.value = ''; pw.placeholder = 'Use 6+ characters'; } } }, b.needsSetup ? 'Set and save' : 'Unlock and save'),
      h('span', { class: 'sp' }), h('button', { class: 'btn ghost sm', onclick: () => C.invoke('infobar:dismiss') }, 'Not now'));
  } else {
    el.append(h('span', { html: icon('key') }), h('span', {}, 'Save password for ' + b.host + (b.user ? ' (' + b.user + ')' : '') + '?'), h('span', { class: 'sp' }),
      h('button', { class: 'btn sm', onclick: () => C.invoke('infobar:save') }, 'Save'),
      h('button', { class: 'btn ghost sm', onclick: () => C.invoke('infobar:never') }, 'Never for this site'),
      h('button', { class: 'ib', style: 'width:28px;height:28px', html: icon('x'), onclick: () => C.invoke('infobar:dismiss') }));
  }
}
C.on('state', (s) => {
  S = s;
  renderTabs(); renderInfo();
  if (!editing) urlEl.value = s.url;
  $('#back').disabled = !s.canBack; $('#fwd').disabled = !s.canFwd;
  set('rel', s.loading ? 'stop' : 'reload');
  $('#lk').className = 'lk' + (s.secure ? '' : ' warn'); $('#lk').innerHTML = s.secure ? icon('lock') : icon('globe');
  $('#inst').style.display = s.canInstall ? '' : 'none';
  const star = $('#star'); star.classList.toggle('on', s.bookmarked); star.style.display = s.canBookmark ? '' : 'none';
  $('#bk').style.display = s.canBookmark ? '' : 'none';
  $('#bk').classList.toggle('on', s.sidebarOpen);
  const sh = $('#shield'); sh.classList.toggle('off', !s.shield); sh.querySelector('.badge') && sh.querySelector('.badge').remove();
  if (s.blocked) sh.append(h('span', { class: 'badge' }, s.blocked > 99 ? '99+' : String(s.blocked)));
  sh.style.display = s.internal ? 'none' : '';
  const vid = $('#vid'); vid.querySelector('.badge') && vid.querySelector('.badge').remove();
  if (s.videoCount) vid.append(h('span', { class: 'badge' }, String(s.videoCount)));
  const av = $('#av'); av.style.background = s.profile.color;
  av.textContent = s.kind === 'tor' ? 'T' : s.kind === 'private' ? 'P' : (s.profile.name[0] || '?').toUpperCase();
  document.title = s.kind;
});
C.invoke('ui:ready');
