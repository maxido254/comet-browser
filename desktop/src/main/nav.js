'use strict';
const ENGINES = {
  duckduckgo: { name: 'DuckDuckGo', url: 'https://duckduckgo.com/?q=%s' },
  google: { name: 'Google', url: 'https://www.google.com/search?q=%s' },
  brave: { name: 'Brave Search', url: 'https://search.brave.com/search?q=%s' },
  bing: { name: 'Bing', url: 'https://www.bing.com/search?q=%s' },
};
// Turns what the person typed into something to load. Returns {type:'url'|'magnet', url}.
function resolveInput(text, engine) {
  const t = String(text || '').trim();
  if (!t) return { type: 'url', url: 'comet://newtab' };
  if (/^magnet:\?/i.test(t)) return { type: 'magnet', url: t };
  if (/^comet:\/\/[a-z]+/i.test(t)) return { type: 'url', url: t };
  if (/^(https?|file):\/\//i.test(t)) return { type: 'url', url: t };
  if (/^about:blank$/i.test(t)) return { type: 'url', url: t };
  if (!/\s/.test(t)) {
    if (/^(localhost|(\d{1,3}\.){3}\d{1,3})(:\d+)?([/?#].*)?$/i.test(t)) return { type: 'url', url: 'http://' + t };
    if (/^([a-z0-9-]+\.)+[a-z]{2,}(:\d+)?([/?#].*)?$/i.test(t)) return { type: 'url', url: 'https://' + t };
  }
  const e = ENGINES[engine] || ENGINES.duckduckgo;
  return { type: 'url', url: e.url.replace('%s', encodeURIComponent(t)) };
}
function originOf(url) { try { const u = new URL(url); return (u.protocol === 'http:' || u.protocol === 'https:') ? u.origin : ''; } catch (_) { return ''; } }
function displayUrl(url) { return /^comet:\/\/(newtab|torwait)\/?$/.test(url) ? '' : url; }
module.exports = { resolveInput, originOf, displayUrl, ENGINES };
