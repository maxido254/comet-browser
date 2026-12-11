'use strict';
const C = window.comet;
const err = (e) => String(e.message || e).replace(/^Error invoking remote method '[^']+': (Error: )?/, '');
async function draw() {
  const [s, info] = await Promise.all([C.invoke('settings:get'), C.invoke('app:info')]); const root = $('#root'); root.textContent = '';
  const line = (title, desc, ctl) => h('div', { class: 'line' }, h('div', { class: 'grow' }, h('div', {}, title), desc ? h('div', { class: 'small dim' }, desc) : null), ctl);
  const eng = h('select', { class: 'input', onchange: (e) => C.invoke('settings:set', { engine: e.target.value }) }, ...Object.entries(s.engines).map(([k, v]) => h('option', { value: k, selected: k === s.engine }, v)));
  root.append(h('h2', { id: 'general' }, 'Browsing'), h('div', { class: 'card' },
    line('Search engine', '', eng),
    line('Block ads and trackers', info.adblockCount ? info.adblockCount.toLocaleString() + ' known ad and tracker sites' : 'The block list is still loading', h('input', { class: 'switch', type: 'checkbox', checked: s.adblock, onchange: (e) => C.invoke('settings:set', { adblock: e.target.checked }) }))));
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
  pv.append(line('Tor window', info.torAvailable ? 'Sends the window’s traffic through the Tor network.' : 'The Tor program is not included in this build.', h('button', { class: 'btn ghost sm', disabled: !info.torAvailable, onclick: () => C.invoke('win:new', 'tor') }, 'Open')));
  root.append(pv);
  if (location.hash) { const t = document.getElementById(location.hash.slice(1)); if (t) t.scrollIntoView(); }
}
draw();
