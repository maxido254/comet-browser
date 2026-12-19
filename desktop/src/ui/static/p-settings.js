'use strict';
const C = window.comet;
const err = (e) => String(e.message || e).replace(/^Error invoking remote method '[^']+': (Error: )?/, '');
async function draw() {
  const [s, info] = await Promise.all([C.invoke('settings:get'), C.invoke('app:info')]); const root = $('#root'); root.textContent = '';
  const line = (title, desc, ctl) => h('div', { class: 'line' }, h('div', { class: 'grow' }, h('div', {}, title), desc ? h('div', { class: 'small dim' }, desc) : null), ctl);
  const eng = h('select', { class: 'input', onchange: (e) => C.invoke('settings:set', { engine: e.target.value }) }, ...Object.entries(s.engines).map(([k, v]) => h('option', { value: k, selected: k === s.engine }, v)));
  root.append(h('h2', { id: 'general' }, 'Browsing'), h('div', { class: 'card' },
    line('Search engine', '', eng),
    line('Block ads and trackers', info.adblockEngine ? 'Full filter lists loaded: ads, trackers and page cleanup, refreshed every few days' : info.adblockCount ? 'Basic list active (' + info.adblockCount.toLocaleString() + ' sites). The full lists are still loading.' : 'The block list is still loading', h('input', { class: 'switch', type: 'checkbox', checked: s.adblock, onchange: (e) => C.invoke('settings:set', { adblock: e.target.checked }) }))));
  const sw = (key, title, desc) => line(title, desc, h('input', { class: 'switch', type: 'checkbox', checked: s[key], onchange: (e) => C.invoke('settings:set', { [key]: e.target.checked }) }));
  const dots = h('div', { class: 'row' }, ...Object.entries(s.accents).map(([k, c]) => h('button', { title: k, style: `width:26px;height:26px;border-radius:50%;background:${c};border:2px solid ${k === s.accent ? '#fff' : 'transparent'}`, onclick: async () => { await C.invoke('settings:set', { accent: k }); draw(); } })));
  const wpNames = { none: 'Off', stars: 'Stars', aurora: 'Aurora', nebula: 'Nebula', file: 'My video or picture' };
  const wp = h('div', { class: 'row', style: 'flex-wrap:wrap;gap:8px' }, ...Object.entries(wpNames).map(([k, n]) => h('button', { class: 'btn sm ' + (s.wallpaper === k ? '' : 'ghost'), onclick: async () => { if (k === 'file') await C.invoke('settings:wallpaper'); else await C.invoke('settings:set', { wallpaper: k }); draw(); } }, n)));
  root.append(h('h2', {}, 'Appearance'), h('div', { class: 'card' }, line('Accent colour', 'Comet stays dark; this changes the highlight colour.', dots),
    line('Custom wallpaper', 'Pick your own video (mp4, webm), GIF or picture. It plays behind the new tab page.' + (s.wallpaper === 'file' && s.wallpaperFile ? ' Now: ' + s.wallpaperFile.split(/[\\/]/).pop() : ''), wp)));
  // installed sites
  const ap = h('div', { class: 'card' }); root.append(h('h2', { id: 'apps' }, 'Apps'), ap);
  const drawApps = async () => {
    const list = await C.invoke('apps:list'); ap.textContent = '';
    if (!list.length) { ap.append(h('div', { class: 'small dim' }, 'No apps yet. Open a site, then choose menu > Install this site as an app. It gets its own icon on your desktop and opens in its own window.')); return; }
    for (const a of list) ap.append(h('div', { class: 'line' }, h('div', { class: 'grow' }, a.name, h('div', { class: 'small dim' }, a.url)),
      h('button', { class: 'btn sm', onclick: () => C.invoke('apps:open', a.id) }, 'Open'), h('button', { class: 'btn sm', onclick: async () => { await C.invoke('apps:remove', a.id); drawApps(); } }, 'Remove')));
  };
  drawApps();
  // the person's own filter rules
  const mine = h('textarea', { rows: 6, spellcheck: false, placeholder: '||ads.example.com^\nexample.com##.banner\n*##.sponsored-box', style: 'width:100%;background:var(--surf2);color:var(--fg);border:1px solid var(--line);border-radius:10px;padding:10px;font-family:monospace;font-size:12.5px' });
  const mineMsg = h('span', { class: 'small dim' });
  C.invoke('adblock:custom:get').then((t) => { mine.value = t; });
  root.append(h('h2', { id: 'myfilters' }, 'My filters'), h('div', { class: 'card' },
    h('div', { class: 'small dim', style: 'padding-bottom:8px' }, 'Add your own rules, one per line, in the usual ad-blocker format: "||site.com^" blocks a site, "site.com##.box" hides an element on that site. They apply straight away.'),
    mine, h('div', { class: 'line' }, mineMsg, h('span', { class: 'grow' }), h('button', { class: 'btn sm', onclick: async () => { const n = await C.invoke('adblock:custom:set', mine.value); mineMsg.textContent = n + ' rules saved and active'; } }, 'Save'))));
  // filter lists (like the Android app's "update rules")
  const fl = h('div', { class: 'card' }); root.append(h('h2', { id: 'filters' }, 'Filter lists'), fl);
  const drawLists = (i) => {
    fl.textContent = '';
    fl.append(h('div', { class: 'line' }, h('div', { class: 'grow' }, i.state === 'ready' ? (i.rules ? i.rules.toLocaleString() + ' rules loaded' : 'Rules loaded') : i.state === 'loading' ? 'Loading rules…' : 'Rules are not loaded yet',
      h('div', { class: 'small dim' }, (i.updated ? 'Updated ' + new Date(i.updated).toLocaleString() : 'Not updated yet') + (i.message ? ' · ' + i.message : '') + (i.error && i.state !== 'ready' ? ' · ' + i.error : ''))),
      h('button', { class: 'btn sm', disabled: i.updating, onclick: () => { C.invoke('adblock:update'); } }, i.updating ? 'Updating…' : 'Update now')));
    for (const l of i.lists) fl.append(h('div', { class: 'line' }, h('span', { style: 'width:18px;color:' + (l.ok === false ? 'var(--danger)' : l.ok ? 'var(--ok)' : 'var(--dim)') }, l.ok === false ? '✗' : l.ok ? '✓' : '•'),
      h('div', { class: 'grow' }, l.name), h('span', { class: 'small dim' }, l.rules ? l.rules.toLocaleString() + ' rules' : '')));
    fl.append(h('div', { class: 'small dim', style: 'padding-top:8px' }, 'Lists refresh by themselves every few days.'));
  };
  C.invoke('adblock:info').then(drawLists); C.on('adblock', drawLists);
  const conn = h('input', { type: 'range', min: 1, max: 16, value: s.connections }); const connV = h('span', { class: 'pill' }, String(s.connections));
  conn.oninput = () => { connV.textContent = conn.value; }; conn.onchange = () => C.invoke('settings:set', { connections: Number(conn.value) });
  const sim = h('input', { type: 'range', min: 1, max: 10, value: s.simultaneous }); const simV = h('span', { class: 'pill' }, String(s.simultaneous));
  sim.oninput = () => { simV.textContent = sim.value; }; sim.onchange = () => C.invoke('settings:set', { simultaneous: Number(sim.value) });
  const fol = h('span', { class: 'dim small ell', style: 'max-width:300px' }, s.folder);
  root.append(h('h2', {}, 'Downloads'), h('div', { class: 'card' },
    line('Connections per download', 'More connections can be faster. Changes apply to new downloads.', h('div', { class: 'row' }, conn, connV)),
    line('Downloads at the same time', '', h('div', { class: 'row' }, sim, simV)),
    line('Save to', '', h('div', { class: 'row' }, fol, h('button', { class: 'btn ghost sm', onclick: async () => { fol.textContent = await C.invoke('settings:folder'); } }, 'Change')))));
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
  pv.append(line('Passwords', st.disabled ? 'Not available in this window' : st.mode === 'os' ? 'Locked with your computer’s secure storage' : st.mode === 'master' ? 'Locked with your master password' : 'Set a master password to start',
    st.disabled ? null : h('button', { class: 'btn ghost sm', onclick: () => C.invoke('nav:go', 'comet://passwords') }, 'Open')));
  if (!st.disabled && st.mode === 'os') {
    const mp = h('input', { class: 'input', type: 'password', placeholder: 'Master password (optional)', style: 'max-width:240px' });
    pv.append(line('Use a master password instead', 'Adds your own password on top of the computer’s secure storage.', h('div', { class: 'row' }, mp, h('button', { class: 'btn ghost sm', onclick: async () => { try { await C.invoke('pw:setupMaster', mp.value); toast('Master password set'); draw(); } catch (e) { toast(err(e)); } } }, 'Set'))));
  }
  pv.append(sw('httpsFirst', 'Use secure connections first', 'Opens http:// sites over https:// when they support it.'),
    sw('stripTracking', 'Remove tracking from links', 'Strips things like utm_ and fbclid from addresses.'),
    sw('gpc', 'Ask sites not to track or sell my data', 'Sends the Global Privacy Control and Do Not Track signals.'),
    sw('blockThirdPartyCookies', 'Block third-party cookies', 'Stops ad networks following you across sites. Some sign-in buttons on other sites may stop working.'),
    sw('restoreTabs', 'Reopen my tabs when Comet starts', 'Picks up where you left off, so you do not need to go back through history.'),
    sw('clearOnExit', 'Clear cookies and site data when Comet closes', 'Like a fresh start each time. You will be signed out of sites, including installed web apps. Saved passwords and downloads are kept.'));
  pv.append(line('Tor window', info.torAvailable ? 'Sends the window’s traffic through the Tor network.' : 'The Tor program is not included in this build.', h('button', { class: 'btn ghost sm', disabled: !info.torAvailable, onclick: () => C.invoke('win:new', 'tor') }, 'Open')));
  root.append(pv);
  const exts = await C.invoke('ext:list').catch(() => null);
  if (exts) {
    root.append(h('h2', {}, 'Extensions (experimental)'));
    const ec = h('div', { class: 'card' }); root.append(ec);
    ec.append(h('p', { class: 'small dim', style: 'margin:0 0 8px' }, 'You can load an unpacked Chrome extension from a folder. Only part of the Chrome extension system is supported, so many extensions will not work, and they have no toolbar button yet. Only add extensions you trust.'));
    for (const x of exts) ec.append(h('div', { class: 'line' }, h('div', { class: 'grow' }, x.name + ' ' + x.version, h('div', { class: 'small dim ell' }, x.path)), h('button', { class: 'btn danger sm', onclick: async () => { await C.invoke('ext:remove', x.path); draw(); } }, 'Remove')));
    ec.append(h('button', { class: 'btn ghost sm', onclick: async () => { try { await C.invoke('ext:add'); draw(); } catch (e) { toast(err(e)); } } }, 'Add extension folder…'));
  }
  if (location.hash) { const t = document.getElementById(location.hash.slice(1)); if (t) t.scrollIntoView(); }
}
draw();
