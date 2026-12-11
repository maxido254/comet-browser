'use strict';
const C = window.comet; $('#ic').innerHTML = icon('video');
$('#close').onclick = () => C.invoke('vid:toggle');
function nameOf(u) { try { return decodeURIComponent(new URL(u).pathname.split('/').pop()) || hostOf(u); } catch (_) { return u; } }
function render(list) {
  const box = $('#list'); box.textContent = '';
  if (!list.length) box.append(h('div', { class: 'empty small' }, 'No videos found yet. Play one and it will show up here.'));
  for (const v of list) {
    box.append(h('div', { class: 'v' }, h('span', { html: icon(v.mime.startsWith('audio') ? 'play' : 'video') }),
      h('span', { class: 'grow ell', title: v.url }, v.label || nameOf(v.url)), h('span', { class: 'dim small' }, v.hls ? 'MP4 · streamed video' : v.mime.split('/')[1] + (v.size ? ' · ' + fmtBytes(v.size) : '')),
      h('button', { class: 'btn sm', onclick: (e) => { C.invoke('vid:download', v.url); e.target.textContent = 'Added'; } }, 'Download')));
  }
}
C.on('videos', render); C.invoke('vid:list').then(render);
