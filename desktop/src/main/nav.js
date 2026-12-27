'use strict';
// Comet searches with Google and nothing else, so there is one address template.
const SEARCH_URL = 'https://www.google.com/search?q=%s';
const SUGGEST_URL = 'https://suggestqueries.google.com/complete/search?client=firefox&q=%s';
const ENGINES = { google: { name: 'Google', url: SEARCH_URL } };

const searchUrl = (text) => SEARCH_URL.replace('%s', encodeURIComponent(String(text)));

// Words that look like a web address: "github.com", "localhost:3000", "192.168.0.1/admin", "[::1]:8080".
const HOSTLIKE = /^(localhost|(\d{1,3}\.){3}\d{1,3}|\[[0-9a-f:]+\])(:\d+)?([/?#].*)?$/i;
const DOMAINLIKE = /^([a-z0-9-]+\.)+[a-z]{2,}(:\d+)?([/?#].*)?$/i;
const SCRIPTY = /^(javascript|vbscript|data|blob|filesystem|intent|chrome|devtools):/i;

// Turns what the person typed into something to load. Returns {type:'url'|'magnet', url}.
// The second argument is kept so older callers keep working; it is ignored.
function resolveInput(text) {
  const t = String(text || '').trim();
  if (!t) return { type: 'url', url: 'comet://newtab' };
  if (/^magnet:\?/i.test(t)) return { type: 'magnet', url: t };
  if (/^comet:\/\/[a-z]+/i.test(t)) return { type: 'url', url: t };
  if (/^view-source:https?:\/\//i.test(t)) return { type: 'url', url: t };
  if (/^(https?|file):\/\//i.test(t)) return { type: 'url', url: t };
  if (/^about:blank$/i.test(t)) return { type: 'url', url: t };
  if (!SCRIPTY.test(t) && !/\s/.test(t)) {
    if (HOSTLIKE.test(t)) return { type: 'url', url: 'http://' + t };
    if (DOMAINLIKE.test(t)) return { type: 'url', url: 'https://' + t };
  }
  return { type: 'url', url: searchUrl(t) };
}
function originOf(url) { try { const u = new URL(url); return (u.protocol === 'http:' || u.protocol === 'https:') ? u.origin : ''; } catch (_) { return ''; } }
function displayUrl(url) { return /^comet:\/\/(newtab|torwait)\/?$/.test(url) ? '' : url; }
module.exports = { resolveInput, originOf, displayUrl, searchUrl, ENGINES, SEARCH_URL, SUGGEST_URL };
