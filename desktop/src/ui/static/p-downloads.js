'use strict';
const C = window.comet; const TOR = document.body.dataset.page === 'torrents';
let items = [];
const label = (it) => ({ active: it.kind === 'torrent' && it.total === 0 ? 'Finding peers…' : 'Downloading', waiting: 'Waiting', paused: 'Paused', complete: 'Done', error: 'Failed', removed: 'Removed', seeding: 'Sharing' }[it.status] || it.status);
function draw() {
  const box = $('#list'); box.textContent = '';
  const list = items.filter((i) => (i.kind === 'torrent') === TOR);
  if (!list.length) { box.append(h('div', { class: 'empty' }, TOR ? 'No torrents yet' : 'No downloads yet')); return; }
  for (const it of list) {
    const pct = it.total ? Math.min(100, (it.done / it.total) * 100) : 0;
    const done = it.status === 'complete';
    const meta = done ? fmtBytes(it.total) : [fmtBytes(it.done) + (it.total ? ' of ' + fmtBytes(it.total) : ''), it.status === 'active' ? fmtBytes(it.speed) + '/s' : '', it.status === 'active' ? fmtEta(it.eta) : '', TOR && it.status === 'active' ? it.peers + ' peers' : ''].filter(Boolean).join(' · ');
    const acts = [];
    if (it.status === 'active' || it.status === 'waiting') acts.push(h('button', { class: 'btn ghost sm', onclick: () => C.invoke('dl:pause', it.gid) }, 'Pause'));
    if (it.status === 'paused') acts.push(h('button', { class: 'btn sm', onclick: () => C.invoke('dl:resume', it.gid) }, 'Resume'));
    if (done) acts.push(h('button', { class: 'btn sm', onclick: () => C.invoke('dl:open', it.gid) }, 'Open'), h('button', { class: 'btn ghost sm', onclick: () => C.invoke('dl:show', it.gid) }, 'Show'));
    acts.push(h('button', { class: 'btn ghost sm', title: 'Remove from this list, keep the file', onclick: () => C.invoke('dl:remove', it.gid, false) }, 'Remove'));
    acts.push(h('button', { class: 'btn danger sm', title: 'Delete the file from your computer', onclick: async () => {
      if (!confirm('Delete "' + it.name + '" from your computer? It goes to the Recycle Bin.')) return;
      const ok = await C.invoke('dl:delete', it.gid); toast(ok ? 'File deleted' : 'Could not delete the file');
    } }, 'Delete file'));
    box.append(h('div', { class: 'card' }, h('div', { class: 'row' }, h('div', { class: 'grow' }, h('div', { class: 'nm ell', title: it.name }, it.name), h('div', { class: 'small dim' }, it.error ? it.error : label(it) + (meta ? ' · ' + meta : ''))), h('div', { class: 'row' }, acts)),
      done || it.error ? null : h('div', { class: 'bar' }, h('i', { style: 'width:' + pct + '%' }))));
  }
}
const add = async () => {
  const v = $('#link').value.trim(); if (!v) return;
  try { await C.invoke('dl:add', v); $('#link').value = ''; } catch (e) { toast(String(e.message || e).replace(/^Error invoking remote method '[^']+': (Error: )?/, '')); }
};
$('#go').onclick = add; $('#link').addEventListener('keydown', (e) => { if (e.key === 'Enter') add(); });
$('#pa').onclick = () => C.invoke('dl:pauseAll'); $('#ra').onclick = () => C.invoke('dl:resumeAll'); $('#cl').onclick = () => C.invoke('dl:clear');
if ($('#file')) $('#file').onclick = async () => { try { await C.invoke('dl:torrentFile'); } catch (e) { toast('Could not open that file'); } };
C.on('downloads', (l) => { items = l; draw(); });
C.invoke('dl:list').then((l) => { items = l; draw(); });
C.invoke('app:info').then((i) => { if (!i.engineAvailable) $('#list').before(h('div', { class: 'card', style: 'border-color:var(--sec)' }, 'The download engine is not included in this build. Downloads from web pages are saved with the basic downloader and torrents are unavailable.')); });
C.on('toast', toast);
