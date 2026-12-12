'use strict';
const { contextBridge, ipcRenderer, webFrame } = require('electron');

if (location.protocol === 'comet:') {
  // Comet's own pages get a small API. Every call is checked again in the main process.
  contextBridge.exposeInMainWorld('comet', {
    platform: process.platform,
    invoke: (ch, ...args) => ipcRenderer.invoke('c:' + ch, ...args),
    on: (ev, cb) => { const h = (_e, d) => cb(d); ipcRenderer.on('e:' + ev, h); return () => ipcRenderer.removeListener('e:' + ev, h); },
  });
} else if (location.protocol === 'https:' || location.protocol === 'http:') {
  // Regular web pages: password-form detection and ad-blocker page cleanup live here. Nothing is exposed to the page itself.
  try {
    const inj = ipcRenderer.sendSync('adblock:inject');
    if (inj) {
      if (inj.styles) webFrame.insertCSS(inj.styles);
      for (const sc of inj.scripts || []) { try { webFrame.executeJavaScript(sc); } catch (_) { /* skip a bad rule */ } }
    }
  } catch (_) { /* blocker not ready */ }
  // Hide ad boxes by what the page really contains (class names, ids, links), including content added later.
  try {
    const seenC = new Set(); const seenI = new Set(); const seenH = new Set(); let timer = 0; let busy = false;
    const scan = async () => {
      timer = 0; if (busy || !document.documentElement) return; busy = true;
      try {
        const classes = []; const ids = []; const hrefs = [];
        let n = 0;
        for (const el of document.querySelectorAll('[class],[id],a[href]')) {
          if (++n > 12000) break;
          if (el.id && !seenI.has(el.id)) { seenI.add(el.id); ids.push(el.id); }
          if (el.classList) for (const c of el.classList) if (!seenC.has(c)) { seenC.add(c); classes.push(c); }
          if (el.tagName === 'A') { const h = el.getAttribute('href'); if (h && !seenH.has(h) && seenH.size < 3000) { seenH.add(h); hrefs.push(h); } }
        }
        if (classes.length || ids.length || hrefs.length) {
          const css = await ipcRenderer.invoke('adblock:dom', { classes, ids, hrefs });
          if (css) webFrame.insertCSS(css);
        }
      } catch (_) { /* never disturb the page */ } finally { busy = false; }
    };
    const later = () => { if (!timer) timer = setTimeout(scan, 400); };
    addEventListener('DOMContentLoaded', () => {
      scan();
      try { new MutationObserver(later).observe(document.documentElement, { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'id'] }); } catch (_) { /* ignore */ }
    });
  } catch (_) { /* ignore */ }
  let sent = '';
  const visible = (el) => !!(el && (el.offsetWidth || el.offsetHeight || el.getClientRects().length));
  const pwFields = (root) => [...root.querySelectorAll('input[type=password]')].filter((e) => visible(e) && e.value);
  const userFor = (pw) => {
    const scope = pw.form || document;
    const cands = [...scope.querySelectorAll('input[type=text],input[type=email],input[type=tel],input:not([type])')].filter((e) => visible(e) && e.value && !(e.compareDocumentPosition(pw) & Node.DOCUMENT_POSITION_PRECEDING));
    return cands.length ? cands[cands.length - 1].value : '';
  };
  const report = (root) => {
    const f = pwFields(root)[0];
    if (!f) return;
    const key = userFor(f) + '\u0000' + f.value;
    if (key === sent) return;
    sent = key;
    ipcRenderer.send('pw:submit', { user: userFor(f), pass: f.value });
  };
  addEventListener('submit', (e) => { try { report(e.target instanceof HTMLFormElement ? e.target : document); } catch (_) { /* ignore */ } }, true);
  addEventListener('keydown', (e) => { if (e.key === 'Enter' && e.target && e.target.type === 'password') { try { report(e.target.form || document); } catch (_) { /* ignore */ } } }, true);
  addEventListener('click', (e) => {
    const b = e.target && e.target.closest && e.target.closest('button,input[type=submit],[role=button]');
    if (b && e.isTrusted) { try { report(b.form || document); } catch (_) { /* ignore */ } }
  }, true);
  // Look for videos the page lists in its own tags (read-only; the page can't reach this).
  const scanVideos = () => {
    try {
      const out = new Set(); const add = (u) => { if (u && /^https?:/i.test(u)) out.add(u); };
      document.querySelectorAll('video,audio').forEach((v) => { add(v.currentSrc); add(v.src); });
      document.querySelectorAll('video source[src],audio source[src]').forEach((s) => add(s.src));
      document.querySelectorAll('meta[property="og:video"],meta[property="og:video:url"],meta[property="og:video:secure_url"]').forEach((m) => add(m.content));
      if (out.size) ipcRenderer.send('vid:dom', [...out].slice(0, 40));
    } catch (_) { /* ignore */ }
  };
  if (window === window.top) { addEventListener('DOMContentLoaded', () => setTimeout(scanVideos, 600)); addEventListener('load', () => setTimeout(scanVideos, 2500)); addEventListener('play', () => setTimeout(scanVideos, 300), true); }
  // Fill when the person clicks into a login field (never silently on page load).
  let filled = false;
  addEventListener('focusin', async (e) => {
    const el = e.target;
    if (filled || !e.isTrusted || !el || el.tagName !== 'INPUT') return;
    const isPw = el.type === 'password';
    const isUser = ['text', 'email', 'tel', ''].includes(el.type || '');
    if (!isPw && !isUser) return;
    const pw = isPw ? el : [...(el.form || document).querySelectorAll('input[type=password]')].find(visible);
    if (!pw) return;
    try {
      const cred = await ipcRenderer.invoke('pw:fill');
      if (!cred || filled) return;
      filled = true;
      const set = (inp, v) => {
        const d = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value');
        d.set.call(inp, v); inp.dispatchEvent(new Event('input', { bubbles: true })); inp.dispatchEvent(new Event('change', { bubbles: true }));
      };
      if (cred.user) {
        const u = [...(pw.form || document).querySelectorAll('input[type=text],input[type=email],input[type=tel],input:not([type])')].filter(visible).reverse().find((x) => x.compareDocumentPosition(pw) & Node.DOCUMENT_POSITION_FOLLOWING);
        if (u && !u.value) set(u, cred.user);
      }
      if (!pw.value) set(pw, cred.pass);
    } catch (_) { /* no saved login */ }
  }, true);
}
