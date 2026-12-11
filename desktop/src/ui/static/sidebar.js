'use strict';
const C = window.comet;
$('#hd').innerHTML = icon('book') + '<span>Bookmarks</span>';
$('#more').onclick = (e) => { e.preventDefault(); C.invoke('sidebar:more'); };
function render(list) {
  const box = $('#list'); box.textContent = '';
  if (!list.length) box.append(h('div', { class: 'empty small' }, 'Press the star in the address bar to keep a page here.'));
  for (const b of list.slice(0, 40)) {
    box.append(h('div', { class: 'bm', title: b.url, onclick: () => C.invoke('sidebar:open', b.url) }, favicon(b.url, 20),
      h('span', { class: 'grow ell' }, b.title || b.url),
      h('button', { class: 'x', html: icon('x'), title: 'Remove', onclick: (e) => { e.stopPropagation(); C.invoke('bm:remove', b.url); } })));
  }
}
C.on('bookmarks', render);
C.invoke('bm:list').then(render);
