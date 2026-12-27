'use strict';
const {
  app, BrowserWindow, WebContentsView, Menu, session, protocol, ipcMain, dialog, shell, safeStorage, net, clipboard, screen, webContents, nativeImage, Notification, nativeTheme,
} = require('electron');
const path = require('path');
const fs = require('fs');
const os = require('os');
const { pathToFileURL } = require('url');

const SMOKE = process.argv.includes('--smoke');
// A web app runs as its own program with its own data folder, so it never shares a window, a lock or a crash with the browser.
const APP_ID = require('./webapps').appIdArg(process.argv);
const BASE_DATA = app.getPath('userData');
if (APP_ID && !SMOKE) {
  const own = path.join(BASE_DATA, 'AppRuns', APP_ID);
  fs.mkdirSync(own, { recursive: true });
  // start from the browser's current settings and ad-blocking lists
  for (const n of ['settings.json', 'adhosts.txt']) {
    try { const src = path.join(BASE_DATA, n); const dst = path.join(own, n); if (fs.existsSync(src) && (!fs.existsSync(dst) || fs.statSync(src).mtimeMs > fs.statSync(dst).mtimeMs)) fs.cpSync(src, dst, { recursive: true, force: true }); } catch (_) { /* optional */ }
  }
  app.setPath('userData', own);
}
const spawnSelf = (args) => {
  const a = app.isPackaged ? args : [path.join(__dirname, '..', '..'), ...args];
  try { require('child_process').spawn(process.execPath, a, { detached: true, stdio: 'ignore', windowsHide: false }).unref(); return true; } catch (_) { return false; }
};
const urlArg = (argv) => (argv || []).slice(1).find((x) => /^https?:\/\//i.test(x)) || '';
const VERSION = require('../../package.json').cometVersion || app.getVersion();
const UI = path.join(__dirname, '..', 'ui');
const PRELOAD = path.join(__dirname, 'preload.js');
const PAGES = new Set(['newtab', 'downloads', 'torrents', 'passwords', 'bookmarks', 'history', 'settings', 'about', 'torwait', 'error']);
const CHROME_UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36';

protocol.registerSchemesAsPrivileged([{ scheme: 'comet', privileges: { standard: true, secure: true, supportFetchAPI: true, corsEnabled: true, stream: true } }]);

if (!SMOKE && !app.requestSingleInstanceLock()) { app.quit(); }

const { JsonStore } = require('./store');
const { Profiles } = require('./profiles');
const { Aria } = require('./aria');
const { Tor } = require('./tor');
const { Hls } = require('./hls');
const { Adblock } = require('./adblock');
const yt = require('./ytblock');
const { Hooks, siteOf } = require('./hooks');
const { resolveInput, originOf, displayUrl, SUGGEST_URL } = require('./nav');
const shortcuts = require('./shortcuts');
const bookmarks = require('./bookmarks');
const csv = require('./csv');
const perms = require('./perms');
const suggest = require('./suggest');
const ft = require('./filetypes');
const webapps = require('./webapps');

const ACCENTS = { space: '#C18FFF', amber: '#E6A0FF', violet: '#9B7BFF', mint: '#7F8CFF', rose: '#FF8AD0' };
const TAB_H = 40; const TOOL_H = 46; const INFO_H = 44; const BAR_H = 34; const FIND_H = 42; const SIDE_W = 260; const VID_H = 150;
let appsStore; let profiles; let settings; let aria; let tor; let hooks; let hls; let adblock;
const ctxs = new Map(); // window id -> ctx
const owners = new Map(); // webContents id -> { ctx, role, tab }
let tabSeq = 1;

const resBin = () => (app.isPackaged ? path.join(process.resourcesPath, 'bin') : path.join(__dirname, '..', '..', 'resources', 'bin'));
const trackersFile = () => (app.isPackaged ? path.join(process.resourcesPath, 'trackers.txt') : path.join(__dirname, '..', '..', 'resources', 'trackers.txt'));
const getSettings = () => settings.data;
const shieldHost = (u) => { try { const x = new URL(u); return /^https?:$/.test(x.protocol) ? x.hostname.replace(/^www\./, '') : ''; } catch (_) { return ''; } };
const shieldOn = (u) => !!settings.get('adblock') && !(settings.get('shieldOff') || []).includes(shieldHost(u));

async function askDuplicate({ name, sameUrl }) {
  const w = BrowserWindow.getFocusedWindow() || BrowserWindow.getAllWindows()[0];
  const r = await dialog.showMessageBox(w, {
    type: 'question', buttons: ['Download it again', 'Open the file I have', 'Cancel'], defaultId: 0, cancelId: 2,
    title: 'Already downloaded', message: sameUrl ? 'You\u2019ve already downloaded this.' : 'A file with this name is already in your folder.',
    detail: name + '\n\nIf you download it again, the new copy gets a number added to its name so nothing is replaced.',
  });
  return ['again', 'open', 'cancel'][r.response] || 'cancel';
}
const afterAdd = (gid) => {
  if (gid && String(gid).startsWith('dup:')) { shell.openPath(String(gid).slice(4)); return; }
  if (gid) {
    broadcast('toast', 'Download started'); announceDownload();
    try { const it = allItems().find((i) => i.gid === gid); new Notification({ title: 'Download started', body: it ? it.name : 'Comet is downloading a file', silent: true }).show(); } catch (_) { /* optional */ }
  }
};
function uniquePath(dir, name) {
  fs.mkdirSync(dir, { recursive: true });
  const ext = path.extname(name); const base = name.slice(0, name.length - ext.length);
  let p = path.join(dir, name); let i = 1;
  while (fs.existsSync(p)) p = path.join(dir, `${base} (${i++})${ext}`);
  return p;
}

// ---------- sessions ----------
function serveComet(ses) {
  ses.protocol.handle('comet', (req) => {
    const u = new URL(req.url);
    let file = null;
    if (u.hostname === 'static') file = path.join(UI, 'static', decodeURIComponent(u.pathname));
    else if (u.hostname === 'ui') file = path.join(UI, decodeURIComponent(u.pathname).replace(/^\/+/, '').replace(/[^a-z]/gi, '') + '.html');
    else if (u.hostname === 'wallpaper') {
      const f = settings.get('wallpaperFile');
      if (!f || !fs.existsSync(f) || !/\.(mp4|webm|m4v|ogv|gif|png|jpe?g|webp)$/i.test(f)) return new Response('Not found', { status: 404 });
      return net.fetch(pathToFileURL(f).toString(), { headers: req.headers });
    } else if (PAGES.has(u.hostname)) file = path.join(UI, 'pages', u.hostname + '.html');
    if (!file || !path.resolve(file).startsWith(path.resolve(UI) + path.sep) || !fs.existsSync(file)) return new Response('Not found', { status: 404 });
    return net.fetch(pathToFileURL(file).toString());
  });
}

const permAsking = new Map();
// The window a page lives in. A profile's windows share one session, so look the page up rather than trusting the session.
const ctxOfWc = (wc, ses) => { const o = wc && owners.get(wc.id); return (o && o.ctx) || ses.__cometCtx; };
function sitePermsOf(ctx) {
  const lib = libOf(ctx);
  if (lib) { if (!lib.data.sitePerms) lib.data.sitePerms = {}; return lib.data.sitePerms; }
  return ctx.sitePerms || (ctx.sitePerms = {}); // private windows remember only until the window closes
}
function savePerms(ctx) { const lib = libOf(ctx); if (lib) lib.save(); }
// One question at a time per site, even if the page asks twice (camera and microphone arrive as two requests).
function askPermission(ctx, origin, names) {
  const key = ctx.id + '|' + origin + '|' + names.join(',');
  if (permAsking.has(key)) return permAsking.get(key);
  const job = (async () => {
    if (!ctx.win || ctx.win.isDestroyed()) return false;
    const r = await dialog.showMessageBox(ctx.win, { type: 'question', buttons: ['Allow', 'Block', 'Not now'], defaultId: 2, cancelId: 2,
      message: `${new URL(origin).host} wants to ${perms.question(names)}.`,
      detail: ctx.kind === 'normal' ? 'Comet will remember your answer for this site. You can change it any time from the lock icon next to the address.' : 'Comet will remember your answer until you close this window.' });
    if (r.response === 2) return false;
    for (const n of names) perms.set(sitePermsOf(ctx), origin, n, r.response === 0 ? 'allow' : 'block');
    savePerms(ctx);
    return r.response === 0;
  })().finally(() => permAsking.delete(key));
  permAsking.set(key, job);
  return job;
}
const preparedSessions = new WeakSet();
const seenSessions = new Set();
function setupSession(ses, ctx) {
  // Windows of one profile share a session: set it up once, but keep pointing its prompts at the newest window.
  if (preparedSessions.has(ses)) { ses.__cometCtx = ctx; return; }
  preparedSessions.add(ses); ses.__cometCtx = ctx; if (ctx.kind === 'normal') seenSessions.add(ses);
  serveComet(ses);
  hooks.attach(ses);
  const ua = ses.__cometCtx.kind === 'tor' ? CHROME_UA : ses.getUserAgent().replace(/ Electron\/\S+/, '').replace(/ comet-browser\/\S+/i, '').replace(/ Comet\/\S+/i, '');
  ses.setUserAgent(ua);
  // Sites may use the camera, microphone, location, notifications and clipboard only after you say yes.
  // The answer is remembered for that site (see perms.js) and can be changed from the lock icon.
  ses.setPermissionCheckHandler((wc, perm, requestingOrigin, details) => {
    if (perms.ALWAYS.has(perm)) return true;
    const names = perms.namesFor(perm, details); const ctx = ctxOfWc(wc, ses);
    if (!names || !ctx || ctx.kind === 'tor') return false;
    return perms.decide(sitePermsOf(ctx), originOf((details && details.requestingUrl) || requestingOrigin || ''), names) === 'allow';
  });
  ses.setPermissionRequestHandler((wc, perm, cb, details) => {
    if (perms.ALWAYS.has(perm)) return cb(true);
    const names = perms.namesFor(perm, details); const ctx = ctxOfWc(wc, ses);
    if (!names || !ctx || ctx.kind === 'tor') return cb(false);
    const origin = originOf((details && details.requestingUrl) || (wc && wc.getURL()) || '');
    if (!origin) return cb(false);
    const known = perms.decide(sitePermsOf(ctx), origin, names);
    if (known !== 'ask') return cb(known === 'allow');
    askPermission(ctx, origin, names).then(cb, () => cb(false));
  });
  ses.on('will-download', (e, item, wc) => {
    const url = item.getURL();
    const nativeSave = () => {
      const name = ft.resolveName({ suggested: item.getFilename(), url, mime: item.getMimeType(), disposition: item.getContentDisposition() });
      item.setSavePath(uniquePath(settings.get('folder'), name));
    };
    if (ses.__cometCtx.kind === 'tor' || !aria.available() || !/^https?:/i.test(url)) return nativeSave();
    // Read everything from the item now: once the download is cancelled the object cannot be used any more.
    const info = { suggested: item.getFilename(), mime: item.getMimeType(), disposition: item.getContentDisposition(), referer: wc && wc.getURL && /^https?:/.test(wc.getURL()) ? wc.getURL() : '' };
    e.preventDefault();
    (async () => {
      const cookies = await ses.cookies.get({ url }).catch(() => []);
      const gid = await aria.addUrl({
        url, referer: info.referer, cookies, userAgent: ses.getUserAgent(),
        suggested: info.suggested, mime: info.mime, disposition: info.disposition, ask: askDuplicate,
      });
      return gid;
    })().then(afterAdd).catch((err) => dialog.showErrorBox('We couldn\u2019t start that download', err.message));
  });
}

// ---------- window / tab management ----------
const APP_H = 40;
const iconCache = new Map();
function appIconUrl(a) {
  if (!a.icon) return '';
  try { if (!iconCache.has(a.icon)) iconCache.set(a.icon, 'data:image/png;base64,' + fs.readFileSync(a.icon).toString('base64')); return iconCache.get(a.icon); } catch (_) { return ''; }
}
const barOn = (ctx) => ctx.kind === 'normal' && !ctx.app && !!settings.get('bookmarksBar');
function topHeight(ctx) { if (ctx.app) return APP_H; return TAB_H + TOOL_H + (barOn(ctx) ? BAR_H : 0) + (ctx.infobar ? INFO_H : 0) + (ctx.findOpen ? FIND_H : 0); }
function layout(ctx) {
  if (!ctx.win || ctx.win.isDestroyed()) return;
  const [w, h] = ctx.win.getContentSize();
  // A page that went full screen (a video, a game) gets the whole window and everything of Comet's steps aside.
  const full = !!(ctx.htmlFull && ctx.active === ctx.htmlFull);
  const top = full ? 0 : topHeight(ctx);
  if (ctx.topbar) {
    ctx.topbar.setVisible(!full);
    // The suggestion list drops down over the page, so the toolbar view grows while it is open.
    const grow = ctx.sugH ? TAB_H + TOOL_H + ctx.sugH : 0;
    ctx.topbar.setBounds({ x: 0, y: 0, width: w, height: Math.max(top, grow) });
  }
  const left = !full && ctx.sidebarOpen ? SIDE_W : 0;
  const bottom = !full && ctx.videosOpen ? VID_H : 0;
  if (ctx.sidebar) { ctx.sidebar.setVisible(!full && !!ctx.sidebarOpen); ctx.sidebar.setBounds({ x: 0, y: top, width: SIDE_W, height: Math.max(0, h - top - bottom) }); }
  if (ctx.dlpopOn) dlpopLayout(ctx);
  if (ctx.videos) { ctx.videos.setVisible(!full && !!ctx.videosOpen); ctx.videos.setBounds({ x: left, y: Math.max(top, h - bottom), width: Math.max(0, w - left), height: bottom }); }
  for (const t of ctx.tabs) {
    if (t === ctx.active) t.view.setBounds({ x: left, y: top, width: Math.max(0, w - left), height: Math.max(0, h - top - bottom) });
    else t.view.setBounds({ x: 0, y: 0, width: 0, height: 0 });
  }
}

function uiView(ctx, name) {
  const view = new WebContentsView({ webPreferences: { preload: PRELOAD, sandbox: true, contextIsolation: true, nodeIntegration: false } });
  owners.set(view.webContents.id, { ctx, role: 'ui' });
  view.setBackgroundColor('#0C0711');
  view.webContents.loadURL('comet://ui/' + name);
  return view;
}

function profileInfo(ctx) {
  if (ctx.kind === 'tor') return { id: 'tor', name: 'Tor', color: '#B79CFF' };
  if (ctx.kind === 'private') return { id: 'private', name: 'Private', color: '#B79CFF' };
  const p = profiles.get(ctx.profileId); return p ? { id: p.id, name: p.name, color: p.color } : { id: '?', name: 'Me', color: '#C18FFF' };
}
function libOf(ctx) { return ctx.kind === 'normal' ? profiles.data(ctx.profileId).lib : null; }
function vaultOf(ctx) { return ctx.kind === 'normal' ? profiles.data(ctx.profileId).vault : null; }

// ---- saved tabs ----
// Every normal window writes down its tabs (a moment after each change, and again on quit), so the next start
// can open them again. All windows are kept, not just the last one touched.
let sessionRestored = false;
const MAX_RESTORE = 40;
const sessionUrl = (t) => {
  let u = t.pendingUrl || t.url || '';
  const m = /^comet:\/\/error\?.*[?&]url=([^&]+)/.exec(u); // a page that failed to load: remember the address, not the error page
  if (m) { try { u = decodeURIComponent(m[1]); } catch (_) { /* keep as is */ } }
  return u;
};
function sessionOf(ctx) {
  const tabs = []; let active = 0;
  for (const t of ctx.tabs) {
    const u = sessionUrl(t);
    if (!/^(https?:|comet:)/i.test(u) || /^comet:\/\/(torwait|error)/i.test(u)) continue;
    if (t === ctx.active) active = tabs.length;
    tabs.push({ url: u, title: String(t.title || '').slice(0, 200), pinned: !!t.pinned });
  }
  return { profileId: ctx.profileId, active, tabs };
}
function persistSessions(flushNow) {
  const list = [...ctxs.values()].filter((c) => c.kind === 'normal' && !c.app && !c.closing).map(sessionOf).filter((x) => x.tabs.length);
  if (!list.length) return; // nothing open: keep the last good copy
  settings.set('sessions', list);
  if (flushNow) settings.flush();
}
function saveSession(ctx) {
  if (ctx.kind !== 'normal' || ctx.app || ctx.closing || !ctx.tabs.length) return;
  clearTimeout(ctx.sesT);
  ctx.sesT = setTimeout(() => { if (!ctx.closing && ctx.win && !ctx.win.isDestroyed()) persistSessions(false); }, 700);
}
// The windows to bring back, oldest format included.
function savedSessions() {
  let list = settings.get('sessions');
  if (!Array.isArray(list)) {
    const old = settings.get('session'); // earlier versions saved one window as { urls, active }
    list = old && Array.isArray(old.urls) ? [{ profileId: old.profileId, active: old.active | 0, tabs: old.urls.map((u) => ({ url: u, title: '', pinned: false })) }] : [];
  }
  return list.filter((x) => x && Array.isArray(x.tabs) && x.tabs.length && profiles.get(x.profileId)).slice(0, 5);
}
function pushState(ctx) {
  if (!ctx.win || ctx.win.isDestroyed() || !ctx.topbar) return;
  saveSession(ctx);
  const a = ctx.active; const lib = libOf(ctx);
  const url = a ? a.url : '';
  const state = {
    kind: ctx.kind, platform: process.platform, profile: profileInfo(ctx),
    tabs: ctx.tabs.map((t) => ({ id: t.id, title: t.title || 'New tab', url: displayUrl(t.url), loading: t.loading, favicon: t.favicon, active: t === ctx.active, pinned: !!t.pinned, audible: !!t.audible, muted: !!t.muted, asleep: !!t.discarded })),
    url: displayUrl(url), secure: /^https:/.test(url), internal: /^comet:/.test(url),
    loading: !!(a && a.loading), canBack: !!(a && a.view.webContents.navigationHistory.canGoBack()), canFwd: !!(a && a.view.webContents.navigationHistory.canGoForward()),
    bookmarked: !!(lib && /^https?:/.test(url) && lib.get('bookmarks').some((b) => b.url === url)),
    canBookmark: !!lib, sidebarOpen: !!ctx.sidebarOpen, videoCount: a ? a.videos.length : 0, blocked: a ? a.blocked : 0, shield: !!settings.get('adblock'), infobar: ctx.infobar,
    appIcon: ctx.app ? appIconUrl(ctx.app) : '', appName: ctx.app ? ctx.app.name : '',
    canInstall: ctx.kind === 'normal' && !ctx.app && /^https?:/.test(url) && !installedFor(url),
    version: VERSION, zoom: a ? zoomPercent(ctx, a) : 100, bar: barOn(ctx), home: !!settings.get('homeButton'),
    find: ctx.findOpen ? { ...ctx.findResult } : null, closedTabs: (ctx.closed || []).length,
  };
  ctx.topbar.webContents.send('e:state', state);
  if (ctx.videos) ctx.videos.webContents.send('e:videos', a ? a.videos : []);
}

function addHistory(ctx, tab) {
  const lib = libOf(ctx);
  if (!lib || !/^https?:/.test(tab.url)) return;
  const h = lib.get('history');
  const last = h[0];
  if (last && last.url === tab.url) { last.title = tab.title || last.title; last.t = Date.now(); }
  else { h.unshift({ url: tab.url, title: tab.title || tab.url, t: Date.now() }); if (h.length > 3000) h.length = 3000; }
  lib.set('history', h);
}

function newTab(ctx, input, activate = true, lazy = false, opts = null) {
  const wc = new WebContentsView({ webPreferences: { preload: PRELOAD, sandbox: true, contextIsolation: true, nodeIntegration: false, session: ctx.ses, spellcheck: true } });
  const tab = { id: tabSeq++, view: wc, title: '', url: '', favicon: '', loading: false, videos: [], blocked: 0, pinned: !!(opts && opts.pinned), lastActive: Date.now() };
  const w = wc.webContents;
  owners.set(w.id, { ctx, role: 'tab', tab });
  wc.setBackgroundColor('#0C0711');
  // WebRTC must not reveal the real local/VPN-bypassing address.
  w.setWebRTCIPHandlingPolicy(ctx.kind === 'tor' ? 'disable_non_proxied_udp' : 'default_public_interface_only');
  if (opts && Number.isInteger(opts.index)) ctx.tabs.splice(Math.max(0, Math.min(opts.index, ctx.tabs.length)), 0, tab); else ctx.tabs.push(tab);
  ctx.win.contentView.addChildView(wc);
  const upd = () => pushState(ctx);
  w.on('page-title-updated', (_e, t) => { if (tab.discarded) return; tab.title = t; upd(); });
  w.on('page-favicon-updated', (_e, f) => { tab.favicon = f[0] || ''; upd(); });
  w.on('did-start-loading', () => { tab.loading = true; upd(); });
  w.on('did-stop-loading', () => { tab.loading = false; if (tab.discarded) return upd(); tab.url = w.getURL(); if (!tab.title) tab.title = tab.url; upd(); if (tab.pwPending) { clearTimeout(tab.pwTimer); tab.pwTimer = setTimeout(() => offerSave(ctx, tab), 1300); } });
  w.on('did-navigate', (_e, url) => { if (tab.discarded) return; tab.url = url; tab.videos = []; tab.hlsSeen = new Set(); tab.blocked = 0; applyZoom(ctx, tab); setTimeout(() => addHistory(ctx, tab), 800); upd(); });
  w.on('did-start-navigation', (e) => { if (e.isMainFrame && !e.isSameDocument) tab.navUrl = e.url; });
  w.on('did-navigate-in-page', (_e, url) => { if (tab.discarded) return; tab.url = url; upd(); });
  w.on('audio-state-changed', (e) => { tab.audible = !!e.audible; upd(); });
  w.on('zoom-changed', (_e, dir) => zoom(ctx, dir === 'in' ? 1 : -1));
  w.on('found-in-page', (_e, r) => { if (ctx.active === tab) { ctx.findResult = { active: r.activeMatchOrdinal, total: r.matches }; pushState(ctx); } });
  w.on('enter-html-full-screen', () => { ctx.htmlFull = tab; layout(ctx); });
  w.on('leave-html-full-screen', () => { if (ctx.htmlFull === tab) ctx.htmlFull = null; layout(ctx); });
  w.on('did-fail-load', (_e, code, desc, url, isMain) => {
    if (!isMain || code === -3 || /^comet:/.test(url)) return;
    const up = tab.upgraded && tab.upgraded.up === url ? tab.upgraded.orig : '';
    w.loadURL(`comet://error?code=${code}&desc=${encodeURIComponent(desc)}&url=${encodeURIComponent(url)}` + (up ? `&http=${encodeURIComponent(up)}` : ''));
  });
  w.on('render-process-gone', (_e, d) => {
    // Reload a crashed or killed page once; if it keeps crashing, leave it showing the crash note instead of looping.
    const now = Date.now();
    if (d && d.reason !== 'clean-exit' && !(tab.lastCrash && now - tab.lastCrash < 15000)) { tab.lastCrash = now; try { w.reload(); return; } catch (_) { /* fall through */ } }
    tab.title = 'Page crashed'; upd();
  });
  // Ad redirects and pop-ups: stay on the page when it tries to send you to an ad address, and only allow a new window right after a click or key press.
  tab.lastInput = 0;
  w.on('before-input-event', (e, input) => { if (input.type === 'mouseDown' || input.type === 'keyDown') { tab.lastInput = Date.now(); hideDlPop(ctx); } });
  const adNav = (url) => {
    if (!shieldOn(tab.url) || !adblock.ready || !/^https?:/i.test(url)) return false;
    const src = tab.url || undefined;
    if (adblock.match(url, src, 'main_frame') || adblock.match(url, src, 'sub_frame')) { tab.blocked++; pushState(ctx); return true; }
    return false;
  };
  w.on('will-redirect', (e, url, inPlace, isMain) => { if (isMain && adNav(url)) e.preventDefault(); });
  w.on('will-navigate', (e, url) => { if (adNav(url)) { e.preventDefault(); return; } if (/^magnet:/i.test(url)) { e.preventDefault(); offerMagnet(ctx, url); } else if (/^(mailto|tel):/i.test(url)) { e.preventDefault(); if (Date.now() - tab.lastInput < 2500) shell.openExternal(url).catch(() => {}); } else if (!/^(https?|comet|file|about|blob|data|view-source):/i.test(url)) e.preventDefault(); });
  w.setWindowOpenHandler(({ url, disposition }) => {
    if (/^magnet:/i.test(url)) { offerMagnet(ctx, url); return { action: 'deny' }; }
    if (shieldOn(tab.url) && /^https?:/i.test(url) && (Date.now() - tab.lastInput > 2500 || adNav(url))) { tab.blocked++; pushState(ctx); return { action: 'deny' }; }
    // An installed app keeps sign-in pop-ups ("Continue with Google") as real pop-up windows.
    if (ctx.app && /^https?:/i.test(url)) return { action: 'allow', overrideBrowserWindowOptions: { autoHideMenuBar: true, parent: ctx.win, width: 520, height: 720 } };
    // middle-click and Ctrl+click open quietly in the background, like other browsers
    if (/^(https?|comet):/i.test(url)) newTab(ctx, url, disposition !== 'background-tab');
    return { action: 'deny' };
  });
  w.on('context-menu', (_e, p) => contextMenu(ctx, tab, p));
  w.on('before-input-event', (e, input) => {
    if (input.type === 'keyDown' && input.key === 'Escape') { if (ctx.findOpen && ctx.active === tab) { closeFind(ctx); e.preventDefault(); return; } if (tab.loading) w.stop(); }
    const act = shortcuts.match(input, process.platform);
    if (act && runAction(ctx, act)) e.preventDefault();
  });
  w.on('destroyed', () => { owners.delete(w.id); clearTimeout(tab.pwTimer); });
  if (activate) activateTab(ctx, tab);
  const r = resolveInput(input || 'comet://newtab');
  if (lazy && !activate) { tab.lazyUrl = r.url; tab.url = r.url; tab.title = (opts && opts.title) || ''; if (!tab.title) { try { tab.title = new URL(r.url).hostname; } catch (_) { /* keep empty */ } } } // restored tab: loads when first opened, so many tabs do not all start at once
  else if (ctx.kind === 'tor' && !ctx.torReady) tab.pendingUrl = r.url, w.loadURL('comet://torwait');
  else w.loadURL(r.url).catch(() => {});
  return tab;
}

function activateTab(ctx, tab) {
  if (ctx.active && ctx.active !== tab && ctx.findOpen) closeFind(ctx);
  if (ctx.infobar && ctx.infobar.tabId !== tab.id) ctx.infobar = null; // a prompt belongs to the page that raised it
  if (ctx.htmlFull && ctx.htmlFull !== tab) { try { ctx.htmlFull.view.webContents.executeJavaScript('document.fullscreenElement && document.exitFullscreen()'); } catch (_) { /* gone */ } ctx.htmlFull = null; }
  ctx.active = tab; tab.lastActive = Date.now();
  if (tab.lazyUrl) { const u = tab.lazyUrl; tab.lazyUrl = ''; tab.discarded = false; tab.view.webContents.loadURL(u).catch(() => {}); }
  ctx.win.contentView.addChildView(tab.view); // brings it to the front
  if (ctx.videos) ctx.win.contentView.addChildView(ctx.videos);
  if (ctx.sidebar) ctx.win.contentView.addChildView(ctx.sidebar);
  if (ctx.topbar) ctx.win.contentView.addChildView(ctx.topbar);
  layout(ctx); pushState(ctx);
  if (!/^comet:/.test(tab.url) && tab.url) tab.view.webContents.focus();
}

function closeTab(ctx, id) {
  const i = ctx.tabs.findIndex((t) => t.id === id); if (i < 0) return;
  const [tab] = ctx.tabs.splice(i, 1);
  const u = sessionUrl(tab);
  if (/^(https?:|comet:)/i.test(u) && !/^comet:\/\/(torwait|error)/i.test(u)) { (ctx.closed = ctx.closed || []).push({ url: u, title: tab.title, pinned: !!tab.pinned, index: i }); if (ctx.closed.length > 25) ctx.closed.shift(); }
  if (ctx.htmlFull === tab) ctx.htmlFull = null;
  clearTimeout(tab.pwTimer);
  ctx.win.contentView.removeChildView(tab.view);
  try { tab.view.webContents.close(); } catch (_) { /* gone */ }
  if (!ctx.tabs.length) {
    // Closing the very last tab of the last window means "I am done": do not bring it back next time.
    if (ctx.kind === 'normal' && !ctx.app && ![...ctxs.values()].some((c) => c !== ctx && c.kind === 'normal' && !c.app && !c.closing)) { ctx.closing = true; settings.set('sessions', []); }
    return ctx.win.close();
  }
  if (ctx.active === tab) activateTab(ctx, ctx.tabs[Math.min(i, ctx.tabs.length - 1)]);
  else pushState(ctx);
}
function reopenTab(ctx) {
  const c = (ctx.closed || []).pop(); if (!c) return false;
  const t = newTab(ctx, c.url, true, false, { pinned: c.pinned });
  if (c.pinned) movePinned(ctx, t);
  return true;
}
// pinned tabs always sit together at the left
function movePinned(ctx, tab) {
  const i = ctx.tabs.indexOf(tab); if (i < 0) return;
  ctx.tabs.splice(i, 1);
  const pinnedCount = ctx.tabs.filter((t) => t.pinned).length;
  ctx.tabs.splice(tab.pinned ? pinnedCount : pinnedCount, 0, tab);
  pushState(ctx);
}
function moveTab(ctx, id, to) {
  const from = ctx.tabs.findIndex((t) => t.id === id); if (from < 0 || !Number.isInteger(to)) return;
  const tab = ctx.tabs[from]; const pinnedCount = ctx.tabs.filter((t) => t.pinned).length;
  ctx.tabs.splice(from, 1);
  let at = Math.max(0, Math.min(to, ctx.tabs.length));
  at = tab.pinned ? Math.min(at, pinnedCount - 1) : Math.max(at, pinnedCount); // stay on your own side of the pin line
  ctx.tabs.splice(Math.max(0, at), 0, tab);
  pushState(ctx);
}
function duplicateTab(ctx, tab) { const u = sessionUrl(tab); if (u) newTab(ctx, u, true, false, { index: ctx.tabs.indexOf(tab) + 1 }); }
// Tabs you have not looked at for a while give their memory back. They load again when you open them.
function discardTab(ctx, tab) {
  if (tab === ctx.active || tab.discarded) return false;
  const w = tab.view.webContents; const u = tab.url;
  if (!/^https?:/i.test(u) || tab.loading || w.isCurrentlyAudible() || w.isDestroyed()) return false;
  tab.discarded = true; tab.lazyUrl = u; tab.videos = [];
  w.loadURL('about:blank').catch(() => {});
  return true;
}
function discardIdleTabs() {
  if (!settings.get('memorySaver')) return;
  const idle = Math.max(5, Number(settings.get('memorySaverMinutes')) || 30) * 60000; const now = Date.now();
  for (const ctx of ctxs.values()) {
    if (ctx.app) continue;
    for (const t of ctx.tabs) if (t !== ctx.active && now - t.lastActive > idle) { if (discardTab(ctx, t)) pushState(ctx); }
  }
}

function toggleSidebar(ctx, on) {
  if (ctx.kind !== 'normal' || ctx.app) return;
  ctx.sidebarOpen = on === undefined ? !ctx.sidebarOpen : on;
  if (ctx.sidebarOpen && !ctx.sidebar) { ctx.sidebar = uiView(ctx, 'sidebar'); ctx.win.contentView.addChildView(ctx.sidebar); }
  if (ctx.sidebar) ctx.sidebar.setVisible(ctx.sidebarOpen);
  layout(ctx); pushState(ctx);
}
function dlpopLayout(ctx, hgt) {
  if (!ctx.dlpop || !ctx.win || ctx.win.isDestroyed()) return;
  const [w] = ctx.win.getContentSize(); const W = 360;
  ctx.dlpopH = hgt || ctx.dlpopH || 120;
  ctx.dlpop.setBounds({ x: Math.max(0, w - W - 12), y: topHeight(ctx) - 4, width: W, height: ctx.dlpopH });
}
function showDlPop(ctx, autoHideMs) {
  if (ctx.app || !ctx.win || ctx.win.isDestroyed()) return;
  if (!ctx.dlpop) { ctx.dlpop = uiView(ctx, 'dlpop'); ctx.win.contentView.addChildView(ctx.dlpop); }
  ctx.dlpop.setVisible(true); ctx.dlpopOn = true; dlpopLayout(ctx);
  ctx.win.contentView.addChildView(ctx.dlpop); // keep it on top
  clearTimeout(ctx.dlpopTimer);
  if (autoHideMs) ctx.dlpopTimer = setTimeout(() => hideDlPop(ctx), autoHideMs);
}
function hideDlPop(ctx) {
  clearTimeout(ctx.dlpopTimer);
  if (ctx.dlpop && ctx.dlpopOn) { ctx.dlpop.setVisible(false); ctx.dlpopOn = false; }
}
function announceDownload() {
  const w = BrowserWindow.getFocusedWindow() || BrowserWindow.getAllWindows()[0]; if (!w) return;
  const ctx = ctxs.get(w.id); if (ctx) showDlPop(ctx, 5000);
}
function toggleVideos(ctx, on) {
  if (ctx.app) return;
  ctx.videosOpen = on === undefined ? !ctx.videosOpen : on;
  if (ctx.videosOpen && !ctx.videos) { ctx.videos = uiView(ctx, 'videos'); ctx.win.contentView.addChildView(ctx.videos); }
  if (ctx.videos) ctx.videos.setVisible(ctx.videosOpen);
  layout(ctx); pushState(ctx);
}

function offerMagnet(ctx, uri) {
  dialog.showMessageBox(ctx.win, { type: 'question', buttons: ['Download', 'Not now'], defaultId: 0, cancelId: 1, message: 'Download this torrent?', title: 'Torrent', detail: uri.slice(0, 160) }).then((r) => {
    if (r.response === 0) addMagnet(ctx, uri);
  });
}
async function addMagnet(ctx, uri) {
  try { await aria.addMagnet(uri); openInternal(ctx, 'comet://torrents'); } catch (e) { dialog.showErrorBox('We couldn\u2019t start that torrent', e.message); }
}
function openInternal(ctx, url) {
  const ex = ctx.tabs.find((t) => t.url === url);
  if (ex) activateTab(ctx, ex); else newTab(ctx, url, true);
}

function contextMenu(ctx, tab, p) {
  const w = tab.view.webContents; const tpl = [];
  if (p.linkURL) {
    tpl.push({ label: 'Open link in new tab', click: () => newTab(ctx, p.linkURL, false) }, { label: 'Copy link address', click: () => clipboard.writeText(p.linkURL) },
      { label: 'Download link', click: () => w.downloadURL(p.linkURL) }, { type: 'separator' });
  }
  if (p.mediaType === 'image' && p.srcURL) tpl.push({ label: 'Open image in new tab', click: () => newTab(ctx, p.srcURL, false) }, { label: 'Save image', click: () => w.downloadURL(p.srcURL) }, { label: 'Copy image', click: () => w.copyImageAt(p.x, p.y) }, { type: 'separator' });
  if (p.mediaType === 'video' && p.srcURL && /^https?:/.test(p.srcURL)) tpl.push({ label: 'Download video', click: () => w.downloadURL(p.srcURL) }, { type: 'separator' });
  if (p.selectionText) tpl.push({ role: 'copy' }, { label: `Search for “${p.selectionText.slice(0, 24)}”`, click: () => newTab(ctx, p.selectionText, false) }, { type: 'separator' });
  if (p.isEditable) tpl.push({ role: 'cut' }, { role: 'copy' }, { role: 'paste' }, { role: 'selectAll' }, { type: 'separator' });
  tpl.push({ label: 'Back', enabled: w.navigationHistory.canGoBack(), click: () => w.navigationHistory.goBack() },
    { label: 'Forward', enabled: w.navigationHistory.canGoForward(), click: () => w.navigationHistory.goForward() },
    { label: 'Reload', click: () => w.reload() }, { type: 'separator' },
    { label: 'Save page', enabled: /^https?:/.test(w.getURL()), click: () => w.downloadURL(w.getURL()) },
    { label: 'Print…', click: () => w.print() },
    { label: 'Translate page', enabled: /^https?:/.test(w.getURL()), click: () => { const l = app.getLocale(); newTab(ctx, 'https://translate.google.com/translate?sl=auto&tl=' + encodeURIComponent(l.startsWith('zh') ? l : l.split('-')[0]) + '&u=' + encodeURIComponent(w.getURL())); } },
    { label: 'Translate here (sends page text to Google)', enabled: /^https?:/.test(w.getURL()), click: () => { const l = app.getLocale(); require('./inpage').translate(w, l.startsWith('zh') ? l : l.split('-')[0]).catch(() => dialog.showMessageBox(ctx.win, { message: 'This page could not be translated.' })); } },
    { label: 'Select all', click: () => w.selectAll() }, { type: 'separator' },
    { label: 'Inspect', click: () => w.inspectElement(p.x, p.y) });
  Menu.buildFromTemplate(tpl).popup({ window: ctx.win });
}

function createWindow(kind, profileId, appDef, restore) {
  const id = Math.random().toString(36).slice(2, 8);
  const ctx = { id, kind, profileId: kind === 'normal' ? (profileId || profiles.last().id) : null, tabs: [], active: null, infobar: null, sidebarOpen: false, videosOpen: false, torReady: kind !== 'tor', app: appDef || null };
  if (kind === 'normal') { ctx.ses = session.fromPartition(profiles.partition(ctx.profileId)); profiles.setLast(ctx.profileId); }
  else ctx.ses = session.fromPartition((kind === 'tor' ? 'tor-' : 'private-') + id);
  if (kind === 'tor') ctx.ses.setProxy({ proxyRules: 'socks5://127.0.0.1:1' }).catch(() => {}); // nothing leaks until Tor is ready
  setupSession(ctx.ses, ctx);
  if (kind === 'normal') for (const x of profiles.data(ctx.profileId).lib.get('extensions', [])) ctx.ses.loadExtension(x.path, { allowFileAccess: false }).catch((err) => console.error('extension', x.path, err.message));

  const { width, height } = screen.getPrimaryDisplay().workAreaSize;
  const opts = {
    width: Math.min(1280, width), height: Math.min(820, height), minWidth: 640, minHeight: 420, show: false, backgroundColor: '#0C0711',
    title: appDef ? appDef.name : 'Comet', icon: appDef && appDef.icon ? appDef.icon : path.join(__dirname, '..', '..', 'build', 'icon.png'), autoHideMenuBar: true,
  };
  if (process.platform === 'win32') Object.assign(opts, { titleBarStyle: 'hidden', titleBarOverlay: { color: '#160c20', symbolColor: '#e5cfff', height: appDef ? APP_H : TAB_H } });
  if (!appDef) { // remember where the window was, like most browsers do
    const st = settings.get('windowState');
    if (st && Number.isFinite(st.width) && Number.isFinite(st.height)) {
      const vis = Number.isFinite(st.x) && Number.isFinite(st.y) && screen.getAllDisplays().some((d) => { const b = d.workArea; return st.x >= b.x - 20 && st.y >= b.y - 20 && st.x < b.x + b.width - 100 && st.y < b.y + b.height - 100; });
      Object.assign(opts, { width: Math.max(640, st.width), height: Math.max(420, st.height) }); if (vis) Object.assign(opts, { x: st.x, y: st.y });
    }
  }
  ctx.win = new BrowserWindow(opts);
  if (!appDef && kind === 'normal' && (settings.get('windowState') || {}).max) ctx.win.maximize();
  if (!appDef) {
    const saveState = () => { if (ctx.win.isDestroyed() || ctx.win.isMinimized() || ctx.win.isFullScreen()) return; clearTimeout(ctx.stT); ctx.stT = setTimeout(() => { if (ctx.win.isDestroyed()) return; const max = ctx.win.isMaximized(); const b = max ? ((settings.get('windowState') || {})) : ctx.win.getBounds(); settings.set('windowState', { x: b.x, y: b.y, width: b.width, height: b.height, max }); }, 600); };
    ctx.win.on('resize', saveState); ctx.win.on('move', saveState); ctx.win.on('maximize', saveState); ctx.win.on('unmaximize', saveState);
  }
  ctx.win.setMenuBarVisibility(false);
  ctxs.set(ctx.win.id, ctx);
  if (appDef) { // an installed site: one page filling the window, no tabs or address bar
    ctx.win.on('resize', () => layout(ctx));
    ctx.win.on('closed', () => { ctxs.delete(ctx.win.id); for (const t of ctx.tabs) { try { t.view.webContents.close(); } catch (_) { /* gone */ } } });
    if (process.platform === 'win32') {
      try { ctx.win.setAppDetails({ appId: 'com.maxido.comet.app.' + appDef.id, appIconPath: appDef.ico || undefined, appIconIndex: 0, relaunchCommand: `"${launchExe()}" --app=${appDef.id}`, relaunchDisplayName: appDef.name }); } catch (_) { /* optional */ }
    }
    if (appDef.icon) { try { ctx.win.setIcon(nativeImage.createFromPath(appDef.icon)); } catch (_) { /* optional */ } }
    ctx.topbar = uiView(ctx, 'apptitle');
    ctx.win.contentView.addChildView(ctx.topbar);
    ctx.topbar.webContents.on('did-finish-load', () => pushState(ctx));
    layout(ctx); newTab(ctx, appDef.url); ctx.win.show();
    return ctx;
  }
  ctx.topbar = uiView(ctx, 'topbar');
  ctx.win.contentView.addChildView(ctx.topbar);
  ctx.win.on('resize', () => layout(ctx));
  ctx.win.on('close', () => { if (kind === 'normal') persistSessions(true); ctx.closing = true; });
  ctx.win.on('closed', () => {
    ctxs.delete(ctx.win.id);
    for (const t of ctx.tabs) { try { t.view.webContents.close(); } catch (_) { /* gone */ } }
    for (const v of [ctx.topbar, ctx.sidebar, ctx.videos]) if (v) { owners.delete(v.webContents.id); try { v.webContents.close(); } catch (_) { /* gone */ } }
    if (kind !== 'normal') ctx.ses.clearStorageData().catch(() => {});
    if (kind === 'tor' && ![...ctxs.values()].some((c) => c.kind === 'tor')) tor.stop();
  });
  ctx.topbar.webContents.on('before-input-event', (e, input) => { const act = shortcuts.match(input, process.platform); if (act && act !== 'find' && act !== 'bookmark' && runAction(ctx, act)) e.preventDefault(); else if (act === 'find' && runAction(ctx, act)) e.preventDefault(); });
  ctx.topbar.webContents.once('did-finish-load', () => {
    layout(ctx);
    if (kind === 'tor') startTorFor(ctx);
    const back = restore && Array.isArray(restore.tabs) ? restore.tabs.slice(0, MAX_RESTORE) : [];
    if (back.length) {
      // Tabs wake up when you open them, so a big session starts quickly and stays light.
      back.forEach((t, i) => newTab(ctx, t.url, false, true, { title: t.title, pinned: !!t.pinned }));
      const t = ctx.tabs[Math.min(Math.max(0, restore.active | 0), ctx.tabs.length - 1)]; if (t) activateTab(ctx, t);
    } else if (kind === 'normal' && settings.get('startup') === 'page' && settings.get('startupUrl')) newTab(ctx, settings.get('startupUrl'));
    else newTab(ctx, 'comet://newtab');
    ctx.win.show();
  });
  return ctx;
}

function startTorFor(ctx) {
  ctx.torReady = false;
  tor.start().then((port) => {
    ctx.ses.setProxy({ proxyRules: `socks5://127.0.0.1:${port}` }).then(() => {
      ctx.torReady = true;
      for (const t of ctx.tabs) if (t.pendingUrl) { t.view.webContents.loadURL(t.pendingUrl); t.pendingUrl = null; }
    });
  }).catch(() => { /* the wait page shows the error */ });
}

const ctxFor = (e) => { const o = owners.get(e.sender.id); return o ? o : null; };
function broadcast(ev, data) {
  for (const [id, o] of owners) {
    const wc = webContents.fromId(id);
    if (!wc || wc.isDestroyed()) continue;
    if (o.role === 'tab' && !/^comet:/.test(wc.getURL())) continue;
    wc.send('e:' + ev, data);
  }
}

// ---------- IPC ----------
function handle(name, fn) {
  ipcMain.handle('c:' + name, async (e, ...args) => {
    const o = ctxFor(e);
    const url = e.senderFrame ? e.senderFrame.url : '';
    if (!o || !/^comet:\/\//.test(url)) throw new Error('Not allowed');
    return fn(o.ctx, e, ...args);
  });
}

const MEDIA_MIME = { mp4: 'video/mp4', m4v: 'video/mp4', webm: 'video/webm', mkv: 'video/x-matroska', mov: 'video/quicktime', mp3: 'audio/mpeg', m4a: 'audio/mp4', ogg: 'audio/ogg', wav: 'audio/wav', flac: 'audio/flac', aac: 'audio/aac' };
async function streamHeaders(ses, url, pageUrl) {
  const h = { 'User-Agent': ses.getUserAgent() };
  if (/^https?:/.test(pageUrl || '')) h.Referer = pageUrl;
  const ck = await ses.cookies.get({ url }).catch(() => []);
  if (ck.length) { h.Cookie = ck.map((c) => c.name + '=' + c.value).join('; '); h['X-Cookie-Host'] = new URL(url).hostname; }
  return h;
}
// A streamed video: look inside the playlist and list each quality on offer.
async function addHls(wcId, url) {
  const o = owners.get(wcId); if (!o || o.role !== 'tab' || o.ctx.kind === 'tor') return; // Tor windows never use the direct downloader
  const t = o.tab; t.hlsSeen = t.hlsSeen || new Set(); const key = url.split('#')[0];
  if (t.hlsSeen.has(key) || t.hlsSeen.size > 30) return; t.hlsSeen.add(key);
  const found = await hls.probe(key, await streamHeaders(o.ctx.ses, key, t.url));
  const title = (t.title || 'Video').slice(0, 40);
  for (const f of found.slice(0, 6)) {
    if (t.videos.length >= 30 || t.videos.some((v) => v.url === f.url)) continue;
    t.videos.push({ url: f.url, label: title + (f.label ? ' · ' + f.label : ''), mime: 'application/vnd.apple.mpegurl', size: 0, hls: true });
  }
  if (o.ctx.active === t) pushState(o.ctx);
}

const allItems = () => aria.list().concat(hls.list());
function registerIpc() {
  ipcMain.on('adblock:inject', (e) => {
    e.returnValue = null;
    try {
      const o = ctxFor(e); if (!o || o.role !== 'tab' || !e.senderFrame || !shieldOn(e.sender.getURL())) return;
      const res = adblock.cosmetics(e.senderFrame.url, siteOf) || { styles: '', scripts: [] };
      try { if (yt.isYoutube(new URL(e.senderFrame.url).hostname)) res.scripts = [yt.SCRIPT, ...res.scripts]; } catch (_) { /* ignore */ }
      e.returnValue = res;
    } catch (_) { /* leave null */ }
  });
  ipcMain.handle('adblock:dom', (e, d) => {
    try {
      const o = ctxFor(e); if (!o || o.role !== 'tab' || !e.senderFrame || !shieldOn(e.sender.getURL())) return '';
      return adblock.domCosmetics(e.senderFrame.url, siteOf, d);
    } catch (_) { return ''; }
  });
  ipcMain.on('vid:dom', (e, urls) => {
    const o = ctxFor(e); if (!o || o.role !== 'tab' || o.ctx.kind === 'tor' || !Array.isArray(urls)) return;
    const t = o.tab;
    for (const u of urls.slice(0, 40)) {
      if (typeof u !== 'string' || !/^https?:/i.test(u)) continue;
      const path0 = u.split('?')[0].split('#')[0].toLowerCase();
      if (/\.m3u8$/.test(path0)) { addHls(e.sender.id, u); continue; }
      const ext = path0.split('.').pop();
      if (!MEDIA_MIME[ext] || t.videos.some((v) => v.url === u) || t.videos.length >= 30) continue;
      t.videos.push({ url: u, mime: MEDIA_MIME[ext], size: 0 });
    }
    if (o.ctx.active === t) pushState(o.ctx);
  });
  handle('app:info', (ctx) => ({
    version: VERSION, platform: process.platform, kind: ctx.kind, profile: profileInfo(ctx), profiles: profiles.list(),
    torAvailable: tor.available(), engineAvailable: aria.available(), name: os.userInfo().username,
    adblockCount: hooks.set.size, adblockEngine: adblock.ready, adblockRules: adblock.info().rules, adblockState: adblock.state, blocked: hooks.blockedCount,
  }));
  handle('adblock:custom:get', () => adblock.getCustom());
  handle('adblock:custom:set', (ctx, e, text) => adblock.setCustom(typeof text === 'string' ? text.slice(0, 200000) : ''));
  handle('adblock:info', () => adblock.info());
  handle('adblock:update', () => { adblock.update(); return adblock.info(); });
  handle('settings:get', () => ({ ...settings.data, accentColor: ACCENTS[settings.get('accent')], accents: ACCENTS, search: 'Google' }));
  handle('settings:set', (ctx, e, patch) => {
    const bool = (v) => typeof v === 'boolean';
    const ok = { searchSuggestions: bool, memorySaver: bool, homeButton: bool, bookmarksBar: bool, startup: (v) => ['continue', 'newtab', 'page'].includes(v), startupUrl: (v) => typeof v === 'string' && v.length < 2000 && (v === '' || /^https?:/i.test(resolveInput(v).url || '')), homeUrl: (v) => typeof v === 'string' && v.length < 2000, memorySaverMinutes: (v) => Number.isInteger(v) && v >= 5 && v <= 240, colorScheme: (v) => ['system', 'dark', 'light'].includes(v), adblock: bool, httpsFirst: bool, stripTracking: bool, gpc: bool, blockThirdPartyCookies: bool, clearOnExit: bool, accent: (v) => ACCENTS[v], wallpaper: (v) => ['none', 'stars', 'aurora', 'nebula', 'file'].includes(v), connections: (v) => Number.isInteger(v) && v >= 1 && v <= 16,
      simultaneous: (v) => Number.isInteger(v) && v >= 1 && v <= 10 };
    for (const [k, v] of Object.entries(patch || {})) if (ok[k] && ok[k](v)) settings.data[k] = v;
    if (patch && 'colorScheme' in patch) nativeTheme.themeSource = settings.get('colorScheme') || 'system';
    settings.save(); aria.applySettings(); broadcast('theme', ACCENTS[settings.get('accent')]); for (const c of ctxs.values()) pushState(c); return settings.data;
  });
  handle('settings:wallpaper', async (ctx) => {
    const r = await dialog.showOpenDialog(ctx.win, { title: 'Choose a live wallpaper', properties: ['openFile'], filters: [{ name: 'Video or picture', extensions: ['mp4', 'webm', 'm4v', 'gif', 'png', 'jpg', 'jpeg', 'webp'] }] });
    if (!r.canceled && r.filePaths[0]) { settings.data.wallpaperFile = r.filePaths[0]; settings.data.wallpaper = 'file'; settings.data.wallpaperStamp = Date.now(); settings.save(); broadcast('theme', ACCENTS[settings.get('accent')]); }
    return settings.data;
  });
  handle('settings:folder', async (ctx) => {
    const r = await dialog.showOpenDialog(ctx.win, { properties: ['openDirectory', 'createDirectory'], defaultPath: settings.get('folder') });
    if (!r.canceled && r.filePaths[0]) { settings.set('folder', r.filePaths[0]); }
    return settings.get('folder');
  });
  // tabs + navigation
  handle('tab:new', (ctx, e, url) => { newTab(ctx, url || 'comet://newtab'); });
  handle('tab:close', (ctx, e, id) => closeTab(ctx, id));
  handle('tab:activate', (ctx, e, id) => { const t = ctx.tabs.find((x) => x.id === id); if (t) activateTab(ctx, t); });
  handle('ui:ready', (ctx) => pushState(ctx));
  handle('nav:go', (ctx, e, text) => {
    const r = resolveInput(text);
    if (r.type === 'magnet') return addMagnet(ctx, r.url);
    if (ctx.active) { ctx.active.view.webContents.loadURL(r.url).catch(() => {}); ctx.active.view.webContents.focus(); }
  });
  handle('nav:back', (ctx) => ctx.active && ctx.active.view.webContents.navigationHistory.goBack());
  handle('nav:forward', (ctx) => ctx.active && ctx.active.view.webContents.navigationHistory.goForward());
  handle('nav:reload', (ctx) => ctx.active && ctx.active.view.webContents.reload());
  handle('nav:stop', (ctx) => ctx.active && ctx.active.view.webContents.stop());
  handle('nav:copy', (ctx) => { if (ctx.active && /^https?:/.test(ctx.active.url)) clipboard.writeText(ctx.active.url); });
  // bookmarks / history / shortcuts
  handle('bm:toggle', (ctx) => {
    const lib = libOf(ctx); const a = ctx.active; if (!lib || !a || !/^https?:/.test(a.url)) return;
    let b = lib.get('bookmarks');
    if (b.some((x) => x.url === a.url)) b = b.filter((x) => x.url !== a.url); else b.unshift({ url: a.url, title: a.title || a.url, t: Date.now() });
    lib.set('bookmarks', b); pushState(ctx); broadcast('bookmarks', b);
  });
  handle('bm:list', (ctx) => (libOf(ctx) ? libOf(ctx).get('bookmarks') : []));
  handle('bm:move', (ctx, e, url, folder) => { const lib = libOf(ctx); if (!lib) return; const list = lib.get('bookmarks').map((x) => (x.url === url ? { ...x, folder: String(folder || '').trim().slice(0, 80) } : x)); lib.set('bookmarks', list); broadcast('bookmarks', list); });
  handle('bm:remove', (ctx, e, url) => { const lib = libOf(ctx); if (!lib) return; lib.set('bookmarks', lib.get('bookmarks').filter((x) => x.url !== url)); pushState(ctx); broadcast('bookmarks', lib.get('bookmarks')); });
  handle('sidebar:toggle', (ctx) => toggleSidebar(ctx));
  handle('sidebar:open', (ctx, e, url) => { if (ctx.active && /^https?:/.test(url)) ctx.active.view.webContents.loadURL(url); });
  handle('sidebar:more', (ctx) => openInternal(ctx, 'comet://bookmarks'));
  handle('hist:list', (ctx, e, q) => {
    const lib = libOf(ctx); if (!lib) return [];
    const s = String(q || '').toLowerCase();
    return lib.get('history').filter((h) => !s || h.title.toLowerCase().includes(s) || h.url.toLowerCase().includes(s)).slice(0, 300);
  });
  handle('hist:clear', (ctx) => { const lib = libOf(ctx); if (lib) lib.set('history', []); });
  // Clear browsing data: a time range plus what to clear. Electron cookies and cache have no timestamps, so those are always cleared in full.
  handle('clear:run', async (ctx, e, o) => {
    o = o || {}; const lib = libOf(ctx); const hours = { hour: 1, day: 24, week: 168, month: 672, all: 0 }[o.range];
    if (hours === undefined) throw new Error('Choose a time range.');
    const since = hours ? Date.now() - hours * 3600000 : 0; const done = [];
    if (o.history && lib) { lib.set('history', since ? lib.get('history').filter((h) => h.t < since) : []); done.push('history'); }
    if (o.downloads) { try { hls.clearFinished(since); await aria.clearFinished(since); done.push('downloads'); } catch (_) { /* optional */ } }
    if (o.cookies && since) { await require('./cookietimes').clearSince(ctx.ses, since); done.push('cookies'); }
    else if (o.cookies) { await ctx.ses.clearStorageData({ storages: ['cookies', 'localstorage', 'indexdb', 'serviceworkers', 'cachestorage'] }); await ctx.ses.clearAuthCache(); done.push('cookies'); }
    if (o.cache) { await ctx.ses.clearCache(); done.push('cache'); }
    if (o.passwords && lib) { const v = vaultOf(ctx); if (v && v.ready()) { for (const it of v.list()) v.remove(it.id); done.push('passwords'); } else throw new Error('Unlock your passwords first, then try again.'); }
    for (const c of ctxs.values()) pushState(c);
    return { ok: true, done };
  });
  // find in page
  handle('find:run', (ctx, e, text, forward, again) => { ctx.findText = String(text || ''); runFind(ctx, ctx.findText, forward !== false, !!again); });
  handle('find:close', (ctx) => closeFind(ctx));
  // address bar suggestions
  handle('sug:local', (ctx, e, q) => { const lib = libOf(ctx); return lib ? suggest.local(String(q || '').slice(0, 200), lib.get('history'), lib.get('bookmarks'), 6) : []; });
  handle('sug:remote', async (ctx, e, q) => {
    q = String(q || '').trim().slice(0, 150);
    if (!q || ctx.kind !== 'normal' || !settings.get('searchSuggestions') || /^[a-z]+:|^[\w.-]+\.[a-z]{2,}(\/|$)|\s*\/\//i.test(q) && !/\s/.test(q)) return [];
    try {
      const r = await net.fetch(SUGGEST_URL.replace('%s', encodeURIComponent(q)), { signal: AbortSignal.timeout(2500), credentials: 'omit' });
      return r.ok ? suggest.parseRemote(await r.text()).slice(0, 5) : [];
    } catch (_) { return []; }
  });
  handle('sug:size', (ctx, e, h) => { const v = Math.max(0, Math.min(400, Number(h) | 0)); if (v !== ctx.sugH) { ctx.sugH = v; layout(ctx); } });
  handle('nav:home', (ctx) => goHome(ctx));
  handle('nav:zoomReset', (ctx) => zoom(ctx, 0));
  handle('tab:mute', (ctx, e, id) => { const t = ctx.tabs.find((q) => q.id === id); if (t) { t.muted = !t.muted; t.view.webContents.setAudioMuted(t.muted); pushState(ctx); } });
  handle('tab:move', (ctx, e, id, to) => moveTab(ctx, id, to));
  handle('tab:menu', (ctx, e, id, x, y) => {
    const t = ctx.tabs.find((q) => q.id === id); if (!t) return;
    const i = ctx.tabs.indexOf(t);
    Menu.buildFromTemplate([
      { label: 'New tab to the right', click: () => newTab(ctx, 'comet://newtab', true, false, { index: i + 1 }) },
      { label: 'Reload', click: () => t.view.webContents.reload() },
      { label: 'Duplicate', click: () => duplicateTab(ctx, t) },
      { label: t.pinned ? 'Unpin' : 'Pin', click: () => { t.pinned = !t.pinned; movePinned(ctx, t); } },
      { label: t.muted ? 'Unmute site' : 'Mute site', click: () => { t.muted = !t.muted; t.view.webContents.setAudioMuted(t.muted); pushState(ctx); } },
      { type: 'separator' },
      { label: 'Close', click: () => closeTab(ctx, t.id) },
      { label: 'Close other tabs', enabled: ctx.tabs.length > 1, click: () => { for (const o of ctx.tabs.slice()) if (o !== t && !o.pinned) closeTab(ctx, o.id); activateTab(ctx, t); } },
      { label: 'Close tabs to the right', enabled: i < ctx.tabs.length - 1, click: () => { for (const o of ctx.tabs.slice(i + 1)) if (!o.pinned) closeTab(ctx, o.id); } },
      { type: 'separator' },
      { label: 'Reopen closed tab', enabled: !!(ctx.closed && ctx.closed.length), click: () => reopenTab(ctx) },
    ]).popup({ window: ctx.win, x: Math.round(x), y: Math.round(y) });
  });
  // site permissions
  handle('perm:list', (ctx) => perms.list(sitePermsOf(ctx)));
  handle('perm:set', (ctx, e, origin, name, state) => { perms.set(sitePermsOf(ctx), String(origin), String(name), String(state)); savePerms(ctx); return perms.list(sitePermsOf(ctx)); });
  handle('perm:reset', (ctx, e, origin) => { perms.reset(sitePermsOf(ctx), String(origin)); savePerms(ctx); return perms.list(sitePermsOf(ctx)); });
  // bookmarks in and out (Chrome and Brave use the same HTML file)
  handle('bm:export', async (ctx) => {
    const lib = libOf(ctx); if (!lib) return { ok: false };
    const r = await dialog.showSaveDialog(ctx.win, { title: 'Save your bookmarks', defaultPath: path.join(app.getPath('documents'), 'Comet Bookmarks.html'), filters: [{ name: 'Bookmarks file', extensions: ['html'] }] });
    if (r.canceled || !r.filePath) return { ok: false };
    fs.writeFileSync(r.filePath, bookmarks.toHtml(lib.get('bookmarks'), []), 'utf8'); return { ok: true, count: lib.get('bookmarks').length };
  });
  handle('bm:import', async (ctx) => {
    const lib = libOf(ctx); if (!lib) return { ok: false };
    const r = await dialog.showOpenDialog(ctx.win, { title: 'Choose a bookmarks file', properties: ['openFile'], filters: [{ name: 'Bookmarks file', extensions: ['html', 'htm'] }] });
    if (r.canceled || !r.filePaths[0]) return { ok: false };
    if (fs.statSync(r.filePaths[0]).size > 30 * 1024 * 1024) throw new Error('That file is too big to be a bookmarks file.');
    const incoming = bookmarks.fromHtml(fs.readFileSync(r.filePaths[0], 'utf8')).items;
    const list = lib.get('bookmarks').slice(); const added = bookmarks.merge(list, incoming);
    lib.set('bookmarks', list); pushState(ctx); broadcast('bookmarks', list); return { ok: true, added, found: incoming.length };
  });
  handle('default:set', (ctx) => { try { app.setAsDefaultProtocolClient('http'); app.setAsDefaultProtocolClient('https'); } catch (_) { /* optional */ } if (process.platform === 'win32') shell.openExternal('ms-settings:defaultapps'); return app.isDefaultProtocolClient('https'); });
  handle('hist:remove', (ctx, e, url) => { const lib = libOf(ctx); if (lib) lib.set('history', lib.get('history').filter((h) => h.url !== url)); });
  handle('short:list', (ctx) => (libOf(ctx) ? libOf(ctx).get('shortcuts') : require('./profiles').DEFAULT_SHORTCUTS.slice(0, 8)));
  handle('short:add', (ctx, e, title, url) => {
    const lib = libOf(ctx); const r = resolveInput(url);
    if (!lib || !/^https?:/.test(r.url)) return;
    const s = lib.get('shortcuts'); if (!s.some((x) => x.url === r.url)) s.push({ title: String(title || r.url).slice(0, 30), url: r.url });
    lib.set('shortcuts', s);
  });
  handle('short:remove', (ctx, e, url) => { const lib = libOf(ctx); if (lib) lib.set('shortcuts', lib.get('shortcuts').filter((x) => x.url !== url)); });
  // passwords
  const need = (ctx) => { const v = vaultOf(ctx); if (!v) throw new Error('Passwords are not saved in private windows.'); return v; };
  handle('pw:export', async (ctx) => {
    const v = need(ctx); if (!v.ready()) throw new Error('Unlock your passwords first.');
    const ask = await dialog.showMessageBox(ctx.win, { type: 'warning', buttons: ['Export', 'Cancel'], defaultId: 1, cancelId: 1, message: 'Export your passwords?', detail: 'The file will show every password as plain text. Anyone who can open it can read them, so keep it somewhere safe and delete it when you are done.' });
    if (ask.response !== 0) return { ok: false };
    const r = await dialog.showSaveDialog(ctx.win, { title: 'Save your passwords', defaultPath: path.join(app.getPath('documents'), 'Comet Passwords.csv'), filters: [{ name: 'CSV file', extensions: ['csv'] }] });
    if (r.canceled || !r.filePath) return { ok: false };
    const rows = v.exportAll(); fs.writeFileSync(r.filePath, csv.toCsv(rows), { mode: 0o600 });
    return { ok: true, count: rows.length };
  });
  handle('pw:import', async (ctx) => {
    const v = need(ctx); if (!v.ready()) throw new Error('Unlock your passwords first.');
    const r = await dialog.showOpenDialog(ctx.win, { title: 'Choose a passwords file', properties: ['openFile'], filters: [{ name: 'CSV file', extensions: ['csv'] }] });
    if (r.canceled || !r.filePaths[0]) return { ok: false };
    const st = fs.statSync(r.filePaths[0]); if (st.size > 20 * 1024 * 1024) throw new Error('That file is too big to be a passwords list.');
    const rows = csv.fromCsv(fs.readFileSync(r.filePaths[0], 'utf8')).map((x) => ({ origin: originOf(x.url), user: x.username, pass: x.password })).filter((x) => x.origin && x.pass);
    return { ok: true, added: v.importMany(rows), found: rows.length };
  });
  handle('pw:never:list', (ctx) => { const v = vaultOf(ctx); return v ? v.neverList() : []; });
  handle('pw:never:remove', (ctx, e, origin) => { const v = vaultOf(ctx); if (v) v.removeNever(String(origin)); });
  handle('pw:status', (ctx) => { const v = vaultOf(ctx); return v ? v.status() : { disabled: true }; });
  handle('pw:list', (ctx) => { const v = vaultOf(ctx); return v && v.ready() ? v.list() : []; });
  handle('pw:reveal', (ctx, e, id) => { const v = vaultOf(ctx); return v ? v.reveal(id) : null; });
  handle('pw:remove', (ctx, e, id) => { const v = vaultOf(ctx); if (v) v.remove(id); });
  handle('pw:setupMaster', (ctx, e, pw) => { const v = need(ctx); v.setupMaster(pw); return v.status(); });
  handle('pw:unlock', (ctx, e, pw) => ({ ok: need(ctx).unlock(pw) }));
  handle('pw:lock', (ctx) => { need(ctx).lock(); });
  handle('pw:add', (ctx, e, origin, user, pass) => { const o = originOf(origin); if (!o) throw new Error('Enter a web address like https://example.com'); need(ctx).save({ origin: o, user: String(user || '').slice(0, 200), pass: String(pass || '').slice(0, 500) }); });
  handle('infobar:save', (ctx) => {
    const b = ctx.infobar; ctx.infobar = null; layout(ctx); pushState(ctx);
    const v = vaultOf(ctx); if (b && v) { try { v.save(b.cred); } catch (err) { dialog.showErrorBox('We couldn\u2019t save that password', err.message); } }
  });
  handle('infobar:never', (ctx) => { const b = ctx.infobar; ctx.infobar = null; layout(ctx); pushState(ctx); const v = vaultOf(ctx); if (b && v) v.neverFor(b.origin); });
  handle('infobar:dismiss', (ctx) => { ctx.infobar = null; layout(ctx); pushState(ctx); });
  handle('infobar:unlock', async (ctx, e, pw) => {
    const v = vaultOf(ctx);
    if (v.status().needsSetup) v.setupMaster(pw); else if (!v.unlock(pw)) return { ok: false };
    const b = ctx.infobar; if (b) v.save(b.cred);
    ctx.infobar = null; layout(ctx); pushState(ctx); return { ok: true };
  });
  // downloads / torrents
  handle('dl:list', () => allItems());
  handle('dl:add', async (ctx, e, text) => {
    const t = String(text || '').trim();
    if (/^magnet:\?/i.test(t)) return aria.addMagnet(t);
    const r = resolveInput(t);
    const cookies = await ctx.ses.cookies.get({ url: r.url }).catch(() => []);
    const gid = await aria.addUrl({ url: r.url, cookies, userAgent: ctx.ses.getUserAgent(), ask: askDuplicate });
    if (gid && !String(gid).startsWith('dup:')) announceDownload(); else afterAdd(gid);
    return gid;
  });
  handle('dl:torrentFile', async (ctx) => {
    const r = await dialog.showOpenDialog(ctx.win, { filters: [{ name: 'Torrent', extensions: ['torrent'] }], properties: ['openFile'] });
    if (r.canceled || !r.filePaths[0]) return null;
    const st = fs.statSync(r.filePaths[0]); if (st.size > 8 * 1024 * 1024) throw new Error('That torrent file is too large.');
    return aria.addTorrentFile(fs.readFileSync(r.filePaths[0]));
  });
  const isHls = (g) => String(g).startsWith('hls-');
  handle('dl:pause', (c, e, g) => (isHls(g) ? hls.pause(g) : aria.pause(g))); handle('dl:resume', (c, e, g) => (isHls(g) ? hls.resume(g) : aria.resume(g)));
  handle('dl:pauseAll', () => { hls.list().forEach((i) => hls.pause(i.gid)); return aria.pauseAll(); }); handle('dl:resumeAll', () => { hls.list().forEach((i) => hls.resume(i.gid)); return aria.resumeAll(); });
  handle('dl:remove', (c, e, g, del) => (isHls(g) ? hls.remove(g) : aria.remove(g, !!del))); handle('dl:clear', () => { hls.clearFinished(); return aria.clearFinished(); });
  handle('dl:delete', async (c, e, g) => {
    const it = allItems().find((i) => i.gid === g); const file = it && it.path;
    if (isHls(g)) hls.remove(g); else await aria.remove(g, false);
    if (file) {
      for (const f of [file, file + '.aria2']) {
        if (!fs.existsSync(f)) continue;
        try { await shell.trashItem(f); } catch (_) { try { fs.rmSync(f, { recursive: true, force: true }); } catch (__) { /* locked */ } }
      }
    }
    return !file || !fs.existsSync(file);
  });
  handle('dlpop:toggle', (ctx) => { if (ctx.dlpopOn) hideDlPop(ctx); else showDlPop(ctx); });
  handle('dlpop:hide', (ctx) => hideDlPop(ctx));
  handle('dlpop:size', (ctx, e, hgt) => { if (Number.isFinite(hgt)) dlpopLayout(ctx, Math.max(90, Math.min(380, hgt))); });
  handle('dlpop:all', (ctx) => { hideDlPop(ctx); newTab(ctx, 'comet://downloads'); });
  const findItem = (g) => allItems().find((i) => i.gid === g);
  handle('dl:open', (c, e, g) => { const it = findItem(g); if (it && it.path && it.status === 'complete') shell.openPath(it.path); });
  handle('dl:show', (c, e, g) => { const it = findItem(g); if (it && it.path) shell.showItemInFolder(it.path); });
  // videos
  handle('vid:toggle', (ctx) => toggleVideos(ctx));
  handle('vid:list', (ctx) => (ctx.active ? ctx.active.videos : []));
  handle('vid:download', async (ctx, e, url) => {
    const v = ctx.active && ctx.active.videos.find((x) => x.url === url); if (!v) return;
    if (v.hls) return hls.add({ url, name: v.label, headers: await streamHeaders(ctx.ses, url, ctx.active.url) });
    const cookies = await ctx.ses.cookies.get({ url }).catch(() => []);
    if (ctx.kind === 'tor' || !aria.available()) return ctx.active.view.webContents.downloadURL(url);
    const gid = await aria.addUrl({ url, referer: ctx.active.url, cookies, userAgent: ctx.ses.getUserAgent(), ask: askDuplicate });
    afterAdd(gid); return gid;
  });
  handle('tor:state', () => ({ ...tor.state, available: tor.available() }));
  // menus
  handle('menu:more', (ctx, e, x, y) => {
    const a = ctx.active; const pct = a ? zoomPercent(ctx, a) : 100; const normal = ctx.kind === 'normal';
    const tpl = [
      { label: 'New tab', accelerator: 'CmdOrCtrl+T', click: () => newTab(ctx) },
      { label: 'New window', accelerator: 'CmdOrCtrl+N', click: () => createWindow('normal', ctx.profileId) },
      { label: 'New private window', accelerator: 'CmdOrCtrl+Shift+N', click: () => createWindow('private') },
      { label: 'New Tor window', click: () => createWindow('tor') },
      { label: 'Reopen closed tab', accelerator: 'CmdOrCtrl+Shift+T', enabled: !!(ctx.closed && ctx.closed.length), click: () => reopenTab(ctx) }, { type: 'separator' },
      { label: 'Bookmarks', enabled: normal, click: () => toggleSidebar(ctx) },
      { label: 'Show bookmarks bar', type: 'checkbox', checked: !!settings.get('bookmarksBar'), enabled: normal, accelerator: 'CmdOrCtrl+Shift+B', click: () => runAction(ctx, 'bookmarksBar') },
      { label: 'History', enabled: normal, click: () => openInternal(ctx, 'comet://history') },
      { label: 'Downloads', click: () => openInternal(ctx, 'comet://downloads') },
      { label: 'Torrents', click: () => openInternal(ctx, 'comet://torrents') },
      { label: 'Passwords', enabled: normal, click: () => openInternal(ctx, 'comet://passwords') },
      { label: 'Clear browsing data…', enabled: normal, accelerator: 'CmdOrCtrl+Shift+Delete', click: () => runAction(ctx, 'clearData') }, { type: 'separator' },
      { label: 'Zoom  (' + pct + '%)', submenu: [{ label: 'Zoom in', click: () => zoom(ctx, 1) }, { label: 'Zoom out', click: () => zoom(ctx, -1) }, { label: 'Actual size', click: () => zoom(ctx, 0) }] },
      { label: 'Find in page…', accelerator: 'CmdOrCtrl+F', click: () => openFind(ctx) },
      { label: 'Print…', accelerator: 'CmdOrCtrl+P', click: () => runAction(ctx, 'print') },
      { label: 'Save page as…', accelerator: 'CmdOrCtrl+S', click: () => savePage(ctx) },
      { label: 'Install this site as an app…', enabled: normal && !ctx.app, click: () => installApp(ctx) },
      { label: 'Developer tools', click: () => ctx.active && ctx.active.view.webContents.openDevTools({ mode: 'detach' }) }, { type: 'separator' },
      { label: 'Make Comet my default browser', click: () => { try { app.setAsDefaultProtocolClient('http'); app.setAsDefaultProtocolClient('https'); } catch (_) { /* optional */ } if (process.platform === 'win32') shell.openExternal('ms-settings:defaultapps'); } },
      { label: 'Settings', click: () => openInternal(ctx, 'comet://settings') }, { label: 'About Comet', click: () => openInternal(ctx, 'comet://about') },
      { label: 'Quit', click: () => app.quit() },
    ];
    Menu.buildFromTemplate(tpl).popup({ window: ctx.win, x: Math.round(x), y: Math.round(y) });
  });
  handle('menu:site', async (ctx, e, x, y) => {
    const wc = ctx.active && ctx.active.view.webContents; if (!wc) return;
    let u; try { u = new URL(wc.getURL()); } catch (_) { return; }
    if (!/^https?:$/.test(u.protocol)) return;
    const n = (await wc.session.cookies.get({ url: u.href })).length;
    Menu.buildFromTemplate([
      { label: u.hostname, enabled: false },
      { label: u.protocol === 'https:' ? 'Connection is encrypted' : 'Not secure: don\u2019t enter passwords or card details', enabled: false },
      { label: n === 1 ? '1 cookie for this page' : n + ' cookies for this page', enabled: false },
      { type: 'separator' },
      { label: 'Clear this site\u2019s data and reload', click: async () => { await wc.session.clearStorageData({ origin: u.origin }); if (!wc.isDestroyed()) wc.reload(); } },
    ]).popup({ window: ctx.win, x: Math.round(x), y: Math.round(y) });
  });
  handle('menu:shield', (ctx, e, x, y) => {
    const n = ctx.active ? ctx.active.blocked : 0;
    const host = shieldHost(ctx.active && ctx.active.view.webContents.getURL());
    Menu.buildFromTemplate([
      { label: n ? `${n} ads and trackers blocked on this page` : 'Nothing blocked on this page', enabled: false },
      { type: 'separator' },
      { label: 'Block ads and trackers', type: 'checkbox', checked: !!settings.get('adblock'), click: (mi) => { settings.set('adblock', mi.checked); for (const c of ctxs.values()) pushState(c); } },
      { label: host ? 'Allow ads on ' + host : 'Allow ads on this site', type: 'checkbox', enabled: !!host && !!settings.get('adblock'), checked: (settings.get('shieldOff') || []).includes(host), click: (mi) => {
        const rest = (settings.get('shieldOff') || []).filter((h) => h !== host);
        settings.set('shieldOff', mi.checked ? [...rest, host] : rest);
        if (ctx.active) ctx.active.view.webContents.reload();
      } },
      { label: 'Privacy settings…', click: () => openInternal(ctx, 'comet://settings#privacy') },
    ]).popup({ window: ctx.win, x: Math.round(x), y: Math.round(y) });
  });
  handle('err:http', (ctx, e, url) => { if (ctx.active && /^http:/.test(url)) ctx.active.view.webContents.loadURL(url); });
  handle('ext:list', (ctx) => (libOf(ctx) ? libOf(ctx).get('extensions', []).map((x) => ({ path: x.path, name: x.name, version: x.version })) : null));
  handle('ext:add', async (ctx) => {
    const lib = libOf(ctx); if (!lib) throw new Error('Extensions are only available in normal windows.');
    const r = await dialog.showOpenDialog(ctx.win, { title: 'Choose an unpacked extension folder', properties: ['openDirectory'] });
    if (r.canceled || !r.filePaths[0]) return null;
    const ext = await ctx.ses.loadExtension(r.filePaths[0], { allowFileAccess: false });
    const list = lib.get('extensions', []).filter((x) => x.path !== r.filePaths[0]);
    list.push({ path: r.filePaths[0], name: ext.name, version: ext.version }); lib.set('extensions', list);
    return { name: ext.name };
  });
  handle('ext:remove', async (ctx, e, p) => {
    const lib = libOf(ctx); if (!lib) return;
    const x = ctx.ses.getAllExtensions().find((q) => q.path === p); if (x) await ctx.ses.removeExtension(x.id);
    lib.set('extensions', lib.get('extensions', []).filter((q) => q.path !== p));
  });
  handle('menu:profiles', (ctx, e, x, y) => {
    const tpl = [];
    if (ctx.kind === 'normal') {
      tpl.push({ label: 'Profiles', enabled: false });
      for (const p of profiles.list()) tpl.push({ label: p.name, type: 'radio', checked: p.id === ctx.profileId, click: () => { if (p.id !== ctx.profileId) createWindow('normal', p.id); } });
      tpl.push({ type: 'separator' }, { label: 'Add profile…', click: () => openInternal(ctx, 'comet://settings#profiles') }, { label: 'Manage profiles', click: () => openInternal(ctx, 'comet://settings#profiles') });
    } else tpl.push({ label: ctx.kind === 'tor' ? 'Tor window: nothing is saved' : 'Private window: nothing is saved', enabled: false });
    Menu.buildFromTemplate(tpl).popup({ window: ctx.win, x: Math.round(x), y: Math.round(y) });
  });
  handle('profile:create', (ctx, e, name) => { const p = profiles.create(name); return p; });
  handle('profile:rename', (ctx, e, id, name) => profiles.rename(id, name));
  handle('profile:remove', async (ctx, e, id) => {
    if ([...ctxs.values()].some((c) => c.profileId === id)) throw new Error('Close that profile’s windows first.');
    const r = await dialog.showMessageBox(ctx.win, { type: 'warning', buttons: ['Remove profile', 'Keep it'], defaultId: 1, cancelId: 1, message: 'Remove this profile?', detail: 'Its bookmarks, history and saved passwords will be removed.' });
    if (r.response !== 0) return false;
    await session.fromPartition(profiles.partition(id)).clearStorageData().catch(() => {});
    profiles.remove(id); return true;
  });
  handle('profile:open', (ctx, e, id) => { if (profiles.get(id)) createWindow('normal', id); });
  handle('menu:app', (ctx, e, x, y) => {
    const a = ctx.app; if (!a) return;
    Menu.buildFromTemplate([
      { label: 'Update app icon', click: () => refreshAppIcon(ctx) },
      { label: 'Reload', accelerator: 'F5', click: () => ctx.active && ctx.active.view.webContents.reload() },
      { label: 'Copy link', click: () => ctx.active && clipboard.writeText(ctx.active.url) },
      { label: 'Open this page in Comet', click: () => { const u = ctx.active ? ctx.active.url : a.url; if (!spawnSelf(/^https?:/i.test(u) ? [u] : [])) shell.openExternal(u); } },
      { type: 'separator' },
      { label: 'Zoom in', click: () => zoom(ctx, 0.5) }, { label: 'Zoom out', click: () => zoom(ctx, -0.5) }, { label: 'Actual size', click: () => zoom(ctx, 0) },
      { type: 'separator' },
      { label: 'Downloads', click: () => ctx.active && shell.showItemInFolder(settings.get('folder')) },
      { label: `Uninstall ${a.name}…`, click: () => uninstallApp(ctx.win, a.id) },
    ]).popup({ window: ctx.win, x: Math.round(x), y: Math.round(y) });
  });
  handle('app:install', (ctx) => installApp(ctx));
  handle('apps:list', () => appsStore.get('apps').map((a) => ({ id: a.id, name: a.name, url: a.url })));
  handle('apps:open', (ctx, e, id) => openApp(String(id)));
  handle('apps:remove', (ctx, e, id) => uninstallApp(ctx.win, String(id)));
  handle('win:new', (ctx, e, kind) => { if (['normal', 'private', 'tor'].includes(kind)) createWindow(kind, ctx.profileId); });
  handle('app:openExternal', (ctx, e, url) => { if (/^https:\/\/(github\.com|wa\.me)\//.test(url)) shell.openExternal(url); });
  handle('err:retry', (ctx, e, url) => { if (ctx.active && /^https?:/.test(url)) ctx.active.view.webContents.loadURL(url); });

  // password forms on web pages
  ipcMain.on('pw:submit', (e, cred) => {
    const o = ctxFor(e); if (!o || o.role !== 'tab' || !e.senderFrame || e.senderFrame.parent) return;
    const ctx = o.ctx; const v = vaultOf(ctx); if (!v || !cred || typeof cred.pass !== 'string' || !cred.pass) return;
    const origin = originOf(e.senderFrame.url); if (!origin || v.isNever(origin)) return;
    const user = String(cred.user || '').slice(0, 200); const pass = cred.pass.slice(0, 500);
    const st = v.status();
    if (!st.needsSetup && !st.locked && v.has(origin, user, pass)) return;
    // Wait and see: if the page moves on, the sign-in worked and we offer to save. If the form is still there, it did not.
    const tab = o.tab; tab.pwPending = { origin, user, pass }; clearTimeout(tab.pwTimer);
    tab.pwTimer = setTimeout(() => offerSave(ctx, tab), 4200);
  });
  ipcMain.on('pw:stillform', (e) => { const o = ctxFor(e); if (o && o.role === 'tab' && o.tab.pwPending) { o.tab.pwPending = null; clearTimeout(o.tab.pwTimer); } });
  ipcMain.handle('pw:fill', async (e, hint) => {
    const o = ctxFor(e); if (!o || o.role !== 'tab' || !e.senderFrame || e.senderFrame.parent) return null;
    const v = vaultOf(o.ctx); if (!v || !v.ready()) return null;
    const origin = originOf(e.senderFrame.url); if (!origin || !/^https:/.test(origin)) return null;
    if (originOf(o.tab.view.webContents.getURL()) !== origin) return null;
    const m = v.forOrigin(origin); if (!m.length) return null;
    let pick = m[m.length - 1];
    if (m.length > 1) { // several accounts: let the person choose, right under the field
      pick = await new Promise((resolve) => {
        const rect = hint && hint.rect ? hint.rect : null; const z = o.tab.view.webContents.getZoomFactor();
        const tpl = m.slice().reverse().map((x) => ({ label: x.user || '(no username)', click: () => resolve(x) }));
        const bb = o.tab.view.getBounds();
        const pos = rect ? { x: Math.round(bb.x + rect.x * z), y: Math.round(bb.y + (rect.y + rect.h) * z) } : undefined;
        Menu.buildFromTemplate(tpl).popup({ window: o.ctx.win, ...pos, callback: () => setTimeout(() => resolve(null), 50) });
      });
    }
    return pick ? { user: pick.user, pass: v.reveal(pick.id), id: pick.id } : null;
  });
}

// ---------- installed web apps ----------
const launchExe = () => process.env.PORTABLE_EXECUTABLE_FILE || process.env.APPIMAGE || process.execPath;
const appsDir = () => path.join(BASE_DATA, 'webapps');

const installedFor = (url) => { try { const id = webapps.idFor(new URL(url).origin + '/'); return appsStore && appsStore.get('apps').some((a) => a.id === id); } catch (_) { return false; } };

function openApp(id) {
  const a = appsStore.get('apps').find((x) => x.id === id); if (!a) return false;
  if (APP_ID !== id && !SMOKE) return spawnSelf(['--app=' + id]); // its own process; if it is already running it just comes to the front
  const open = [...ctxs.values()].find((c) => c.app && c.app.id === id);
  if (open && !open.win.isDestroyed()) { if (open.win.isMinimized()) open.win.restore(); open.win.focus(); return true; }
  createWindow('normal', profiles.get(a.profileId) ? a.profileId : null, a);
  return true;
}

function openAppHere(id) { // this process is the web app: show its window
  const a = appsStore.get('apps').find((x) => x.id === id); if (!a) return false;
  const open = [...ctxs.values()].find((c) => c.app && c.app.id === id);
  if (open && !open.win.isDestroyed()) { if (open.win.isMinimized()) open.win.restore(); open.win.focus(); return true; }
  createWindow('normal', null, a);
  return true;
}

function circleIcon() { // used only when a site offers no usable icon
  const n = 256; const buf = Buffer.alloc(n * n * 4);
  for (let y = 0; y < n; y++) for (let x = 0; x < n; x++) {
    if ((x - 128) * (x - 128) + (y - 128) * (y - 128) < 120 * 120) { const i = (y * n + x) * 4; buf[i] = 0xff; buf[i + 1] = 0xd6; buf[i + 2] = 0x8f; buf[i + 3] = 0xff; } // BGRA
  }
  return nativeImage.createFromBitmap(buf, { width: n, height: n });
}

function makeShortcuts(a, pngPath) {
  const made = []; const exe = launchExe(); const file = webapps.safeFile(a.name);
  try {
    if (process.platform === 'win32') {
      const icoPath = path.join(appsDir(), a.id + '.ico');
      fs.writeFileSync(icoPath, webapps.pngToIco(fs.readFileSync(pngPath))); a.ico = icoPath;
      const dirs = [app.getPath('desktop'), path.join(app.getPath('appData'), 'Microsoft', 'Windows', 'Start Menu', 'Programs')];
      for (const d of dirs) {
        const lnk = path.join(d, file + '.lnk');
        try { fs.mkdirSync(d, { recursive: true }); if (shell.writeShortcutLink(lnk, 'create', { target: exe, args: '--app=' + a.id, cwd: path.dirname(exe), description: a.name, icon: icoPath, iconIndex: 0, appUserModelId: 'com.maxido.comet.app.' + a.id })) made.push(lnk); } catch (_) { /* skip this place */ }
      }
    } else if (process.platform === 'linux') {
      const entry = webapps.desktopEntry(a, exe, pngPath);
      const dirs = [path.join(os.homedir(), '.local', 'share', 'applications')]; const dd = app.getPath('desktop'); if (fs.existsSync(dd)) dirs.push(dd);
      for (const d of dirs) {
        const f = path.join(d, (d === dirs[0] ? 'comet-app-' + a.id : file) + '.desktop');
        try { fs.mkdirSync(d, { recursive: true }); fs.writeFileSync(f, entry, { mode: 0o755 }); fs.chmodSync(f, 0o755); made.push(f); } catch (_) { /* skip this place */ }
      }
    }
  } catch (_) { /* shortcuts are best effort */ }
  return made;
}

const META_JS = `(() => { const q = (s) => document.querySelector(s); const m = q('meta[property="og:site_name"]') || q('meta[name="application-name"]') || q('meta[name="apple-mobile-web-app-title"]');
  const icons = [...document.querySelectorAll('link[rel~="icon"],link[rel="apple-touch-icon"],link[rel="apple-touch-icon-precomposed"]')].map((l) => ({ href: l.href, size: parseInt(((l.sizes && l.sizes[0]) || '0').split('x')[0], 10) || 0, touch: /apple/.test(l.rel) ? 1 : 0 }));
  const mf = q('link[rel="manifest"]'); return { name: m ? m.content : '', icons, manifest: mf ? mf.href : '' }; })()`;

// The best picture the site offers for itself: its web-app manifest, touch icons, then plain favicons.
async function siteIcon(ses, meta, start) {
  const icons = (meta.icons || []).slice();
  if (meta.manifest && /^https?:/.test(meta.manifest)) {
    try {
      const r = await ses.fetch(meta.manifest);
      const mf = r.ok ? await r.json() : {};
      for (const i of mf.icons || []) {
        if (!i.src || /^\s*maskable\s*$/.test(i.purpose || '')) continue;
        const sz = Math.max(0, ...String(i.sizes || '0').split(/\s+/).map((x) => parseInt(x, 10) || 0));
        try { icons.push({ href: new URL(i.src, meta.manifest).href, size: sz, touch: 1 }); } catch (_) { /* bad url */ }
      }
    } catch (_) { /* no manifest */ }
  }
  let best = null;
  for (const u of webapps.rankIcons(icons, start)) {
    try {
      const r = await ses.fetch(u); if (!r.ok) continue;
      const buf = Buffer.from(await r.arrayBuffer()); if (buf.length < 80 || buf.length > 4e6) continue;
      const img = nativeImage.createFromBuffer(buf); if (img.isEmpty()) continue;
      if (!best || img.getSize().width > best.getSize().width) best = img;
      if (img.getSize().width >= 180) break;
    } catch (_) { /* try the next one */ }
  }
  return (best || circleIcon()).resize({ width: 256, height: 256, quality: 'best' });
}

function saveIconFiles(a, img) {
  fs.mkdirSync(appsDir(), { recursive: true });
  a.icon = path.join(appsDir(), a.id + '.png'); fs.writeFileSync(a.icon, img.toPNG());
}

async function installApp(ctx) {
  const tab = ctx.active;
  if (ctx.kind !== 'normal' || ctx.app || !tab || !/^https?:/.test(tab.url)) { dialog.showMessageBox(ctx.win, { type: 'info', message: 'Open the website you want first, then choose "Install this site as an app".' }); return; }
  const w = tab.view.webContents; let meta = {};
  try { meta = await w.executeJavaScript(META_JS); } catch (_) { /* use defaults */ }
  const start = new URL(tab.url).origin + '/';
  const a = { id: webapps.idFor(start), name: webapps.pickName(meta, start), url: start, profileId: ctx.profileId };
  const ask = await dialog.showMessageBox(ctx.win, { type: 'question', buttons: ['Install', 'Not now'], defaultId: 0, cancelId: 1, message: `Install ${a.name} as an app?`, detail: 'It gets its own icon on your desktop and in the Start menu, and opens in its own window. It uses the saved passwords and sign-ins of this profile.' });
  if (ask.response !== 0) return;
  saveIconFiles(a, await siteIcon(ctx.ses, meta, start));
  const old = appsStore.get('apps').find((x) => x.id === a.id); if (old) removeApp(a.id, true);
  a.links = makeShortcuts(a, a.icon); registerApp(a);
  appsStore.set('apps', appsStore.get('apps').concat([a])); appsStore.flush(); pushState(ctx);
  const done = await dialog.showMessageBox(ctx.win, { type: 'info', buttons: ['Open it', 'Done'], defaultId: 0, message: `${a.name} is installed`, detail: a.links.length ? 'Look for it on your desktop and in the Start menu.' : 'Open it any time from Comet: Settings > Apps.' });
  if (done.response === 0) openApp(a.id);
}

// Fetches the site's icon again for an installed app, from its own open page, and rewrites its shortcuts.
async function refreshAppIcon(ctx) {
  const a = ctx.app && appsStore.get('apps').find((x) => x.id === ctx.app.id); const tab = ctx.active;
  if (!a || !tab) return;
  let meta = {}; try { meta = await tab.view.webContents.executeJavaScript(META_JS); } catch (_) { /* defaults */ }
  const img = await siteIcon(ctx.ses, meta, a.url);
  for (const f of (a.links || [])) { try { fs.rmSync(f, { force: true }); } catch (_) { /* ignore */ } }
  saveIconFiles(a, img); a.links = makeShortcuts(a, a.icon); registerApp(a);
  appsStore.set('apps', appsStore.get('apps').map((x) => (x.id === a.id ? a : x))); appsStore.flush();
  try { ctx.win.setIcon(nativeImage.createFromPath(a.icon)); } catch (_) { /* optional */ }
  try { ctx.win.setAppDetails({ appId: 'com.maxido.comet.app.' + a.id, appIconPath: a.ico || undefined, appIconIndex: 0, relaunchCommand: `"${launchExe()}" --app=${a.id}`, relaunchDisplayName: a.name }); } catch (_) { /* optional */ }
  dialog.showMessageBox(ctx.win, { type: 'info', message: 'The icon is updated', detail: 'If your taskbar still shows the old one, unpin the app and pin it again.' });
}

// Uninstalling removes the shortcuts, icon files and the app's entry, and (by default) the site's saved data too.
async function uninstallApp(win, id) {
  const a = appsStore.get('apps').find((x) => x.id === id); if (!a) return;
  const r = await dialog.showMessageBox(win, { type: 'question', buttons: ['Uninstall', 'Keep it'], defaultId: 1, cancelId: 1, message: `Uninstall ${a.name}?`, detail: 'Its icon and shortcuts will be removed.',
    checkboxLabel: `Also delete ${a.name}'s data (sign-in, cookies, cache and storage) from this profile`, checkboxChecked: true });
  if (r.response !== 0) return;
  await removeApp(id, false, r.checkboxChecked);
}

// Windows "Installed apps": every web app gets its own entry (name, icon, Uninstall), like Brave's.
const uninstallArg = (argv) => { const a = (argv || []).find((x) => /^--uninstall-app=[a-z0-9]+$/.test(x)); return a ? a.slice(16) : ''; };
function regKey(id) { return 'HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\CometApp_' + id; }
function registerApp(a) {
  if (process.platform !== 'win32') return;
  const exe = launchExe(); const key = regKey(a.id);
  const add = (n, v, t) => { try { require('child_process').execFileSync('reg', ['add', key, '/v', n, '/t', t || 'REG_SZ', '/d', String(v), '/f'], { windowsHide: true, stdio: 'ignore' }); } catch (_) { /* best effort */ } };
  add('DisplayName', a.name); add('Publisher', 'Maxido Studios and Inc'); add('DisplayIcon', a.ico || exe);
  add('UninstallString', `"${exe}" --uninstall-app=${a.id}`); add('NoModify', 1, 'REG_DWORD'); add('NoRepair', 1, 'REG_DWORD');
  add('InstallDate', new Date().toISOString().slice(0, 10).replace(/-/g, ''));
}
function unregisterApp(id) {
  if (process.platform !== 'win32') return;
  try { require('child_process').execFileSync('reg', ['delete', regKey(id), '/f'], { windowsHide: true, stdio: 'ignore' }); } catch (_) { /* not there */ }
}
async function silentUninstall(id) { if (appsStore.get('apps').some((x) => x.id === id)) await removeApp(id, false, true); else unregisterApp(id); }

async function removeApp(id, keepOpen, wipeData) {
  const a = appsStore.get('apps').find((x) => x.id === id); if (!a) return;
  for (const f of (a.links || []).concat([a.icon, a.ico])) { try { if (f) fs.rmSync(f, { force: true }); } catch (_) { /* ignore */ } }
  appsStore.set('apps', appsStore.get('apps').filter((x) => x.id !== id)); appsStore.flush();
  iconCache.delete(a.icon); unregisterApp(id);
  if (wipeData) {
    setTimeout(() => { try { fs.rmSync(path.join(BASE_DATA, 'AppRuns', id), { recursive: true, force: true }); } catch (_) { /* in use */ } }, 1500);
    try {
      const pid = profiles.get(a.profileId) ? a.profileId : null;
      const s = pid ? session.fromPartition(profiles.partition(pid)) : null;
      if (s) { await s.clearStorageData({ origin: new URL(a.url).origin }); await s.clearCache(); }
    } catch (_) { /* best effort */ }
  }
  for (const c of ctxs.values()) pushState(c);
  if (!keepOpen) for (const c of ctxs.values()) if (c.app && c.app.id === id) c.win.close();
}

// ---- zoom: remembered per site, like Chrome ----
const ZOOMS = [0.25, 0.33, 0.5, 0.67, 0.75, 0.8, 0.9, 1, 1.1, 1.25, 1.5, 1.75, 2, 2.5, 3, 4, 5];
const hostOf = (u) => { try { return new URL(u).hostname; } catch (_) { return ''; } };
const zoomMap = (ctx) => { const lib = libOf(ctx); if (!lib) return (ctx.zoomMem = ctx.zoomMem || {}); const z = lib.get('zoom'); return z && typeof z === 'object' ? z : {}; };
const factorOf = (ctx, tab) => { const f = zoomMap(ctx)[hostOf(tab.url)]; return Number.isFinite(f) ? f : 1; };
const zoomPercent = (ctx, tab) => Math.round(tab.view.webContents.getZoomFactor() * 100) || 100;
function applyZoom(ctx, tab) { if (/^https?:/i.test(tab.url)) { try { tab.view.webContents.setZoomFactor(factorOf(ctx, tab)); } catch (_) { /* closing */ } } }
function zoom(ctx, d) {
  const t = ctx.active; if (!t) return; const w = t.view.webContents; const host = hostOf(t.url);
  const cur = w.getZoomFactor(); let i = ZOOMS.findIndex((z) => z >= cur - 0.001); if (i < 0) i = ZOOMS.length - 1;
  const next = d === 0 ? 1 : ZOOMS[Math.max(0, Math.min(ZOOMS.length - 1, i + (d > 0 ? (Math.abs(ZOOMS[i] - cur) < 0.001 ? 1 : 0) : -1)))];
  w.setZoomFactor(next);
  if (host) { const m = { ...zoomMap(ctx) }; if (next === 1) delete m[host]; else m[host] = next; const lib = libOf(ctx); if (lib) lib.set('zoom', m); else ctx.zoomMem = m; }
  pushState(ctx);
}

// ---- find in page ----
function openFind(ctx) { if (!ctx.active || ctx.app) return; ctx.findOpen = true; ctx.findResult = { active: 0, total: 0 }; layout(ctx); pushState(ctx); ctx.topbar.webContents.focus(); ctx.topbar.webContents.send('e:focusFind'); }
function closeFind(ctx) { if (!ctx.findOpen) return; ctx.findOpen = false; if (ctx.active) { try { ctx.active.view.webContents.stopFindInPage('clearSelection'); } catch (_) { /* gone */ } ctx.active.view.webContents.focus(); } layout(ctx); pushState(ctx); }
function runFind(ctx, text, forward = true, again = false) {
  if (!ctx.active) return; const w = ctx.active.view.webContents;
  if (!text) { w.stopFindInPage('clearSelection'); ctx.findResult = { active: 0, total: 0 }; return pushState(ctx); }
  w.findInPage(String(text).slice(0, 300), { forward, findNext: again });
}

// ---- every keyboard shortcut goes through here ----
const APP_ACTIONS = new Set(['reload', 'hardReload', 'back', 'forward', 'zoomIn', 'zoomOut', 'zoomReset', 'fullscreen', 'find', 'findNext', 'findPrev', 'print']);
function runAction(ctx, act) {
  if (!ctx || (ctx.app && !APP_ACTIONS.has(act))) return false;
  const a = ctx.active; const w = a && a.view.webContents; const i = ctx.tabs.indexOf(a); const n = ctx.tabs.length;
  const go = (k) => { const t = ctx.tabs[(k + n) % n]; if (t) activateTab(ctx, t); };
  const m = /^tab([1-8])$/.exec(act);
  if (m) { const t = ctx.tabs[Number(m[1]) - 1]; if (t) activateTab(ctx, t); return true; }
  switch (act) {
    case 'newTab': newTab(ctx); break;
    case 'closeTab': if (a) closeTab(ctx, a.id); break;
    case 'reopenTab': reopenTab(ctx); break;
    case 'nextTab': go(i + 1); break;
    case 'prevTab': go(i - 1); break;
    case 'lastTab': go(n - 1); break;
    case 'moveTabLeft': if (a) moveTab(ctx, a.id, i - 1); break;
    case 'moveTabRight': if (a) moveTab(ctx, a.id, i + 1); break;
    case 'focusUrl': if (ctx.topbar) { ctx.topbar.webContents.focus(); ctx.topbar.webContents.send('e:focusUrl'); } break;
    case 'newWindow': createWindow('normal', ctx.profileId); break;
    case 'privateWindow': createWindow('private'); break;
    case 'find': openFind(ctx); break;
    case 'findNext': if (ctx.findOpen && ctx.findText) runFind(ctx, ctx.findText, true, true); break;
    case 'findPrev': if (ctx.findOpen && ctx.findText) runFind(ctx, ctx.findText, false, true); break;
    case 'bookmark': toggleBookmarkQuick(ctx); break;
    case 'bookmarksBar': settings.set('bookmarksBar', !settings.get('bookmarksBar')); for (const c of ctxs.values()) { layout(c); pushState(c); } break;
    case 'bookmarksManager': openInternal(ctx, 'comet://bookmarks'); break;
    case 'history': if (ctx.kind === 'normal') openInternal(ctx, 'comet://history'); break;
    case 'downloads': openInternal(ctx, 'comet://downloads'); break;
    case 'clearData': if (ctx.kind === 'normal') openInternal(ctx, 'comet://settings#clear'); break;
    case 'print': if (w) w.print(); break;
    case 'savePage': savePage(ctx); break;
    case 'viewSource': if (a && /^https?:/i.test(a.url)) newTab(ctx, 'view-source:' + a.url); break;
    case 'reload': if (w) w.reload(); break;
    case 'hardReload': if (w) w.reloadIgnoringCache(); break;
    case 'devtools': if (w) w.toggleDevTools(); break;
    case 'back': if (w && w.navigationHistory.canGoBack()) w.navigationHistory.goBack(); break;
    case 'forward': if (w && w.navigationHistory.canGoForward()) w.navigationHistory.goForward(); break;
    case 'home': goHome(ctx); break;
    case 'zoomIn': zoom(ctx, 1); break;
    case 'zoomOut': zoom(ctx, -1); break;
    case 'zoomReset': zoom(ctx, 0); break;
    case 'fullscreen': ctx.win.setFullScreen(!ctx.win.isFullScreen()); break;
    default: return false;
  }
  return true;
}
function goHome(ctx) {
  const u = settings.get('homeUrl'); const r = u ? resolveInput(u) : null;
  const target = r && /^https?:/i.test(r.url) ? r.url : 'comet://newtab';
  if (ctx.active) ctx.active.view.webContents.loadURL(target).catch(() => {}); else newTab(ctx, target);
}
async function savePage(ctx) {
  const a = ctx.active; if (!a || !/^https?:/i.test(a.url)) return;
  const name = (a.title || hostOf(a.url) || 'page').replace(/[\\/:*?"<>|]+/g, ' ').trim().slice(0, 80) || 'page';
  const r = await dialog.showSaveDialog(ctx.win, { title: 'Save this page', defaultPath: path.join(settings.get('folder'), name + '.html'), filters: [{ name: 'Web page', extensions: ['html'] }] });
  if (!r.canceled && r.filePath) a.view.webContents.savePage(r.filePath, 'HTMLComplete').catch((e) => dialog.showErrorBox('We couldn\u2019t save the page', e.message));
}

// ---- saving a password after a sign-in that seems to have worked ----
function offerSave(ctx, tab) {
  const c = tab.pwPending; tab.pwPending = null; clearTimeout(tab.pwTimer);
  if (!c || ctx.closing || !ctx.tabs.includes(tab)) return;
  const v = vaultOf(ctx); if (!v) return;
  const st = v.status(); const origin = c.origin;
  if (v.isNever(origin)) return;
  if (!st.needsSetup && !st.locked && v.has(origin, c.user, c.pass)) return;
  const update = !st.needsSetup && !st.locked && v.hasUser(origin, c.user);
  if (ctx.app) {
    if (st.needsSetup || st.locked || ctx.pwAsking) return;
    ctx.pwAsking = true;
    dialog.showMessageBox(ctx.win, { type: 'question', buttons: [update ? 'Update' : 'Save', 'Not now', 'Never for this site'], defaultId: 0, cancelId: 1, message: (update ? 'Update the password for ' : 'Save your password for ') + new URL(origin).host + '?', detail: c.user ? 'Username: ' + c.user : '' }).then((r) => {
      ctx.pwAsking = false; if (r.response === 0) v.save({ origin, user: c.user, pass: c.pass }); else if (r.response === 2) v.neverFor(origin);
    }).catch(() => { ctx.pwAsking = false; });
    return;
  }
  ctx.infobar = { tabId: tab.id, origin, host: new URL(origin).host, user: c.user, cred: { origin, user: c.user, pass: c.pass }, update, needsSetup: st.needsSetup, locked: st.locked };
  layout(ctx); pushState(ctx);
}

function buildMenu() {
  const cur = () => { const w = BrowserWindow.getFocusedWindow(); return w ? ctxs.get(w.id) : null; };
  const act = (name) => () => { const c = cur(); if (c) runAction(c, name); };
  const items = [
    ['New tab', 'CmdOrCtrl+T', 'newTab'], ['New window', 'CmdOrCtrl+N', 'newWindow'], ['New private window', 'CmdOrCtrl+Shift+N', 'privateWindow'],
    ['Reopen closed tab', 'CmdOrCtrl+Shift+T', 'reopenTab'], ['Close tab', 'CmdOrCtrl+W', 'closeTab'], ['Focus address bar', 'CmdOrCtrl+L', 'focusUrl'],
    ['Find in page', 'CmdOrCtrl+F', 'find'], ['Print', 'CmdOrCtrl+P', 'print'], ['Save page', 'CmdOrCtrl+S', 'savePage'], ['Reload', 'CmdOrCtrl+R', 'reload'],
    ['Back', 'Alt+Left', 'back'], ['Forward', 'Alt+Right', 'forward'], ['Next tab', 'Ctrl+Tab', 'nextTab'], ['Previous tab', 'Ctrl+Shift+Tab', 'prevTab'],
    ['Bookmarks', 'CmdOrCtrl+Shift+O', 'bookmarksManager'], ['Add bookmark', 'CmdOrCtrl+D', 'bookmark'], ['Show bookmarks bar', 'CmdOrCtrl+Shift+B', 'bookmarksBar'],
    ['History', 'CmdOrCtrl+H', 'history'], ['Downloads', 'CmdOrCtrl+J', 'downloads'], ['Clear browsing data', 'CmdOrCtrl+Shift+Delete', 'clearData'],
    ['Full screen', 'F11', 'fullscreen'], ['Developer tools', 'F12', 'devtools'], ['Zoom in', 'CmdOrCtrl+=', 'zoomIn'], ['Zoom out', 'CmdOrCtrl+-', 'zoomOut'], ['Actual size', 'CmdOrCtrl+0', 'zoomReset'],
  ].map(([label, accelerator, name]) => ({ label, accelerator, click: act(name) }));
  const tpl = [
    { label: 'Comet', submenu: [...items, { role: 'quit' }] },
    { label: 'Edit', submenu: [{ role: 'undo' }, { role: 'redo' }, { type: 'separator' }, { role: 'cut' }, { role: 'copy' }, { role: 'paste' }, { role: 'selectAll' }] },
  ];
  Menu.setApplicationMenu(Menu.buildFromTemplate(tpl));
}
function toggleBookmarkQuick(ctx) {
  const lib = libOf(ctx); const a = ctx.active; if (!lib || !a || !/^https?:/.test(a.url)) return;
  let b = lib.get('bookmarks');
  if (b.some((x) => x.url === a.url)) b = b.filter((x) => x.url !== a.url); else b.unshift({ url: a.url, title: a.title || a.url, t: Date.now() });
  lib.set('bookmarks', b); pushState(ctx); broadcast('bookmarks', b);
}

function showSplash() {
  const s = new BrowserWindow({ width: 440, height: 300, frame: false, resizable: false, show: false, backgroundColor: '#0C0711', alwaysOnTop: true, skipTaskbar: true,
    webPreferences: { sandbox: true, contextIsolation: true } });
  s.loadURL('comet://ui/splash'); s.once('ready-to-show', () => s.show());
  return s;
}

// A stray error must never take the whole browser down with a crash dialog.
process.on('uncaughtException', (err) => { try { console.error('uncaught', err && err.stack || err); } catch (_) { /* ignore */ } });
process.on('unhandledRejection', (err) => { try { console.error('unhandled', err && err.stack || err); } catch (_) { /* ignore */ } });

// Opens the first window(s): the saved ones when "continue where you left off" is on, or just a fresh one.
function startBrowser(openUrl) {
  const saved = !sessionRestored && settings.get('startup') === 'continue' ? savedSessions() : [];
  sessionRestored = true;
  let first = null;
  if (saved.length) saved.forEach((sv, i) => { const c = createWindow('normal', sv.profileId, null, sv); if (!i) first = c; });
  else first = createWindow('normal');
  if (openUrl && first) first.topbar.webContents.once('did-finish-load', () => setTimeout(() => newTab(first, openUrl), 50));
  return first;
}

// ---------- start ----------
if (SMOKE) app.disableHardwareAcceleration();
app.whenReady().then(async () => {
  const root = app.getPath('userData');
  settings = new JsonStore(path.join(root, 'settings.json'), {
    adblock: true, httpsFirst: true, stripTracking: true, gpc: true, blockThirdPartyCookies: true, clearOnExit: false, startup: 'continue', startupUrl: '', homeButton: false, homeUrl: '', bookmarksBar: false, searchSuggestions: true, memorySaver: false, memorySaverMinutes: 30, colorScheme: 'system', accent: 'space', wallpaper: 'stars', wallpaperFile: '', wallpaperStamp: 0, connections: 16, simultaneous: 5, uploadLimit: '0',
    folder: path.join(app.getPath('downloads'), 'Comet Downloads'),
  });
  fs.mkdirSync(settings.get('folder'), { recursive: true });
  // Older versions let you pick another search engine and had a "restore tabs" switch. Both are tidied away.
  if ('engine' in settings.data) delete settings.data.engine;
  if (settings.data.restoreTabs === false && settings.data.startup === 'continue') settings.data.startup = 'newtab';
  delete settings.data.restoreTabs;
  nativeTheme.themeSource = settings.get('colorScheme') || 'system';
  settings.save();
  profiles = new Profiles(root, safeStorage);
  appsStore = new JsonStore(path.join(BASE_DATA, 'webapps', 'apps.json'), { apps: [] });
  // The old, much larger engine (16 lists) used too much memory; it is replaced by a smaller one and removed.
  for (const old of ['adblock-engine.bin', 'filters/ublock-annoy.txt', 'filters/ublock-cookies.txt', 'filters/ublock-abuse.txt', 'filters/adguard-tracking.txt', 'filters/adguard-mobile.txt', 'filters/adaway.txt', 'filters/adguard-base.txt']) { try { fs.rmSync(path.join(root, old), { force: true }); } catch (_) { /* gone */ } }
  adblock = new Adblock({ file: path.join(root, 'adblock-engine-v2.bin'), lite: !!APP_ID });
  hooks = new Hooks({
    adblock,
    file: path.join(root, 'adhosts.txt'), getSettings,
    onVideo: (wcId, v) => {
      const o = owners.get(wcId); if (!o || o.role !== 'tab') return;
      const t = o.tab; if (t.videos.some((x) => x.url === v.url) || t.videos.length >= 30) return;
      t.videos.push(v); if (o.ctx.active === t) pushState(o.ctx);
    },
    onBlock: (wcId) => {
      const o = owners.get(wcId); if (!o || o.role !== 'tab') return;
      o.tab.blocked = (o.tab.blocked || 0) + 1;
      if (!o.ctx.blockTimer) o.ctx.blockTimer = setTimeout(() => { o.ctx.blockTimer = null; pushState(o.ctx); }, 600);
    },
    onHls: (wcId, url) => addHls(wcId, url),
    topUrl: (wcId) => { const o = owners.get(wcId); return o && o.role === 'tab' ? (o.tab.navUrl || o.tab.url) : ''; },
    onUpgrade: (wcId, up, orig) => { const o = owners.get(wcId); if (o && o.role === 'tab') o.tab.upgraded = { up, orig }; },
  });
  aria = new Aria({ binDir: resBin(), dataDir: path.join(root, 'engine'), trackersFile: trackersFile(), getSettings });
  hls = new Hls({ getFolder: () => settings.get('folder') });
  aria.on('update', () => broadcast('downloads', allItems()));
  hls.on('update', () => broadcast('downloads', allItems()));
  tor = new Tor({ binDir: resBin(), dataDir: path.join(root, 'tor-data') });
  tor.on('state', (s) => broadcast('tor', { ...s, available: true }));
  serveComet(session.defaultSession);
  buildMenu(); registerIpc();
  hooks.load((u) => net.fetch(u)).catch(() => {});
  adblock.onChange = (i) => broadcast('adblock', i);
  adblock.load((u, o) => net.fetch(u, o)).catch(() => {});
  if (aria.available()) aria.start().catch((e) => console.error('engine', e.message));

  const splash = (SMOKE || APP_ID) ? null : showSplash();
  const started = Date.now();
  const launchId = webapps.appIdArg(process.argv);
  const gone = uninstallArg(process.argv);
  if (gone && !SMOKE) { silentUninstall(gone).finally(() => { if (splash) splash.destroy(); setTimeout(() => app.quit(), 300); }); return; }
  const open = () => {
    if (launchId) { if (!openAppHere(launchId)) app.quit(); } else startBrowser(urlArg(process.argv));
    if (splash) setTimeout(() => splash.destroy(), 400);
  };
  if (SMOKE) return smoke();
  setInterval(discardIdleTabs, 120000).unref();
  setTimeout(open, launchId ? 0 : Math.max(0, 1600 - (Date.now() - started)));
  app.on('second-instance', (_e, argv) => {
    const gid = uninstallArg(argv); if (gid) { silentUninstall(gid); return; }
    if (APP_ID) { openAppHere(APP_ID); return; } // a web app process only ever shows its own app
    const w = BrowserWindow.getAllWindows().find((x) => ctxs.has(x.id) && !ctxs.get(x.id).app);
    const u = urlArg(argv);
    if (!w) { const c = createWindow('normal'); if (u) newTab(c, u); return; }
    if (w.isMinimized()) w.restore(); w.focus();
    if (u) newTab(ctxs.get(w.id), u);
  });
  app.on('activate', () => { if (![...ctxs.values()].some((c) => !c.app)) createWindow('normal'); });
});

async function smoke() {
  const fail = (m) => { console.log('SMOKE_FAIL ' + m); app.exit(1); };
  setTimeout(() => fail('timeout'), 170000);
  try {
    const c = createWindow('normal');
    await new Promise((r) => setTimeout(r, 5000));
    if (!c.active) return fail('no tab');
    const info = await c.active.view.webContents.executeJavaScript('window.comet && window.comet.invoke("app:info")');
    if (!info || info.version !== VERSION) return fail('app:info ' + JSON.stringify(info));
    const title = await c.active.view.webContents.executeJavaScript('document.title');
    const shots = await c.active.view.webContents.executeJavaScript('document.querySelectorAll(".tile").length');
    const bad = await c.active.view.webContents.executeJavaScript('window.comet.invoke("pw:status")');
    const ap = createWindow('normal', null, { id: 'smoke', name: 'Smoke app', url: 'comet://newtab', profileId: null }); await new Promise((r) => setTimeout(r, 1500));
    console.log('SMOKE_APP tabs=' + ap.tabs.length + ' top=' + topHeight(ap));
    if (ap.tabs.length !== 1) return fail('app window');
    const p = createWindow('private'); await new Promise((r) => setTimeout(r, 2500));
    console.log('SMOKE_INFO ' + JSON.stringify({ title, tiles: shots, vault: bad, engine: aria.available(), tor: tor.available(), privateTabs: p.tabs.length }));
    if (shots < 4) return fail('shortcuts missing');
    if (aria.available()) {
      await aria.start();
      const v = await aria.rpc('aria2.getVersion');
      console.log('SMOKE_ARIA ' + v.version);
      // Real downloads against a local server: a plain file, the same file again (must be renamed), and a torrent that uses the server as its web seed.
      const http = require('http'); const crypto2 = require('crypto'); const os = require('os');
      const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'comet-dl-')); settings.data.folder = tmp;
      const body = crypto2.randomBytes(3 * 1024 * 1024 + 123);
      const srv = http.createServer((rq, rs) => {
        const m = /bytes=(\d+)-(\d*)/.exec(rq.headers.range || '');
        if (m) { const st = +m[1]; const en = m[2] ? +m[2] : body.length - 1; rs.writeHead(206, { 'Content-Range': `bytes ${st}-${en}/${body.length}`, 'Content-Length': en - st + 1, 'Accept-Ranges': 'bytes', 'Content-Type': 'application/octet-stream' }); rs.end(body.subarray(st, en + 1)); }
        else { rs.writeHead(200, { 'Content-Length': body.length, 'Accept-Ranges': 'bytes', 'Content-Type': 'application/octet-stream' }); rs.end(body); }
      });
      await new Promise((r) => srv.listen(0, '127.0.0.1', r)); const hp = srv.address().port;
      const waitDone = async (gid, ms) => { for (let i = 0; i < ms / 250; i++) { const it = aria.list().find((x) => x.gid === gid); if (it && it.status === 'complete') return it; if (it && it.status === 'error') return it; await new Promise((r) => setTimeout(r, 250)); } return aria.list().find((x) => x.gid === gid) || null; };
      const g1 = await aria.addUrl({ url: `http://127.0.0.1:${hp}/sample.bin`, userAgent: 'smoke' });
      const d1 = await waitDone(g1, 30000);
      const ok1 = d1 && d1.status === 'complete' && fs.existsSync(path.join(tmp, 'sample.bin')) && fs.statSync(path.join(tmp, 'sample.bin')).size === body.length;
      console.log('SMOKE_DOWNLOAD ' + (ok1 ? 'ok' : 'FAILED ' + JSON.stringify(d1)));
      if (!ok1) return fail('http download');
      let asked = 0;
      const g2 = await aria.addUrl({ url: `http://127.0.0.1:${hp}/sample.bin`, userAgent: 'smoke', ask: async () => { asked++; return 'again'; } });
      const d2 = await waitDone(g2, 30000);
      const ok2 = asked === 1 && d2 && d2.status === 'complete' && fs.existsSync(path.join(tmp, 'sample (1).bin'));
      console.log('SMOKE_DUPLICATE ' + (ok2 ? 'ok renamed to ' + d2.name : 'FAILED asked=' + asked + ' ' + JSON.stringify(d2)));
      if (!ok2) return fail('duplicate rename');
      // torrent with a web seed (no peers needed)
      const benc = (x) => Array.isArray(x) ? Buffer.concat([Buffer.from('l'), ...x.map(benc), Buffer.from('e')]) : Buffer.isBuffer(x) ? Buffer.concat([Buffer.from(x.length + ':'), x]) : typeof x === 'number' ? Buffer.from('i' + x + 'e') : typeof x === 'string' ? benc(Buffer.from(x)) : Buffer.concat([Buffer.from('d'), ...Object.keys(x).sort().flatMap((k) => [benc(k), benc(x[k])]), Buffer.from('e')]);
      const PL = 262144; const pieces = Buffer.concat(Array.from({ length: Math.ceil(body.length / PL) }, (_, i) => crypto2.createHash('sha1').update(body.subarray(i * PL, (i + 1) * PL)).digest()));
      const tor = benc({ info: { name: 'seeded.bin', length: body.length, 'piece length': PL, pieces }, 'url-list': [`http://127.0.0.1:${hp}/sample.bin`] });
      const g3 = await aria.addTorrentFile(tor);
      let d3 = null; for (let i = 0; i < 160; i++) { d3 = aria.list().find((x) => x.name === 'seeded.bin'); if (d3 && (d3.status === 'complete' || d3.status === 'seeding' || d3.done >= d3.total && d3.total)) break; await new Promise((r) => setTimeout(r, 250)); }
      const ok3 = fs.existsSync(path.join(tmp, 'seeded.bin')) && fs.statSync(path.join(tmp, 'seeded.bin')).size === body.length && d3 && d3.done === d3.total;
      console.log('SMOKE_TORRENT ' + (ok3 ? 'ok' : 'FAILED ' + JSON.stringify(d3)));
      if (!ok3) return fail('torrent download');
      srv.close();
    }
    for (let i = 0; i < 150 && (adblock.state === 'loading' || adblock.updating || !adblock.updated); i++) await new Promise((r) => setTimeout(r, 1000));
    const probe = (u, t) => !!adblock.match(u, 'https://example.com/', t);
    const inf = adblock.info();
    console.log('SMOKE_LISTS ' + JSON.stringify({ state: inf.state, rules: inf.rules, ok: inf.lists.filter((l) => l.ok).map((l) => l.id), failed: inf.lists.filter((l) => l.ok === false).map((l) => l.id), msg: inf.message, err: inf.error }));
    const bl = probe('https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js', 'script');
    console.log('SMOKE_ADBLOCK state=' + adblock.state + ' blocked=' + bl + ' doubleclick=' + probe('https://securepubads.g.doubleclick.net/tag/js/gpt.js', 'script') + ' analytics=' + probe('https://www.google-analytics.com/analytics.js', 'script') + ' news=' + probe('https://example.com/index.html', 'script') + (adblock.error ? ' err=' + adblock.error : ''));
    if (!bl) return fail('ad blocker does not block');
    const css = adblock.domCosmetics('https://example.com/', siteOf, { classes: ['adsbygoogle', 'ad-banner', 'sponsored-ad'], ids: ['ad_banner'], hrefs: [] });
    console.log('SMOKE_COSMETIC len=' + css.length + ' sample=' + css.slice(0, 80).replace(/\s+/g, ' '));
    if (!css) return fail('page-hiding rules do not apply');
    console.log('SMOKE_OK');
    profiles.flushAll(); settings.flush();
    await aria.stop(); app.exit(0);
  } catch (e) { fail(e.message); }
}

app.on('window-all-closed', () => { if (process.platform !== 'darwin') app.quit(); });
let wiped = false;
app.on('before-quit', (e) => {
  try { persistSessions(true); } catch (_) { /* ignore */ }
  if (!wiped && settings.get('clearOnExit')) {
    e.preventDefault(); wiped = true;
    const list = seenSessions;
    Promise.race([Promise.all([...list].map((s) => Promise.all([s.clearStorageData(), s.clearCache(), s.clearAuthCache()]).catch(() => {}))), new Promise((r) => setTimeout(r, 4000))]).finally(() => app.quit());
    return;
  }
 try { profiles.flushAll(); settings.flush(); } catch (_) { /* ignore */ } try { tor.stop(); } catch (_) { /* ignore */ } if (aria) aria.stop().catch(() => {}); });
