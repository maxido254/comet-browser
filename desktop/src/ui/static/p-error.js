'use strict';
const C = window.comet; const q = new URLSearchParams(location.search);
$('#why').textContent = (q.get('desc') || 'Unknown error').replace(/^ERR_/, '').replace(/_/g, ' ').toLowerCase();
$('#u').textContent = q.get('url') || '';
$('#retry').onclick = () => C.invoke('err:retry', q.get('url'));
if (q.get('http')) { $('#http').hidden = false; $('#hn').hidden = false; $('#http').onclick = () => C.invoke('err:http', q.get('http')); }
