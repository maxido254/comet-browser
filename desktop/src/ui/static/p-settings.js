'use strict';
const C = window.comet;
const err = (e) => String(e.message || e).replace(/^Error invoking remote method '[^']+': (Error: )?/, '');
async function draw() {
  const [s, info] = await Promise.all([C.invoke('settings:get'), C.invoke('app:info')]); const root = $('#root'); root.textContent = '';
  const line = (title, desc, ctl) => h('div', { class: 'line' }, h('div', { class: 'grow' }, h('div', {}, title), desc ? h('div', { class: 'small dim' }, desc) : null), ctl);
  const pick = (key, opts) => h('select', { class: 'input', onchange: async (e) => { await C.invoke('settings:set', { [key]: e.target.value }); draw(); } }, ...Object.entries(opts).map(([k, v]) => h('option', { value: k, selected: k === s[key] }, v)));
  const txt = (key, ph) => h('input', { class: 'input', value: s[key] || '', placeholder: ph, style: 'max-width:260px', onchange: async (e) => { const r = await C.invoke('settings:set', { [key]: e.target.value.trim() }); if ((r[key] || '') !== e.target.value.trim()) toast('That doesn\u2019t look like a web address'); } });
  const sw0 = (key, title, desc) => line(title, desc, h('input', { class: 'switch', type: 'checkbox', checked: s[key], onchange: (e) => C.invoke('settings:set', { [key]: e.target.checked }) }));
  const startup = [line('When Comet starts', '', pick('startup', { continue: 'Pick up where I left off', newtab: 'Open the new tab page', page: 'Open a specific page' }))];
  if (s.startup === 'page') startup.push(line('Page to open', '', txt('startupUrl', 'https://example.com')));
  startup.push(sw0('homeButton', 'Show the Home button', 'Adds a Home button next to reload.'));
  if (s.homeButton) startup.push(line('Home page', 'Leave empty for the new tab page.', txt('homeUrl', 'https://example.com')));
  startup.push(sw0('bookmarksBar', 'Show the bookmarks bar', 'A row of your bookmarks under the address bar. Ctrl+Shift+B turns it on and off.'));
  startup.push(sw0('memorySaver', 'Save memory', 'Tabs you have not looked at for a while go to sleep, and wake up when you click them.'));
  root.append(h('h2', { id: 'startup' }, 'On startup'), h('div', { class: 'card' }, ...startup));
  root.append(h('h2', { id: 'general' }, 'Browsing'), h('div', { class: 'card' },
    line('Search', 'Comet searches with Google.', h('span', { class: 'pill' }, 'Google')),
    sw0('searchSuggestions', 'Show search ideas while I type', 'As you type, the words are sent to Google to suggest searches. Turn this off to keep typing to yourself. Not used in private or Tor windows.'),
    line('Block ads and trackers', info.adblockEngine ? 'Ready. Ads, trackers and page clutter are blocked, and the lists refresh every few days.' : info.adblockCount ? 'A basic list is working (' + info.adblockCount.toLocaleString() + ' sites). The full lists are still on their way.' : 'Getting the block list ready\u2026', h('input', { class: 'switch', type: 'checkbox', checked: s.adblock, onchange: (e) => C.invoke('settings:set', { adblock: e.target.checked }) }))));
  const sw = (key, title, desc) => line(title, desc, h('input', { class: 'switch', type: 'checkbox', checked: s[key], onchange: (e) => C.invoke('settings:set', { [key]: e.target.checked }) }));
  const dots = h('div', { class: 'row' }, ...Object.entries(s.accents).map(([k, c]) => h('button', { title: k, style: `width:26px;height:26px;border-radius:50%;background:${c};border:2px solid ${k === s.accent ? '#fff' : 'transparent'}`, onclick: async () => { await C.invoke('settings:set', { accent: k }); draw(); } })));
  const wpNames = { none: 'Off', stars: 'Stars', aurora: 'Aurora', nebula: 'Nebula', file: 'My video or picture' };
  const wp = h('div', { class: 'row', style: 'flex-wrap:wrap;gap:8px' }, ...Object.entries(wpNames).map(([k, n]) => h('button', { class: 'btn sm ' + (s.wallpaper === k ? '' : 'ghost'), onclick: async () => { if (k === 'file') await C.invoke('settings:wallpaper'); else await C.invoke('settings:set', { wallpaper: k }); draw(); } }, n)));
  root.append(h('h2', {}, 'Appearance'), h('div', { class: 'card' }, line('Pages look', 'Applies to websites that follow your light or dark setting.', pick('colorScheme', { system: 'Same as my computer', dark: 'Dark', light: 'Light' })), line('Accent colour', 'Comet\u2019s menus stay dark. This changes the highlight colour.', dots),
    line('Custom wallpaper', 'Choose your own video, GIF or picture. It plays behind the new tab page.' + (s.wallpaper === 'file' && s.wallpaperFile ? ' Now: ' + s.wallpaperFile.split(/[\\/]/).pop() : ''), wp)));
  // installed sites
  const ap = h('div', { class: 'card' }); root.append(h('h2', { id: 'apps' }, 'Apps'), ap);
  const drawApps = async () => {
    const list = await C.invoke('apps:list'); ap.textContent = '';
    if (!list.length) { ap.append(h('div', { class: 'small dim' }, 'You haven\u2019t added any apps yet. Open a site, then choose "Install this site as an app" in the menu. It gets its own icon and its own window.')); return; }
    for (const a of list) ap.append(h('div', { class: 'line' }, h('div', { class: 'grow' }, a.name, h('div', { class: 'small dim' }, a.url)),
      h('button', { class: 'btn sm', onclick: () => C.invoke('apps:open', a.id) }, 'Open'), h('button', { class: 'btn sm', onclick: async () => { await C.invoke('apps:remove', a.id); drawApps(); } }, 'Remove')));
  };
  drawApps();
  // the person's own filter rules
  const mine = h('textarea', { rows: 6, spellcheck: false, placeholder: '||ads.example.com^\nexample.com##.banner\n*##.sponsored-box', style: 'width:100%;background:var(--surf2);color:var(--fg);border:1px solid var(--line);border-radius:10px;padding:10px;font-family:monospace;font-size:12.5px' });
  const mineMsg = h('span', { class: 'small dim' });
  C.invoke('adblock:custom:get').then((t) => { mine.value = t; });
  root.append(h('h2', { id: 'myfilters' }, 'My filters'), h('div', { class: 'card' },
    h('div', { class: 'small dim', style: 'padding-bottom:8px' }, 'Add your own rules, one per line, in the usual ad-blocker style. "||site.com^" blocks a site and "site.com##.box" hides a box on that site. They work right away.'),
    mine, h('div', { class: 'line' }, mineMsg, h('span', { class: 'grow' }), h('button', { class: 'btn sm', onclick: async () => { const n = await C.invoke('adblock:custom:set', mine.value); mineMsg.textContent = n + ' rules saved and active'; } }, 'Save'))));
  // filter lists (like the Android app's "update rules")
  const fl = h('div', { class: 'card' }); root.append(h('h2', { id: 'filters' }, 'Filter lists'), fl);
  const drawLists = (i) => {
    fl.textContent = '';
    fl.append(h('div', { class: 'line' }, h('div', { class: 'grow' }, i.state === 'ready' ? (i.rules ? i.rules.toLocaleString() + ' rules loaded' : 'Rules loaded') : i.state === 'loading' ? 'Loading rules…' : 'Rules haven\u2019t loaded yet',
      h('div', { class: 'small dim' }, (i.updated ? 'Updated ' + new Date(i.updated).toLocaleString() : 'Not updated yet') + (i.message ? ' · ' + i.message : '') + (i.error && i.state !== 'ready' ? ' · ' + i.error : ''))),
      h('button', { class: 'btn sm', disabled: i.updating, onclick: () => { C.invoke('adblock:update'); } }, i.updating ? 'Updating…' : 'Update now')));
    for (const l of i.lists) fl.append(h('div', { class: 'line' }, h('span', { style: 'width:18px;color:' + (l.ok === false ? 'var(--danger)' : l.ok ? 'var(--ok)' : 'var(--dim)') }, l.ok === false ? '✗' : l.ok ? '✓' : '•'),
      h('div', { class: 'grow' }, l.name), h('span', { class: 'small dim' }, l.rules ? l.rules.toLocaleString() + ' rules' : '')));
    fl.append(h('div', { class: 'small dim', style: 'padding-top:8px' }, 'The lists refresh on their own every few days.'));
  };
  C.invoke('adblock:info').then(drawLists); C.on('adblock', drawLists);
  const conn = h('input', { type: 'range', min: 1, max: 16, value: s.connections }); const connV = h('span', { class: 'pill' }, String(s.connections));
  conn.oninput = () => { connV.textContent = conn.value; }; conn.onchange = () => C.invoke('settings:set', { connections: Number(conn.value) });
  const sim = h('input', { type: 'range', min: 1, max: 10, value: s.simultaneous }); const simV = h('span', { class: 'pill' }, String(s.simultaneous));
  sim.oninput = () => { simV.textContent = sim.value; }; sim.onchange = () => C.invoke('settings:set', { simultaneous: Number(sim.value) });
  const fol = h('span', { class: 'dim small ell', style: 'max-width:300px' }, s.folder);
  root.append(h('h2', {}, 'Downloads'), h('div', { class: 'card' },
    line('Connections per download', 'More connections can make downloads faster. New downloads pick this up.', h('div', { class: 'row' }, conn, connV)),
    line('Downloads at the same time', '', h('div', { class: 'row' }, sim, simV)),
    line('Save to', '', h('div', { class: 'row' }, fol, h('button', { class: 'btn ghost sm', onclick: async () => { fol.textContent = await C.invoke('settings:folder'); } }, 'Change')))));
  // clear browsing data
  const rng = h('select', { class: 'input' }, ...[['hour', 'Last hour'], ['day', 'Last 24 hours'], ['week', 'Last 7 days'], ['month', 'Last 4 weeks'], ['all', 'All time']].map(([k, v]) => h('option', { value: k, selected: k === 'all' }, v)));
  const boxes = {}; const chk = (k, label, on) => { boxes[k] = h('input', { type: 'checkbox', checked: on }); return h('label', { class: 'row small', style: 'gap:8px;padding:3px 0' }, boxes[k], label); };
  const clr = h('div', { class: 'card' },
    h('div', { class: 'line' }, h('div', { class: 'grow' }, 'Time range'), rng),
    h('div', { style: 'padding:8px 0' }, chk('history', 'Browsing history', true), chk('downloads', 'Download list (your files stay)', false), chk('cookies', 'Cookies and site data', true), chk('cache', 'Saved pages and images', true), chk('passwords', 'Saved passwords', false)),
    h('div', { class: 'small dim' }, 'With a shorter time range, only cookies first set in that time are removed. Other site data is cleared only with All time. Saved pages are always cleared in full.'),
    h('div', { class: 'line' }, h('span', { class: 'grow' }), h('button', { class: 'btn sm', onclick: async () => {
      const o = { range: rng.value }; for (const k of Object.keys(boxes)) o[k] = boxes[k].checked;
      if (o.passwords && !confirm('Delete every saved password? This can\u2019t be undone.')) return;
      try { await C.invoke('clear:run', o); toast('Done. All cleared.'); } catch (e) { toast(err(e)); } } }, 'Clear data')));
  root.append(h('h2', { id: 'clear' }, 'Clear browsing data'), clr);
  // what sites may do
  const perms = await C.invoke('perm:list').catch(() => []);
  const pc2 = h('div', { class: 'card' });
  if (!perms.length) pc2.append(h('div', { class: 'small dim' }, 'No sites have been given a yes or no yet. When a site asks to use your camera, microphone or location, your answer is kept here.'));
  for (const p of perms) pc2.append(h('div', { class: 'line' }, h('div', { class: 'grow' }, p.origin.replace(/^https?:\/\//, ''), h('div', { class: 'small dim' }, p.label)),
    h('select', { class: 'input', style: 'max-width:130px', onchange: async (e) => { await C.invoke('perm:set', p.origin, p.name, e.target.value); draw(); } }, ...[['allow', 'Allowed'], ['block', 'Blocked'], ['ask', 'Ask me']].map(([k, v]) => h('option', { value: k, selected: k === p.state }, v)))));
  root.append(h('h2', { id: 'sites' }, 'Site permissions'), pc2);
  root.append(h('h2', {}, 'Default browser'), h('div', { class: 'card' }, line('Make Comet your default browser', 'Links from other apps will open in Comet.', h('button', { class: 'btn sm', onclick: async () => { const ok = await C.invoke('default:set'); toast(ok ? 'Comet is now your default browser' : 'Choose Comet in the window that opened'); } }, 'Make default'))));
  // profiles
  root.append(h('h2', { id: 'profiles' }, 'Profiles'));
  const pc = h('div', { class: 'card' }); root.append(pc);
  for (const p of info.profiles) {
    const name = h('input', { class: 'input', value: p.name, style: 'max-width:200px', onchange: (e) => C.invoke('profile:rename', p.id, e.target.value) });
    pc.append(h('div', { class: 'line' }, h('span', { class: 'sw', style: 'background:' + p.color }), name, h('span', { class: 'grow' }),
      h('button', { class: 'btn ghost sm', onclick: () => C.invoke('profile:open', p.id) }, 'Open'),
      h('button', { class: 'btn danger sm', onclick: async () => { try { if (await C.invoke('profile:remove', p.id)) draw(); } catch (e) { toast(err(e)); } } }, 'Delete')));
  }
  const nn = h('input', { class: 'input', placeholder: 'New profile name', style: 'max-width:220px' });
  pc.append(h('div', { class: 'line' }, nn, h('button', { class: 'btn sm', onclick: async () => { await C.invoke('profile:create', nn.value || 'Profile'); draw(); } }, 'Add profile')));
  // privacy
  const st = await C.invoke('pw:status').catch(() => ({ disabled: true }));
  root.append(h('h2', { id: 'privacy' }, 'Privacy and security'));
  const pv = h('div', { class: 'card' });
  pv.append(line('Passwords', st.disabled ? 'Passwords aren\u2019t saved in this kind of window' : st.mode === 'os' ? 'Protected by your computer\u2019s secure storage' : st.mode === 'master' ? 'Protected by your master password' : 'Choose a master password to get started',
    st.disabled ? null : h('button', { class: 'btn ghost sm', onclick: () => C.invoke('nav:go', 'comet://passwords') }, 'Open')));
  if (!st.disabled && st.mode === 'os') {
    const mp = h('input', { class: 'input', type: 'password', placeholder: 'Master password (optional)', style: 'max-width:240px' });
    pv.append(line('Use a master password instead', 'Adds a password of your own on top of your computer\u2019s secure storage.', h('div', { class: 'row' }, mp, h('button', { class: 'btn ghost sm', onclick: async () => { try { await C.invoke('pw:setupMaster', mp.value); toast('Master password is set'); draw(); } catch (e) { toast(err(e)); } } }, 'Set'))));
  }
  pv.append(sw('httpsFirst', 'Use secure connections first', 'Opens a site in its safer, private version whenever it has one.'),
    sw('stripTracking', 'Remove tracking from links', 'Trims the tracking bits that get tacked onto links.'),
    sw('gpc', 'Ask sites not to track or sell my data', 'Tells websites you would rather not be tracked.'),
    sw('blockThirdPartyCookies', 'Block third-party cookies', 'Keeps ad companies from following you from site to site. A few "sign in with\u2026" buttons may stop working.'),
    sw('clearOnExit', 'Clear cookies and site data when Comet closes', 'A fresh start every time. You\u2019ll be signed out of sites, including your installed apps. Saved passwords and downloads stay.'));
  pv.append(line('Tor window', info.torAvailable ? 'Sends everything in that window through the Tor network for extra privacy.' : 'Tor isn\u2019t part of this version of Comet.', h('button', { class: 'btn ghost sm', disabled: !info.torAvailable, onclick: () => C.invoke('win:new', 'tor') }, 'Open')));
  root.append(pv);
  const exts = await C.invoke('ext:list').catch(() => null);
  if (exts) {
    root.append(h('h2', {}, 'Extensions (experimental)'));
    const ec = h('div', { class: 'card' }); root.append(ec);
    ec.append(h('p', { class: 'small dim', style: 'margin:0 0 8px' }, 'You can add a Chrome extension from a folder on your computer. Comet only supports part of what extensions can do, so some won\u2019t work, and they don\u2019t have a toolbar button yet. Only add ones you trust.'));
    for (const x of exts) ec.append(h('div', { class: 'line' }, h('div', { class: 'grow' }, x.name + ' ' + x.version, h('div', { class: 'small dim ell' }, x.path)), h('button', { class: 'btn danger sm', onclick: async () => { await C.invoke('ext:remove', x.path); draw(); } }, 'Remove')));
    ec.append(h('button', { class: 'btn ghost sm', onclick: async () => { try { await C.invoke('ext:add'); draw(); } catch (e) { toast(err(e)); } } }, 'Add extension folder…'));
  }
  if (location.hash) { const t = document.getElementById(location.hash.slice(1)); if (t) t.scrollIntoView(); }
}
draw();
