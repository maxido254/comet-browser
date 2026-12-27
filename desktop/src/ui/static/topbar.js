'use strict';
const C = window.comet; let S = null; let editing = false; let dragId = null;
const set = (id, ic) => { $('#' + id).innerHTML = icon(ic); };
[['back', 'back'], ['fwd', 'fwd'], ['rel', 'reload'], ['home', 'home'], ['inst', 'install'], ['star', 'star'], ['share', 'share'], ['vid', 'video'], ['bk', 'book'], ['dl', 'down'], ['more', 'more'], ['shield', 'shield'], ['fp', 'up'], ['fn', 'down2'], ['fx', 'x']].forEach(([a, b]) => set(a, b));
if (C.platform === 'win32') document.body.classList.add('win');
const urlEl = $('#url');
$('#back').onclick = () => C.invoke('nav:back'); $('#fwd').onclick = () => C.invoke('nav:forward'); $('#home').onclick = () => C.invoke('nav:home');
$('#rel').onclick = () => C.invoke(S && S.loading ? 'nav:stop' : 'nav:reload');
$('#inst').onclick = () => C.invoke('app:install'); $('#star').onclick = () => C.invoke('bm:toggle'); $('#share').onclick = () => C.invoke('nav:copy');
$('#shield').onclick = (e) => { const r = e.currentTarget.getBoundingClientRect(); C.invoke('menu:shield', r.left, r.bottom); };
$('#vid').onclick = () => C.invoke('vid:toggle'); $('#bk').onclick = () => C.invoke('sidebar:toggle');
$('#dl').onclick = () => C.invoke('dlpop:toggle');
$('#zoomchip').onclick = () => C.invoke('nav:zoomReset');
C.on('downloads', (l) => {
  const n = l.filter((i) => i.kind !== 'torrent' && (i.status === 'active' || i.status === 'waiting')).length; const b = $('#dl');
  const old = b.querySelector('.badge'); if (old) old.remove();
  if (n) b.append(h('span', { class: 'badge' }, String(n)));
});
C.invoke('dl:list').then((l) => { const n = l.filter((i) => i.kind !== 'torrent' && (i.status === 'active' || i.status === 'waiting')).length; if (n) $('#dl').append(h('span', { class: 'badge' }, String(n))); });
$('#more').onclick = (e) => { const r = e.currentTarget.getBoundingClientRect(); C.invoke('menu:more', r.left, r.bottom); };
$('#prof').onclick = (e) => { const r = e.currentTarget.getBoundingClientRect(); C.invoke('menu:profiles', r.left, r.bottom); };

// ---- address bar with suggestions ----
let rows = []; let sel = -1; let typed = ''; let seq = 0; let remoteT = null;
const sug = $('#sug');
function hideSug() { rows = []; sel = -1; sug.classList.remove('show'); sug.textContent = ''; C.invoke('sug:size', 0); }
function renderSug() {
  sug.textContent = '';
  if (!rows.length) return hideSug();
  rows.forEach((r, i) => {
    const el = h('div', { class: 'row' + (i === sel ? ' sel' : ''), onmousedown: (e) => { e.preventDefault(); pick(r); } },
      h('span', { html: icon(r.type === 'search' ? 'search' : r.type === 'bookmark' ? 'star' : 'clock') }),
      h('span', { class: 't' }, r.type === 'search' ? r.text : r.title), r.type === 'search' ? h('span', { class: 'u' }, '– Google search') : h('span', { class: 'u' }, r.url.replace(/^https?:\/\/(www\.)?/, '')));
    sug.append(el);
  });
  sug.classList.add('show'); C.invoke('sug:size', rows.length * 34 + 14);
}
function pick(r) { hideSug(); urlEl.blur(); C.invoke('nav:go', r.type === 'search' ? r.text : r.url); }
async function ask() {
  const q = urlEl.value.trim(); typed = urlEl.value; const my = ++seq; clearTimeout(remoteT);
  if (!q || !editing) return hideSug();
  const local = await C.invoke('sug:local', q).catch(() => []);
  if (my !== seq) return;
  rows = local.slice(0, 5); sel = -1; renderSug();
  remoteT = setTimeout(async () => {
    const rem = await C.invoke('sug:remote', q).catch(() => []);
    if (my !== seq || !editing) return;
    const seen = new Set(rows.map((r) => r.url));
    rows = rows.concat(rem.filter((t) => typeof t === 'string').map((t) => ({ type: 'search', text: t }))).slice(0, 8).filter((r) => r.type === 'search' || !seen.has(r.url) || true);
    renderSug();
  }, 160);
}
urlEl.addEventListener('focus', () => { editing = true; urlEl.select(); });
urlEl.addEventListener('blur', () => { editing = false; seq++; hideSug(); if (S) urlEl.value = S.url; });
urlEl.addEventListener('input', ask);
urlEl.addEventListener('keydown', (e) => {
  if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
    if (!rows.length) return; e.preventDefault();
    sel += e.key === 'ArrowDown' ? 1 : -1; if (sel >= rows.length) sel = -1; if (sel < -1) sel = rows.length - 1;
    const r = rows[sel]; urlEl.value = r ? (r.type === 'search' ? r.text : r.url) : typed; renderSug();
  } else if (e.key === 'Enter') { C.invoke('nav:go', urlEl.value); urlEl.blur(); }
  else if (e.key === 'Escape') { if (rows.length) { urlEl.value = typed; hideSug(); } else urlEl.blur(); }
});
C.on('focusUrl', () => urlEl.focus());

