'use strict';
const C = window.comet; const q = new URLSearchParams(location.search);
$('#why').textContent = (q.get('desc') || 'Unknown error').replace(/^ERR_/, '').replace(/_/g, ' ').toLowerCase();
$('#u').textContent = q.get('url') || '';
$('#retry').onclick = () => C.invoke('err:retry', q.get('url'));
