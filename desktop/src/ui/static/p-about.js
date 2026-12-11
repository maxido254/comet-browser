'use strict';
const C = window.comet;
C.invoke('app:info').then((i) => { $('#ver').textContent = 'Version ' + i.version; });
$('#mail').onclick = (e) => { e.preventDefault(); navigator.clipboard.writeText('maxkyle921@gmail.com').then(() => toast('Email copied')); };
$('#wa').onclick = (e) => { e.preventDefault(); C.invoke('app:openExternal', 'https://wa.me/254115710055'); };