// ---- find in page ----
const fq = $('#fq');
fq.addEventListener('input', () => C.invoke('find:run', fq.value, true, false));
fq.addEventListener('keydown', (e) => { if (e.key === 'Enter') { e.preventDefault(); C.invoke('find:run', fq.value, !e.shiftKey, true); } if (e.key === 'Escape') C.invoke('find:close'); });
$('#fn').onclick = () => C.invoke('find:run', fq.value, true, true); $('#fp').onclick = () => C.invoke('find:run', fq.value, false, true); $('#fx').onclick = () => C.invoke('find:close');
C.on('focusFind', () => { fq.focus(); fq.select(); });

// ---- tabs ----
function renderTabs() {
  const box = $('#tabs'); if (dragId !== null) return; box.textContent = '';
  S.tabs.forEach((t, i) => {
    const fv = h('span', { class: 'fv' }, (t.title || 'N')[0].toUpperCase());
    if (t.favicon) { const im = new Image(); im.onload = () => { fv.textContent = ''; fv.append(im); }; im.src = t.favicon; }
    const title = (t.title || 'New tab') + (t.muted ? ' (muted)' : '');
    const el = h('div', { class: 'tab' + (t.active ? ' active' : '') + (t.pinned ? ' pin' : '') + (t.asleep ? ' asleep' : ''), title, draggable: 'true',
      onmousedown: (e) => { if (e.button === 1) { e.preventDefault(); C.invoke('tab:close', t.id); } else if (e.button === 0 && !t.active) C.invoke('tab:activate', t.id); },
      oncontextmenu: (e) => { e.preventDefault(); C.invoke('tab:menu', t.id, e.clientX, e.clientY); } },
      t.loading ? h('span', { class: 'spin' }) : fv);
    if (!t.pinned) el.append(h('span', { class: 't' }, t.title || 'New tab'));
    if (t.audible || t.muted) el.append(h('span', { class: 'au', title: t.muted ? 'Unmute site' : 'Mute site', html: icon(t.muted ? 'mute' : 'speaker'), onmousedown: (e) => e.stopPropagation(), onclick: (e) => { e.stopPropagation(); C.invoke('tab:mute', t.id); } }));
    if (!t.pinned) el.append(h('button', { class: 'cl', title: 'Close tab', html: icon('x'), onmousedown: (e) => { e.stopPropagation(); }, onclick: (e) => { e.stopPropagation(); C.invoke('tab:close', t.id); } }));
    el.addEventListener('dragstart', (e) => { dragId = t.id; el.classList.add('drag'); e.dataTransfer.effectAllowed = 'move'; e.dataTransfer.setData('text/plain', String(t.id)); });
    el.addEventListener('dragover', (e) => { if (dragId === null) return; e.preventDefault(); el.classList.add('over'); });
    el.addEventListener('dragleave', () => el.classList.remove('over'));
    el.addEventListener('drop', (e) => { e.preventDefault(); const id = dragId; dragId = null; if (id !== null && id !== t.id) C.invoke('tab:move', id, i); else renderTabs(); });
    el.addEventListener('dragend', () => { dragId = null; if (S) renderTabs(); });
    box.append(el);
  });
  box.append(h('button', { id: 'plus', title: 'New tab', html: icon('plus'), onclick: () => C.invoke('tab:new') }));
}

