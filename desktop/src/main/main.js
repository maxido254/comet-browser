'use strict';
const {
  app, BrowserWindow, WebContentsView, Menu, session, protocol, ipcMain, dialog, shell, safeStorage, net, clipboard, screen, webContents, nativeImage, Notification,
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
const { resolveInput, originOf, displayUrl, ENGINES } = require('./nav');
const ft = require('./filetypes');
const webapps = require('./webapps');

const ACCENTS = { space: '#8FD6FF', amber: '#FFC98A', violet: '#B79CFF', mint: '#7EE0B0', rose: '#FF9AA8' };
const TAB_H = 40; const TOOL_H = 46; const INFO_H = 44; const SIDE_W = 260; const VID_H = 150;
let appsStore; let profiles; let settings; let aria; let tor; let hooks; let hls; let adblock;
const ctxs = new Map(); // window id -> ctx
const owners = new Map(); // webContents id -> { ctx, role, tab }
let tabSeq = 1;

const resBin = () => (app.isPackaged ? path.join(process.resourcesPath, 'bin') : path.join(__dirname, '..', '..', 'resources', 'bin'));
const trackersFile = () => (app.isPackaged ? path.join(process.resourcesPath, 'trackers.txt') : path.join(__dirname, '..', '..', 'resources', 'trackers.txt'));
const getSettings = () => settings.data;

async function askDuplicate({ name, sameUrl }) {
  const w = BrowserWindow.getFocusedWindow() || BrowserWindow.getAllWindows()[0];
  const r = await dialog.showMessageBox(w, {
    type: 'question', buttons: ['Download again (rename)', 'Open the existing file', 'Cancel'], defaultId: 0, cancelId: 2,
    title: 'Already downloaded', message: sameUrl ? 'You already downloaded this item.' : 'A file with this name is already there.',
    detail: name + '\n\nDownload it again and Comet will save the new copy with a number added to the name.',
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

const asked = new Map();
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
  ses.setPermissionCheckHandler((wc, perm) => ['fullscreen', 'clipboard-sanitized-write'].includes(perm));
  ses.setPermissionRequestHandler(async (wc, perm, cb, details) => {
    if (['fullscreen', 'clipboard-sanitized-write', 'pointerLock'].includes(perm)) return cb(true);
    if (ses.__cometCtx.kind === 'tor' || !['media', 'geolocation', 'notifications'].includes(perm)) return cb(false);
    const origin = originOf(details.requestingUrl || wc.getURL());
    const key = ses.__cometCtx.id + origin + perm;
    if (asked.has(key)) return cb(asked.get(key));
    const label = { media: 'use your camera or microphone', geolocation: 'know your location', notifications: 'show notifications' }[perm];
    const r = await dialog.showMessageBox(ses.__cometCtx.win, { type: 'question', buttons: ['Allow', 'Block'], defaultId: 1, cancelId: 1, message: `${new URL(origin || 'https://unknown').host} wants to ${label}.` });
    asked.set(key, r.response === 0); cb(r.response === 0);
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
    })().then(afterAdd).catch((err) => dialog.showErrorBox('Download failed', err.message));
  });
}

// ---------- window / tab management ----------
const APP_H = 40;
const iconCache = new Map();
function appIconUrl(a) {
  if (!a.icon) return '';
  try { if (!iconCache.has(a.icon)) iconCache.set(a.icon, 'data:image/png;base64,' + fs.readFileSync(a.icon).toString('base64')); return iconCache.get(a.icon); } catch (_) { return ''; }
}
function topHeight(ctx) { if (ctx.app) return APP_H; return TAB_H + TOOL_H + (ctx.infobar ? INFO_H : 0); }
function layout(ctx) {
  if (!ctx.win || ctx.win.isDestroyed()) return;
  const [w, h] = ctx.win.getContentSize();
  const top = topHeight(ctx);
  if (ctx.topbar) ctx.topbar.setBounds({ x: 0, y: 0, width: w, height: top });
  const left = ctx.sidebarOpen ? SIDE_W : 0;
  const bottom = ctx.videosOpen ? VID_H : 0;
  if (ctx.sidebar) ctx.sidebar.setBounds({ x: 0, y: top, width: SIDE_W, height: Math.max(0, h - top - bottom) });
  if (ctx.dlpopOn) dlpopLayout(ctx);
  if (ctx.videos) ctx.videos.setBounds({ x: left, y: Math.max(top, h - bottom), width: Math.max(0, w - left), height: bottom });
  for (const t of ctx.tabs) {
    if (t === ctx.active) t.view.setBounds({ x: left, y: top, width: Math.max(0, w - left), height: Math.max(0, h - top - bottom) });
    else t.view.setBounds({ x: 0, y: 0, width: 0, height: 0 });
  }
}

function uiView(ctx, name) {
  const view = new WebContentsView({ webPreferences: { preload: PRELOAD, sandbox: true, contextIsolation: true, nodeIntegration: false } });
  owners.set(view.webContents.id, { ctx, role: 'ui' });
  view.setBackgroundColor('#070A11');
  view.webContents.loadURL('comet://ui/' + name);
  return view;
}

function profileInfo(ctx) {
  if (ctx.kind === 'tor') return { id: 'tor', name: 'Tor', color: '#B79CFF' };
  if (ctx.kind === 'private') return { id: 'private', name: 'Private', color: '#B79CFF' };
  const p = profiles.get(ctx.profileId); return p ? { id: p.id, name: p.name, color: p.color } : { id: '?', name: 'Me', color: '#8FD6FF' };
}
function libOf(ctx) { return ctx.kind === 'normal' ? profiles.data(ctx.profileId).lib : null; }
function vaultOf(ctx) { return ctx.kind === 'normal' ? profiles.data(ctx.profileId).vault : null; }

let sessionRestored = false;
function saveSession(ctx) {
  if (ctx.kind !== 'normal' || ctx.app || ctx.closing || !ctx.tabs.length) return;
  clearTimeout(ctx.sesT);
  ctx.sesT = setTimeout(() => {
    if (ctx.closing || !ctx.win || ctx.win.isDestroyed()) return;
    settings.set('session', { profileId: ctx.profileId, urls: ctx.tabs.map((t) => t.url || 'comet://newtab'), active: Math.max(0, ctx.tabs.indexOf(ctx.active)) });
  }, 800);
}
function pushState(ctx) {
  if (!ctx.win || ctx.win.isDestroyed() || !ctx.topbar) return;
  saveSession(ctx);
  const a = ctx.active; const lib = libOf(ctx);
  const url = a ? a.url : '';
  const state = {
    kind: ctx.kind, platform: process.platform, profile: profileInfo(ctx),
    tabs: ctx.tabs.map((t) => ({ id: t.id, title: t.title || 'New Tab', loading: t.loading, favicon: t.favicon, active: t === ctx.active })),
    url: displayUrl(url), secure: /^https:/.test(url), internal: /^comet:/.test(url),
    loading: !!(a && a.loading), canBack: !!(a && a.view.webContents.navigationHistory.canGoBack()), canFwd: !!(a && a.view.webContents.navigationHistory.canGoForward()),
    bookmarked: !!(lib && /^https?:/.test(url) && lib.get('bookmarks').some((b) => b.url === url)),
    canBookmark: !!lib, sidebarOpen: !!ctx.sidebarOpen, videoCount: a ? a.videos.length : 0, blocked: a ? a.blocked : 0, shield: !!settings.get('adblock'), infobar: ctx.infobar,
    appIcon: ctx.app ? appIconUrl(ctx.app) : '', appName: ctx.app ? ctx.app.name : '',
    canInstall: ctx.kind === 'normal' && !ctx.app && /^https?:/.test(url) && !installedFor(url),
    version: VERSION,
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

function newTab(ctx, input, activate = true, lazy = false) {
  const wc = new WebContentsView({ webPreferences: { preload: PRELOAD, sandbox: true, contextIsolation: true, nodeIntegration: false, session: ctx.ses, spellcheck: true } });
  const tab = { id: tabSeq++, view: wc, title: '', url: '', favicon: '', loading: false, videos: [], blocked: 0 };
  const w = wc.webContents;
  owners.set(w.id, { ctx, role: 'tab', tab });
  wc.setBackgroundColor('#070A11');
  // WebRTC must not reveal the real local/VPN-bypassing address.
  w.setWebRTCIPHandlingPolicy(ctx.kind === 'tor' ? 'disable_non_proxied_udp' : 'default_public_interface_only');
  ctx.tabs.push(tab);
  ctx.win.contentView.addChildView(wc);
  const upd = () => pushState(ctx);
  w.on('page-title-updated', (_e, t) => { tab.title = t; upd(); });
  w.on('page-favicon-updated', (_e, f) => { tab.favicon = f[0] || ''; upd(); });
  w.on('did-start-loading', () => { tab.loading = true; upd(); });
  w.on('did-stop-loading', () => { tab.loading = false; tab.url = w.getURL(); if (!tab.title) tab.title = tab.url; upd(); });
  w.on('did-navigate', (_e, url) => { tab.url = url; tab.videos = []; tab.hlsSeen = new Set(); tab.blocked = 0; setTimeout(() => addHistory(ctx, tab), 800); upd(); });
  w.on('did-start-navigation', (e) => { if (e.isMainFrame && !e.isSameDocument) tab.navUrl = e.url; });
  w.on('did-navigate-in-page', (_e, url) => { tab.url = url; upd(); });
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
    if (!settings.get('adblock') || !adblock.ready || !/^https?:/i.test(url)) return false;
    const src = tab.url || undefined;
    if (adblock.match(url, src, 'main_frame') || adblock.match(url, src, 'sub_frame')) { tab.blocked++; pushState(ctx); return true; }
    return false;
  };
  w.on('will-redirect', (e, url, inPlace, isMain) => { if (isMain && adNav(url)) e.preventDefault(); });
  w.on('will-navigate', (e, url) => { if (adNav(url)) { e.preventDefault(); return; } if (/^magnet:/i.test(url)) { e.preventDefault(); offerMagnet(ctx, url); } else if (!/^(https?|comet|file|about|blob|data):/i.test(url)) e.preventDefault(); });
  w.setWindowOpenHandler(({ url }) => {
    if (/^magnet:/i.test(url)) { offerMagnet(ctx, url); return { action: 'deny' }; }
    if (settings.get('adblock') && /^https?:/i.test(url) && (Date.now() - tab.lastInput > 2500 || adNav(url))) { tab.blocked++; pushState(ctx); return { action: 'deny' }; }
    // An installed app keeps sign-in pop-ups ("Continue with Google") as real pop-up windows.
    if (ctx.app && /^https?:/i.test(url)) return { action: 'allow', overrideBrowserWindowOptions: { autoHideMenuBar: true, parent: ctx.win, width: 520, height: 720 } };
    if (/^(https?|comet):/i.test(url)) newTab(ctx, url, true);
    return { action: 'deny' };
  });
  w.on('context-menu', (_e, p) => contextMenu(ctx, tab, p));
  w.on('before-input-event', (e, input) => {
    if (input.type === 'keyDown' && input.key === 'Escape' && tab.loading) w.stop();
  });
  w.on('destroyed', () => owners.delete(w.id));
  if (activate) activateTab(ctx, tab);
  const r = resolveInput(input || 'comet://newtab', settings.get('engine'));
  if (lazy && !activate) { tab.lazyUrl = r.url; tab.url = r.url; try { tab.title = new URL(r.url).hostname; } catch (_) { /* keep empty */ } } // restored tab: loads when first opened, so many tabs do not all start at once
  else if (ctx.kind === 'tor' && !ctx.torReady) tab.pendingUrl = r.url, w.loadURL('comet://torwait');
  else w.loadURL(r.url).catch(() => {});
  return tab;
}

function activateTab(ctx, tab) {
  ctx.active = tab;
  if (tab.lazyUrl) { const u = tab.lazyUrl; tab.lazyUrl = ''; tab.view.webContents.loadURL(u).catch(() => {}); }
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
  ctx.win.contentView.removeChildView(tab.view);
  try { tab.view.webContents.close(); } catch (_) { /* gone */ }
  if (!ctx.tabs.length) return ctx.win.close();
  if (ctx.active === tab) activateTab(ctx, ctx.tabs[Math.min(i, ctx.tabs.length - 1)]);
  else pushState(ctx);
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
  dialog.showMessageBox(ctx.win, { type: 'question', buttons: ['Download', 'Cancel'], defaultId: 0, cancelId: 1, message: 'Download this torrent?', detail: uri.slice(0, 160) }).then((r) => {
    if (r.response === 0) addMagnet(ctx, uri);
  });
}
async function addMagnet(ctx, uri) {
  try { await aria.addMagnet(uri); openInternal(ctx, 'comet://torrents'); } catch (e) { dialog.showErrorBox('Could not start the torrent', e.message); }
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
  if (p.mediaType === 'image' && p.srcURL) tpl.push({ label: 'Open image in new tab', click: () => newTab(ctx, p.srcURL, false) }, { label: 'Save image', click: () => w.downloadURL(p.srcURL) }, { type: 'separator' });
  if (p.mediaType === 'video' && p.srcURL && /^https?:/.test(p.srcURL)) tpl.push({ label: 'Download video', click: () => w.downloadURL(p.srcURL) }, { type: 'separator' });
  if (p.selectionText) tpl.push({ role: 'copy' }, { label: `Search for “${p.selectionText.slice(0, 24)}”`, click: () => newTab(ctx, p.selectionText, false) }, { type: 'separator' });
  if (p.isEditable) tpl.push({ role: 'cut' }, { role: 'copy' }, { role: 'paste' }, { role: 'selectAll' }, { type: 'separator' });
  tpl.push({ label: 'Back', enabled: w.navigationHistory.canGoBack(), click: () => w.navigationHistory.goBack() },
    { label: 'Forward', enabled: w.navigationHistory.canGoForward(), click: () => w.navigationHistory.goForward() },
    { label: 'Reload', click: () => w.reload() }, { type: 'separator' },
    { label: 'Inspect', click: () => w.inspectElement(p.x, p.y) });
  Menu.buildFromTemplate(tpl).popup({ window: ctx.win });
}

function createWindow(kind, profileId, appDef) {
  const id = Math.random().toString(36).slice(2, 8);
  const ctx = { id, kind, profileId: kind === 'normal' ? (profileId || profiles.last().id) : null, tabs: [], active: null, infobar: null, sidebarOpen: false, videosOpen: false, torReady: kind !== 'tor', app: appDef || null };
  if (kind === 'normal') { ctx.ses = session.fromPartition(profiles.partition(ctx.profileId)); profiles.setLast(ctx.profileId); }
  else ctx.ses = session.fromPartition((kind === 'tor' ? 'tor-' : 'private-') + id);
  if (kind === 'tor') ctx.ses.setProxy({ proxyRules: 'socks5://127.0.0.1:1' }).catch(() => {}); // nothing leaks until Tor is ready
  setupSession(ctx.ses, ctx);
  if (kind === 'normal') for (const x of profiles.data(ctx.profileId).lib.get('extensions', [])) ctx.ses.loadExtension(x.path, { allowFileAccess: false }).catch((err) => console.error('extension', x.path, err.message));

  const { width, height } = screen.getPrimaryDisplay().workAreaSize;
  const opts = {
    width: Math.min(1280, width), height: Math.min(820, height), minWidth: 640, minHeight: 420, show: false, backgroundColor: '#070A11',
    title: appDef ? appDef.name : 'Comet', icon: appDef && appDef.icon ? appDef.icon : path.join(__dirname, '..', '..', 'build', 'icon.png'), autoHideMenuBar: true,
  };
  if (process.platform === 'win32') Object.assign(opts, { titleBarStyle: 'hidden', titleBarOverlay: { color: '#0c1220', symbolColor: '#cfe9ff', height: appDef ? APP_H : TAB_H } });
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
  ctx.win.on('close', () => { ctx.closing = true; });
  ctx.win.on('closed', () => {
    ctxs.delete(ctx.win.id);
    for (const t of ctx.tabs) { try { t.view.webContents.close(); } catch (_) { /* gone */ } }
    for (const v of [ctx.topbar, ctx.sidebar, ctx.videos]) if (v) { owners.delete(v.webContents.id); try { v.webContents.close(); } catch (_) { /* gone */ } }
    if (kind !== 'normal') ctx.ses.clearStorageData().catch(() => {});
    if (kind === 'tor' && ![...ctxs.values()].some((c) => c.kind === 'tor')) tor.stop();
  });
  ctx.topbar.webContents.once('did-finish-load', () => {
    layout(ctx);
    if (kind === 'tor') startTorFor(ctx);
    const sv = settings.get('session');
    const back = !sessionRestored && kind === 'normal' && settings.get('restoreTabs') && sv && sv.profileId === ctx.profileId && Array.isArray(sv.urls) ? sv.urls.filter((u) => typeof u === 'string' && /^(https?:|comet:)/i.test(u)).slice(0, 40) : [];
    if (kind === 'normal') sessionRestored = true;
    if (back.length) { back.slice(0, 15).forEach((u) => newTab(ctx, u, false, true)); const t = ctx.tabs[Math.min(Math.max(0, sv.active | 0), ctx.tabs.length - 1)]; if (t) activateTab(ctx, t); }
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
      const o = ctxFor(e); if (!o || o.role !== 'tab' || !settings.get('adblock') || !e.senderFrame) return;
      const res = adblock.cosmetics(e.senderFrame.url, siteOf) || { styles: '', scripts: [] };
      try { if (yt.isYoutube(new URL(e.senderFrame.url).hostname)) res.scripts = [yt.SCRIPT, ...res.scripts]; } catch (_) { /* ignore */ }
      e.returnValue = res;
    } catch (_) { /* leave null */ }
  });
  ipcMain.handle('adblock:dom', (e, d) => {
    try {
      const o = ctxFor(e); if (!o || o.role !== 'tab' || !settings.get('adblock') || !e.senderFrame) return '';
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
  handle('settings:get', () => ({ ...settings.data, accentColor: ACCENTS[settings.get('accent')], accents: ACCENTS, engines: Object.fromEntries(Object.entries(ENGINES).map(([k, v]) => [k, v.name])) }));
  handle('settings:set', (ctx, e, patch) => {
    const bool = (v) => typeof v === 'boolean';
    const ok = { engine: (v) => ENGINES[v], adblock: bool, httpsFirst: bool, stripTracking: bool, gpc: bool, blockThirdPartyCookies: bool, clearOnExit: bool, restoreTabs: bool, accent: (v) => ACCENTS[v], wallpaper: (v) => ['none', 'stars', 'aurora', 'nebula', 'file'].includes(v), connections: (v) => Number.isInteger(v) && v >= 1 && v <= 16,
      simultaneous: (v) => Number.isInteger(v) && v >= 1 && v <= 10 };
    for (const [k, v] of Object.entries(patch || {})) if (ok[k] && ok[k](v)) settings.data[k] = v;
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
    const r = resolveInput(text, settings.get('engine'));
    if (r.type === 'magnet') return addMagnet(ctx, r.url);
    if (ctx.active) { ctx.active.view.webContents.loadURL(r.url).catch(() => {}); ctx.active.view.webContents.focus(); }
  });
  handle('nav:back', (ctx) => ctx.active && ctx.active.view.webContents.navigationHistory.goBack());
  handle('nav:forward', (ctx) => ctx.active && ctx.active.view.webContents.navigationHistory.goForward());
  handle('nav:reload', (ctx) => ctx.active && ctx.active.view.webContents.reload());
  handle('nav:stop', (ctx) => ctx.active && ctx.active.view.webContents.stop());
  handle('nav:home', (ctx, e, url) => { if (ctx.active) ctx.active.view.webContents.loadURL(url).catch(() => {}); });
  handle('nav:copy', (ctx) => { if (ctx.active && /^https?:/.test(ctx.active.url)) clipboard.writeText(ctx.active.url); });
  // bookmarks / history / shortcuts
  handle('bm:toggle', (ctx) => {
    const lib = libOf(ctx); const a = ctx.active; if (!lib || !a || !/^https?:/.test(a.url)) return;
    let b = lib.get('bookmarks');
    if (b.some((x) => x.url === a.url)) b = b.filter((x) => x.url !== a.url); else b.unshift({ url: a.url, title: a.title || a.url, t: Date.now() });
    lib.set('bookmarks', b); pushState(ctx); broadcast('bookmarks', b);
  });
  handle('bm:list', (ctx) => (libOf(ctx) ? libOf(ctx).get('bookmarks') : []));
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
  handle('hist:remove', (ctx, e, url) => { const lib = libOf(ctx); if (lib) lib.set('history', lib.get('history').filter((h) => h.url !== url)); });
  handle('short:list', (ctx) => (libOf(ctx) ? libOf(ctx).get('shortcuts') : require('./profiles').DEFAULT_SHORTCUTS.slice(0, 8)));
  handle('short:add', (ctx, e, title, url) => {
    const lib = libOf(ctx); const r = resolveInput(url, 'duckduckgo');
    if (!lib || !/^https?:/.test(r.url)) return;
    const s = lib.get('shortcuts'); if (!s.some((x) => x.url === r.url)) s.push({ title: String(title || r.url).slice(0, 30), url: r.url });
    lib.set('shortcuts', s);
  });
  handle('short:remove', (ctx, e, url) => { const lib = libOf(ctx); if (lib) lib.set('shortcuts', lib.get('shortcuts').filter((x) => x.url !== url)); });
  // passwords
  handle('pw:status', (ctx) => { const v = vaultOf(ctx); return v ? v.status() : { disabled: true }; });
  handle('pw:list', (ctx) => { const v = vaultOf(ctx); return v && v.ready() ? v.list() : []; });
  handle('pw:reveal', (ctx, e, id) => { const v = vaultOf(ctx); return v ? v.reveal(id) : null; });
  handle('pw:remove', (ctx, e, id) => { const v = vaultOf(ctx); if (v) v.remove(id); });
  handle('pw:setupMaster', (ctx, e, pw) => { vaultOf(ctx).setupMaster(pw); return vaultOf(ctx).status(); });
  handle('pw:unlock', (ctx, e, pw) => ({ ok: vaultOf(ctx).unlock(pw) }));
  handle('pw:lock', (ctx) => { vaultOf(ctx).lock(); });
  handle('pw:add', (ctx, e, origin, user, pass) => { const o = originOf(origin); if (!o) throw new Error('Enter a web address like https://example.com'); vaultOf(ctx).save({ origin: o, user, pass }); });
  handle('infobar:save', (ctx) => {
    const b = ctx.infobar; ctx.infobar = null; layout(ctx); pushState(ctx);
    const v = vaultOf(ctx); if (b && v) { try { v.save(b.cred); } catch (err) { dialog.showErrorBox('Could not save', err.message); } }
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
    const r = resolveInput(t, 'duckduckgo');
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
    const tpl = [
      { label: 'New tab', accelerator: 'CmdOrCtrl+T', click: () => newTab(ctx) },
      { label: 'New window', accelerator: 'CmdOrCtrl+N', click: () => createWindow('normal', ctx.profileId) },
      { label: 'New private window', accelerator: 'CmdOrCtrl+Shift+N', click: () => createWindow('private') },
      { label: 'New Tor window', click: () => createWindow('tor') }, { type: 'separator' },
      { label: 'Bookmarks', enabled: ctx.kind === 'normal', click: () => toggleSidebar(ctx) },
      { label: 'History', enabled: ctx.kind === 'normal', click: () => openInternal(ctx, 'comet://history') },
      { label: 'Downloads', click: () => openInternal(ctx, 'comet://downloads') },
      { label: 'Torrents', click: () => openInternal(ctx, 'comet://torrents') },
      { label: 'Passwords', enabled: ctx.kind === 'normal', click: () => openInternal(ctx, 'comet://passwords') },
      { label: 'Install this site as an app…', enabled: ctx.kind === 'normal' && !ctx.app, click: () => installApp(ctx) }, { type: 'separator' },
      { label: 'Zoom in', click: () => zoom(ctx, 0.5) }, { label: 'Zoom out', click: () => zoom(ctx, -0.5) }, { label: 'Actual size', click: () => zoom(ctx, 0) },
      { label: 'Developer tools', click: () => ctx.active && ctx.active.view.webContents.openDevTools({ mode: 'detach' }) }, { type: 'separator' },
      { label: 'Settings', click: () => openInternal(ctx, 'comet://settings') }, { label: 'About Comet', click: () => openInternal(ctx, 'comet://about') },
      { label: 'Quit', click: () => app.quit() },
    ];
    Menu.buildFromTemplate(tpl).popup({ window: ctx.win, x: Math.round(x), y: Math.round(y) });
  });
  handle('menu:shield', (ctx, e, x, y) => {
    const n = ctx.active ? ctx.active.blocked : 0;
    Menu.buildFromTemplate([
      { label: n ? `${n} ads and trackers blocked on this page` : 'Nothing blocked on this page', enabled: false },
      { type: 'separator' },
      { label: 'Block ads and trackers', type: 'checkbox', checked: !!settings.get('adblock'), click: (mi) => { settings.set('adblock', mi.checked); for (const c of ctxs.values()) pushState(c); } },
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
    const r = await dialog.showMessageBox(ctx.win, { type: 'warning', buttons: ['Delete profile', 'Cancel'], defaultId: 1, cancelId: 1, message: 'Delete this profile?', detail: 'Its bookmarks, history and saved passwords will be removed.' });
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
    if (ctx.app) { // installed apps have no bar for the usual prompt, so ask with a small dialog
      if (st.needsSetup || st.locked || ctx.pwAsking) return;
      ctx.pwAsking = true;
      dialog.showMessageBox(ctx.win, { type: 'question', buttons: ['Save', 'Not now', 'Never for this site'], defaultId: 0, cancelId: 1, message: 'Save password for ' + new URL(origin).host + '?', detail: user ? 'Username: ' + user : '' }).then((r) => {
        ctx.pwAsking = false;
        if (r.response === 0) v.save({ origin, user, pass }); else if (r.response === 2) v.neverFor(origin);
      }).catch(() => { ctx.pwAsking = false; });
      return;
    }
    ctx.infobar = { origin, host: new URL(origin).host, user, cred: { origin, user, pass }, needsSetup: st.needsSetup, locked: st.locked };
    layout(ctx); pushState(ctx);
  });
  ipcMain.handle('pw:fill', (e) => {
    const o = ctxFor(e); if (!o || o.role !== 'tab' || !e.senderFrame || e.senderFrame.parent) return null;
    const v = vaultOf(o.ctx); if (!v || !v.ready()) return null;
    const origin = originOf(e.senderFrame.url); if (!origin || !/^https:/.test(origin)) return null;
    if (originOf(o.tab.view.webContents.getURL()) !== origin) return null;
    const m = v.forOrigin(origin); if (!m.length) return null;
    const pick = m[m.length - 1];
    return { user: pick.user, pass: v.reveal(pick.id) };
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
  if (ctx.kind !== 'normal' || ctx.app || !tab || !/^https?:/.test(tab.url)) { dialog.showMessageBox(ctx.win, { type: 'info', message: 'Open the website first, then choose Install as app.' }); return; }
  const w = tab.view.webContents; let meta = {};
  try { meta = await w.executeJavaScript(META_JS); } catch (_) { /* use defaults */ }
  const start = new URL(tab.url).origin + '/';
  const a = { id: webapps.idFor(start), name: webapps.pickName(meta, start), url: start, profileId: ctx.profileId };
  const ask = await dialog.showMessageBox(ctx.win, { type: 'question', buttons: ['Install', 'Cancel'], defaultId: 0, cancelId: 1, message: `Install ${a.name} as an app?`, detail: 'It gets its own icon on your desktop and in the Start menu, and opens in its own window. It uses the saved passwords and sign-ins of this profile.' });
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
  dialog.showMessageBox(ctx.win, { type: 'info', message: 'Icon updated', detail: 'If the taskbar still shows the old one, unpin and pin the app again.' });
}

// Uninstalling removes the shortcuts, icon files and the app's entry, and (by default) the site's saved data too.
async function uninstallApp(win, id) {
  const a = appsStore.get('apps').find((x) => x.id === id); if (!a) return;
  const r = await dialog.showMessageBox(win, { type: 'question', buttons: ['Uninstall', 'Cancel'], defaultId: 1, cancelId: 1, message: `Uninstall ${a.name}?`, detail: 'Its shortcuts and icon are removed.',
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

function zoom(ctx, d) {
  if (!ctx.active) return; const w = ctx.active.view.webContents;
  w.setZoomLevel(d === 0 ? 0 : Math.max(-3, Math.min(5, w.getZoomLevel() + d)));
}

function buildMenu() {
  const cur = () => { const w = BrowserWindow.getFocusedWindow(); return w ? ctxs.get(w.id) : null; };
  const on = (fn) => () => { const c = cur(); if (c) fn(c); };
  const tpl = [
    { label: 'Comet', submenu: [
      { label: 'New tab', accelerator: 'CmdOrCtrl+T', click: on((c) => newTab(c)) },
      { label: 'New window', accelerator: 'CmdOrCtrl+N', click: on((c) => createWindow('normal', c.profileId)) },
      { label: 'New private window', accelerator: 'CmdOrCtrl+Shift+N', click: on(() => createWindow('private')) },
      { label: 'Close tab', accelerator: 'CmdOrCtrl+W', click: on((c) => c.active && closeTab(c, c.active.id)) },
      { label: 'Focus address bar', accelerator: 'CmdOrCtrl+L', click: on((c) => c.topbar && c.topbar.webContents.send('e:focusUrl')) },
      { label: 'Reload', accelerator: 'CmdOrCtrl+R', click: on((c) => c.active && c.active.view.webContents.reload()) },
      { label: 'Reload', accelerator: 'F5', visible: false, click: on((c) => c.active && c.active.view.webContents.reload()) },
      { label: 'Back', accelerator: 'Alt+Left', click: on((c) => c.active && c.active.view.webContents.navigationHistory.goBack()) },
      { label: 'Forward', accelerator: 'Alt+Right', click: on((c) => c.active && c.active.view.webContents.navigationHistory.goForward()) },
      { label: 'Next tab', accelerator: 'Ctrl+Tab', click: on((c) => { const i = c.tabs.indexOf(c.active); activateTab(c, c.tabs[(i + 1) % c.tabs.length]); }) },
      { label: 'Previous tab', accelerator: 'Ctrl+Shift+Tab', click: on((c) => { const i = c.tabs.indexOf(c.active); activateTab(c, c.tabs[(i - 1 + c.tabs.length) % c.tabs.length]); }) },
      { label: 'Bookmarks', accelerator: 'CmdOrCtrl+Shift+O', click: on((c) => toggleSidebar(c)) },
      { label: 'Add bookmark', accelerator: 'CmdOrCtrl+D', click: on((c) => toggleBookmarkQuick(c)) },
      { label: 'History', accelerator: 'CmdOrCtrl+H', click: on((c) => c.kind === 'normal' && openInternal(c, 'comet://history')) },
      { label: 'Downloads', accelerator: 'CmdOrCtrl+J', click: on((c) => openInternal(c, 'comet://downloads')) },
      { label: 'Full screen', accelerator: 'F11', click: on((c) => c.win.setFullScreen(!c.win.isFullScreen())) },
      { label: 'Developer tools', accelerator: 'F12', click: on((c) => c.active && c.active.view.webContents.toggleDevTools()) },
      { label: 'Zoom in', accelerator: 'CmdOrCtrl+=', click: on((c) => zoom(c, 0.5)) },
      { label: 'Zoom in', accelerator: 'CmdOrCtrl+Plus', visible: false, click: on((c) => zoom(c, 0.5)) },
      { label: 'Zoom out', accelerator: 'CmdOrCtrl+-', click: on((c) => zoom(c, -0.5)) },
      { label: 'Actual size', accelerator: 'CmdOrCtrl+0', click: on((c) => zoom(c, 0)) },
      { role: 'quit' },
    ] },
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
  const s = new BrowserWindow({ width: 440, height: 300, frame: false, resizable: false, show: false, backgroundColor: '#070A11', alwaysOnTop: true, skipTaskbar: true,
    webPreferences: { sandbox: true, contextIsolation: true } });
  s.loadURL('comet://ui/splash'); s.once('ready-to-show', () => s.show());
  return s;
}

// A stray error must never take the whole browser down with a crash dialog.
process.on('uncaughtException', (err) => { try { console.error('uncaught', err && err.stack || err); } catch (_) { /* ignore */ } });
process.on('unhandledRejection', (err) => { try { console.error('unhandled', err && err.stack || err); } catch (_) { /* ignore */ } });

// ---------- start ----------
if (SMOKE) app.disableHardwareAcceleration();
app.whenReady().then(async () => {
  const root = app.getPath('userData');
  settings = new JsonStore(path.join(root, 'settings.json'), {
    engine: 'duckduckgo', adblock: true, httpsFirst: true, stripTracking: true, gpc: true, blockThirdPartyCookies: true, clearOnExit: false, restoreTabs: true, accent: 'space', wallpaper: 'stars', wallpaperFile: '', wallpaperStamp: 0, connections: 16, simultaneous: 5, uploadLimit: '0',
    folder: path.join(app.getPath('downloads'), 'Comet Downloads'),
  });
  fs.mkdirSync(settings.get('folder'), { recursive: true });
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
    if (launchId) { if (!openAppHere(launchId)) app.quit(); } else { const c = createWindow('normal'); const u = urlArg(process.argv); if (u) newTab(c, u); }
    if (splash) setTimeout(() => splash.destroy(), 400);
  };
  if (SMOKE) return smoke();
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
  if (!wiped && settings.get('clearOnExit')) {
    e.preventDefault(); wiped = true;
    const list = seenSessions;
    Promise.race([Promise.all([...list].map((s) => Promise.all([s.clearStorageData(), s.clearCache(), s.clearAuthCache()]).catch(() => {}))), new Promise((r) => setTimeout(r, 4000))]).finally(() => app.quit());
    return;
  }
 try { profiles.flushAll(); settings.flush(); } catch (_) { /* ignore */ } try { tor.stop(); } catch (_) { /* ignore */ } if (aria) aria.stop().catch(() => {}); });
