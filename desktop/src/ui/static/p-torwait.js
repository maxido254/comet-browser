'use strict';
const C = window.comet;
function show(s) {
  if (!s.available) { $('#t').textContent = 'Tor is not included in this build'; $('#m').textContent = 'This build was made without the Tor program, so the Tor window cannot connect.'; $('#b').style.width = '0'; return; }
  if (s.phase === 'error') { $('#t').textContent = 'Could not connect to Tor'; $('#m').textContent = s.message; $('#b').style.background = 'var(--danger)'; return; }
  $('#b').style.width = Math.max(3, s.progress) + '%'; $('#m').textContent = s.message || 'Starting'; $('#n').textContent = s.progress + '%';
}
C.on('tor', show); C.invoke('tor:state').then(show);
