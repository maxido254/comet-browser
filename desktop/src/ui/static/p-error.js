'use strict';
const C = window.comet; const q = new URLSearchParams(location.search);
// Plain words for the codes Chromium uses. Nothing here blames the person.
const WHY = {
  NAME_NOT_RESOLVED: ['We couldn\u2019t find that website', 'Check the address for typos, and make sure you\u2019re online.'],
  INTERNET_DISCONNECTED: ['You\u2019re offline', 'Check your internet connection, then try again.'],
  NETWORK_CHANGED: ['Your connection changed', 'Your network just changed. Try again in a moment.'],
  CONNECTION_TIMED_OUT: ['That site took too long to answer', 'It may be busy or your connection may be slow. Try again in a bit.'],
  TIMED_OUT: ['That site took too long to answer', 'It may be busy or your connection may be slow. Try again in a bit.'],
  CONNECTION_REFUSED: ['That site isn\u2019t letting us in', 'It may be down for now. Try again later.'],
  CONNECTION_RESET: ['The connection dropped', 'Something interrupted it on the way. Try again.'],
  CONNECTION_CLOSED: ['The connection dropped', 'Something interrupted it on the way. Try again.'],
  ADDRESS_UNREACHABLE: ['We can\u2019t reach that address', 'The site may be down, or your network may be blocking it.'],
  PROXY_CONNECTION_FAILED: ['We couldn\u2019t reach the proxy', 'Check your proxy or network settings.'],
  TUNNEL_CONNECTION_FAILED: ['We couldn\u2019t reach the proxy', 'Check your proxy or network settings.'],
  SSL_PROTOCOL_ERROR: ['We couldn\u2019t make a safe connection', 'This site\u2019s security setup isn\u2019t working right.'],
  CERT_DATE_INVALID: ['This site\u2019s security certificate has expired', 'Your computer\u2019s date might be wrong, or the site needs to renew it.'],
  CERT_AUTHORITY_INVALID: ['We can\u2019t confirm this site is the real one', 'To keep you safe, Comet won\u2019t open it.'],
  CERT_COMMON_NAME_INVALID: ['We can\u2019t confirm this site is the real one', 'To keep you safe, Comet won\u2019t open it.'],
  CERT_REVOKED: ['This site\u2019s security certificate was cancelled', 'To keep you safe, Comet won\u2019t open it.'],
  TOO_MANY_REDIRECTS: ['This page keeps sending you in circles', 'Clearing cookies for this site sometimes fixes it.'],
  BLOCKED_BY_CLIENT: ['Comet blocked this page', 'It looked like an ad or tracker.'],
  FILE_NOT_FOUND: ['We couldn\u2019t find that file', 'It may have been moved or deleted.'],
  ABORTED: ['Loading stopped', 'You can try again whenever you like.'],
  EMPTY_RESPONSE: ['The site didn\u2019t send anything back', 'Try again in a moment.'],
};
const code = (q.get('desc') || '').replace(/^ERR_/, '');
const w = WHY[code];
$('#ttl').textContent = w ? w[0] : 'We couldn\u2019t open this page';
$('#why').textContent = w ? w[1] : 'Something went wrong while loading it. Trying again often helps.';
$('#tech').textContent = code ? code.replace(/_/g, ' ').toLowerCase() : '';
$('#u').textContent = q.get('url') || '';
$('#retry').onclick = () => C.invoke('err:retry', q.get('url'));
if (q.get('http')) { $('#http').hidden = false; $('#hn').hidden = false; $('#http').onclick = () => C.invoke('err:http', q.get('http')); }
