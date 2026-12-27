'use strict';
// Address bar suggestions: matches from bookmarks and history, ranked, plus Google's own suggestions.

const bare = (u) => String(u).replace(/^[a-z]+:\/\//i, '').replace(/^www\./i, '');

// history: [{url,title,t}] newest first; bookmarks: [{url,title,t}]
function local(query, history, bookmarks, limit = 6, now = Date.now()) {
  const terms = String(query || '').toLowerCase().split(/\s+/).filter(Boolean);
  if (!terms.length) return [];
  const seen = new Map(); // url -> candidate
  const visits = new Map();
  for (const h of history || []) visits.set(h.url, (visits.get(h.url) || 0) + 1);
  const consider = (x, type) => {
    if (!/^https?:/i.test(x.url)) return;
    const url = bare(x.url).toLowerCase(); const title = String(x.title || '').toLowerCase();
    if (!terms.every((t) => url.includes(t) || title.includes(t))) return;
    let score = 0;
    const first = terms[0];
    if (url.startsWith(first)) score += 100; else if (url.split('/')[0].includes(first)) score += 55;
    if (title.split(/[\s\-–|:]+/).some((w) => w.startsWith(first))) score += 35;
    if (url.length < 40) score += 8; // shorter addresses are usually the home page of a site
    score += Math.min(visits.get(x.url) || 0, 10) * 3;
    const age = Math.max(0, now - (x.t || 0)) / 864e5; score += Math.max(0, 20 - age); // seen in the last 20 days
    if (type === 'bookmark') score += 18;
    const prev = seen.get(x.url);
    if (!prev || score > prev.score) seen.set(x.url, { url: x.url, title: x.title || x.url, type: prev && prev.type === 'bookmark' ? 'bookmark' : type, score });
  };
  for (const b of bookmarks || []) consider(b, 'bookmark');
  for (const h of (history || []).slice(0, 3000)) consider(h, 'history');
  return [...seen.values()].sort((a, b) => b.score - a.score).slice(0, limit).map(({ url, title, type }) => ({ url, title, type }));
}

// Google answers with ["query", ["suggestion", ...]]
function parseRemote(text) {
  try {
    const j = JSON.parse(text);
    return Array.isArray(j) && Array.isArray(j[1]) ? j[1].filter((s) => typeof s === 'string' && s.length < 120).slice(0, 6) : [];
  } catch (_) { return []; }
}

module.exports = { local, parseRemote };
