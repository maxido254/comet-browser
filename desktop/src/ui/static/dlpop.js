'use strict';
const C = window.comet; let items = [];
function draw() {
  const act = items.filter((i) => i.kind !== 'torrent' && ['active', 'waiting', 'paused'].includes(i.status));
  const recent = items.filter((i) => i.kind !== 'torrent' && !act.includes(i)).slice(-4).reverse();
  const shown = act.concat(recent).slice(0, 8);
  $('#ttl').textContent = act.length ? (act.length === 1 ? '1 download in progress' : act.length + ' downloads in progress') : 'Downloads';
  const box = $('#list'); box.textContent = '';
  if (!shown.length) box.append(h('div', { class: 'dim small', style: 'padding:10px' }, 'No downloads yet'));
  for (const it of shown) {
    const pct = it.total ? Math.min(100, (it.done / it.total) * 100) : 0; const done = it.status === 'complete';
    const sub = it.error ? it.error : done ? fmtBytes(it.total) + ' - done' : it.status === 'paused' ? 'Paused' : fmtBytes(it.done) + (it.total ? ' of ' + fmtBytes(it.total) : '') + ' - ' + fmtBytes(it.speed) + '/s';
    box.append(h('div', { class: 'd' }, h('div', { class: 't' }, h('div', { class: 'nm', title: it.name }, it.name),
      done ? h('button', { class: 'btn ghost sm', onclick: () => C.invoke('dl:show', it.gid) }, 'Show') : null),
      h('div', { class: 'small dim' }, sub), done || it.error ? null : h('div', { class: 'bar' }, h('i', { style: 'width:' + pct + '%' }))));
  }
  C.invoke('dlpop:size', Math.min(380, document.querySelector('header').offsetHeight + box.scrollHeight + 52));
}
$('#all').onclick = () => C.invoke('dlpop:all');
C.on('downloads', (l) => { items = l; draw(); });
C.invoke('dl:list').then((l) => { items = l; draw(); });
addEventListener('keydown', (e) => { if (e.key === 'Escape') C.invoke('dlpop:hide'); });
