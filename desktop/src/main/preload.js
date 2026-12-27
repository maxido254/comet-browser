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
  // Sign-up and change-password forms have two or three password boxes: the NEW password is the one to keep.
  const pickPassword = (root) => {
    const all = pwFields(root); if (!all.length) return null;
    const fresh = all.find((e) => /new-password/i.test(e.autocomplete || ''));
    if (fresh) return { el: fresh, change: all.length > 1 };
    if (all.length >= 3) return { el: all[1], change: true };
    if (all.length === 2) return { el: all[0], change: all[0].value === all[1].value };
    return { el: all[0], change: false };
  };
  const userFor = (pw) => {
    const scope = pw.form || document;
    const cands = [...scope.querySelectorAll('input[type=text],input[type=email],input[type=tel],input:not([type])')].filter((e) => visible(e) && e.value && !(e.compareDocumentPosition(pw) & Node.DOCUMENT_POSITION_PRECEDING));
    return cands.length ? cands[cands.length - 1].value : '';
  };
  const report = (root) => {
    const pick = pickPassword(root);
    if (!pick) return;
    const f = pick.el;
    const key = userFor(f) + '\u0000' + f.value;
    if (key === sent) return;
    sent = key;
    ipcRenderer.send('pw:submit', { user: userFor(f), pass: f.value });
    // If a password box is still on the page a few seconds later, the sign-in did not work: do not offer to save.
    setTimeout(() => { try { if ([...document.querySelectorAll('input[type=password]')].some(visible)) { ipcRenderer.send('pw:stillform'); sent = ''; } } catch (_) { /* ignore */ } }, 3800);
  };
  // Only real "sign in"-style buttons count: not "show password", "forgot password", "cancel" and so on.
  const GO = /^(sign\s*in|log\s*in|login|signin|submit|continue|next|go|enter|register|sign\s*up|create|join|save|update|change|confirm|done|ok)\b/i;
  const NOT = /(show|hide|reveal|forgot|reset|cancel|back|eye|toggle|visib)/i;
  const isGo = (b) => {
    if (b.type === 'submit') return !NOT.test(b.getAttribute('aria-label') || '');
    const label = (b.value || b.textContent || b.getAttribute('aria-label') || '').trim();
    return !!label && !NOT.test(label + ' ' + (b.className || '')) && GO.test(label);
  };
  addEventListener('submit', (e) => { try { report(e.target instanceof HTMLFormElement ? e.target : document); } catch (_) { /* ignore */ } }, true);
  addEventListener('keydown', (e) => { if (e.key === 'Enter' && e.isTrusted && e.target && e.target.type === 'password') { try { report(e.target.form || document); } catch (_) { /* ignore */ } } }, true);
  addEventListener('click', (e) => {
    const b = e.target && e.target.closest && e.target.closest('button,input[type=submit],input[type=button],[role=button]');
    if (b && e.isTrusted && isGo(b)) { try { report(b.form || document); } catch (_) { /* ignore */ } }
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
  const done = new WeakSet(); let asking = false;
  const setVal = (inp, v) => {
    const d = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value');
    d.set.call(inp, v); inp.dispatchEvent(new Event('input', { bubbles: true })); inp.dispatchEvent(new Event('change', { bubbles: true }));
  };
  addEventListener('focusin', async (e) => {
    const el = e.target;
    if (asking || !e.isTrusted || !el || el.tagName !== 'INPUT') return;
    const isPw = el.type === 'password';
    const isUser = ['text', 'email', 'tel', ''].includes(el.type || '');
    if (!isPw && !isUser) return;
    const scope = el.form || document;
    const pw = isPw ? el : [...scope.querySelectorAll('input[type=password]')].find(visible);
    if (!pw || done.has(pw) || /new-password/i.test(pw.autocomplete || '')) return;
    asking = true;
    try {
      const r = el.getBoundingClientRect();
      const cred = await ipcRenderer.invoke('pw:fill', { rect: { x: r.left, y: r.top, h: r.height } });
      if (!cred) return;
      done.add(pw);
      if (cred.user) {
        const u = [...scope.querySelectorAll('input[type=text],input[type=email],input[type=tel],input:not([type])')].filter(visible).reverse().find((x) => x.compareDocumentPosition(pw) & Node.DOCUMENT_POSITION_FOLLOWING);
        if (u) setVal(u, cred.user);
      }
      setVal(pw, cred.pass);
    } catch (_) { /* no saved login */ } finally { asking = false; }
  }, true);
}