// ---- bookmarks bar ----
let barKey = '';
async function renderBar() {
  const bar = $('#bar'); bar.classList.toggle('show', !!S.bar);
  if (!S.bar) { barKey = ''; return; }
  const list = await C.invoke('bm:list').catch(() => []);
  const key = JSON.stringify(list.map((b) => b.url + b.title)); if (key === barKey) return; barKey = key;
  bar.textContent = '';
  if (!list.length) return bar.append(h('span', { class: 'none' }, 'Bookmarks you add with the star show up here.'));
  for (const b of list) {
    let host = ''; try { host = new URL(b.url).hostname; } catch (_) { /* ignore */ }
    bar.append(h('a', { class: 'bm', title: b.url, onmousedown: (e) => { e.preventDefault(); C.invoke(e.button === 1 ? 'tab:new' : 'nav:go', b.url); } }, h('span', { html: icon('star') }), h('span', { class: 't' }, b.title || host)));
  }
}
C.on('bookmarks', () => { barKey = ''; if (S) renderBar(); });

// ---- password prompt ----
function renderInfo() {
  const el = $('#info'); const b = S.infobar; el.textContent = ''; el.classList.toggle('show', !!b);
  if (!b) return;
  if (b.needsSetup || b.locked) {
    const pw = h('input', { type: 'password', placeholder: b.needsSetup ? 'Choose a master password' : 'Your master password' });
    el.append(h('span', {}, (b.needsSetup ? 'Pick a master password to keep your saved passwords safe, then we\u2019ll save the one for ' : 'Unlock your passwords to save the one for ') + b.host), pw,
      h('button', { class: 'btn sm', onclick: async () => { try { const r = await C.invoke('infobar:unlock', pw.value); if (!r.ok) { pw.style.borderColor = 'var(--danger)'; pw.value = ''; pw.placeholder = 'That didn\u2019t match. Try again.'; } } catch (e) { pw.style.borderColor = 'var(--danger)'; pw.value = ''; pw.placeholder = 'Use at least 6 characters'; } } }, b.needsSetup ? 'Set it and save' : 'Unlock and save'),
      h('span', { class: 'sp' }), h('button', { class: 'btn ghost sm', onclick: () => C.invoke('infobar:dismiss') }, 'Not now'));
  } else {
    el.append(h('span', { html: icon('key') }), h('span', {}, (b.update ? 'Update the password for ' : 'Save your password for ') + b.host + (b.user ? ' (' + b.user + ')' : '') + '?'), h('span', { class: 'sp' }),
      h('button', { class: 'btn sm', onclick: () => C.invoke('infobar:save') }, b.update ? 'Update' : 'Save'),
      h('button', { class: 'btn ghost sm', onclick: () => C.invoke('infobar:dismiss') }, 'Not now'),
      h('button', { class: 'btn ghost sm', onclick: () => C.invoke('infobar:never') }, 'Never for this site'));
  }
}
C.on('state', (s) => {
  S = s;
  renderTabs(); renderInfo(); renderBar();
  if (!editing) urlEl.value = s.url;
  $('#back').disabled = !s.canBack; $('#fwd').disabled = !s.canFwd;
  set('rel', s.loading ? 'stop' : 'reload');
  $('#home').style.display = s.home ? '' : 'none';
  $('#lk').className = 'lk' + (s.secure ? '' : ' warn'); $('#lk').innerHTML = s.secure ? icon('lock') : icon('globe');
  const zc = $('#zoomchip'); zc.classList.toggle('show', s.zoom !== 100); zc.textContent = s.zoom + '%';
  const fo = $('#find'); const was = fo.classList.contains('show'); fo.classList.toggle('show', !!s.find);
  if (s.find) $('#fc').textContent = fq.value ? (s.find.total ? s.find.active + ' of ' + s.find.total : 'No matches') : ''; else if (was) fq.value = '';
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

$('#lk').style.cursor = 'pointer';
$('#lk').onclick = (e) => { const r = e.currentTarget.getBoundingClientRect(); C.invoke('menu:site', r.left, r.bottom); };
