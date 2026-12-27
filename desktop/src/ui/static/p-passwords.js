'use strict';
const C = window.comet;
const err = (e) => String(e.message || e).replace(/^Error invoking remote method '[^']+': (Error: )?/, '');
async function draw() {
  const st = await C.invoke('pw:status'); const body = $('#body'); const top = $('#st'); body.textContent = ''; top.textContent = '';
  if (st.disabled) { body.append(h('div', { class: 'empty' }, 'Passwords aren\u2019t saved in private or Tor windows. Open a regular window to see yours.')); return; }
  const prot = st.mode === 'os' ? 'Kept safe by your computer\u2019s own secure storage.' : st.mode === 'master' ? 'Protected by your master password.' : 'Choose a master password and Comet can start saving passwords for you.';
  top.append(h('p', { class: 'dim' }, prot));
  if (st.needsSetup || st.locked) {
    const pw = h('input', { class: 'input', type: 'password', placeholder: st.needsSetup ? 'Pick a master password (6 or more characters)' : 'Master password', style: 'max-width:320px' });
    const go = async () => { try { if (st.needsSetup) await C.invoke('pw:setupMaster', pw.value); else { const r = await C.invoke('pw:unlock', pw.value); if (!r.ok) return toast('That password didn\u2019t match. Try again.'); } draw(); } catch (e) { toast(err(e)); } };
    pw.addEventListener('keydown', (e) => { if (e.key === 'Enter') go(); });
    body.append(h('div', { class: 'row' }, pw, h('button', { class: 'btn', onclick: go }, st.needsSetup ? 'Set password' : 'Unlock')));
    return;
  }
  const site = h('input', { class: 'input', placeholder: 'https://example.com' }); const user = h('input', { class: 'input', placeholder: 'Username' }); const pass = h('input', { class: 'input', type: 'password', placeholder: 'Password' });
  body.append(h('div', { class: 'add' }, site, user, pass, h('button', { class: 'btn', onclick: async () => { try { await C.invoke('pw:add', site.value, user.value, pass.value); draw(); } catch (e) { toast(err(e)); } } }, 'Add')));
  const all = await C.invoke('pw:list');
  const q = h('input', { class: 'input', placeholder: 'Search passwords', style: 'max-width:260px', value: window.__pwq || '', oninput: (e) => { window.__pwq = e.target.value; drawList(); } });
  const tools = h('div', { class: 'row', style: 'margin:0 0 14px;flex-wrap:wrap;gap:8px' }, q, h('span', { class: 'grow' }),
    h('button', { class: 'btn ghost sm', onclick: async () => { try { const r = await C.invoke('pw:import'); if (r.ok) { toast(r.added ? r.added + ' passwords added' : 'Nothing new to add'); draw(); } } catch (e) { toast(err(e)); } } }, 'Import…'),
    h('button', { class: 'btn ghost sm', onclick: async () => { try { const r = await C.invoke('pw:export'); if (r.ok) toast('Saved ' + r.count + ' passwords to your file'); } catch (e) { toast(err(e)); } } }, 'Export…'));
  body.append(tools); const holder = h('div'); body.append(holder);
  const drawList = () => {
    holder.textContent = '';
    const s2 = (window.__pwq || '').toLowerCase(); const list = all.filter((p) => !s2 || p.origin.toLowerCase().includes(s2) || (p.user || '').toLowerCase().includes(s2));
    if (!all.length) holder.append(h('div', { class: 'empty' }, 'Nothing saved yet. When you sign in to a website, Comet will offer to remember it for you.'));
    else if (!list.length) holder.append(h('div', { class: 'empty' }, 'No matches.'));
    for (const p of list) {
    const val = h('span', { class: 'mono dim' }, '••••••••'); let shown = false;
    holder.append(h('div', { class: 'card row' }, favicon(p.origin, 28), h('div', { class: 'grow' }, h('div', { class: 'ell' }, p.origin.replace(/^https?:\/\//, '')), h('div', { class: 'small dim ell' }, p.user || '(no username)')), val,
      h('button', { class: 'btn ghost sm', onclick: async (e) => { shown = !shown; val.textContent = shown ? await C.invoke('pw:reveal', p.id) : '••••••••'; e.target.textContent = shown ? 'Hide' : 'Show'; } }, 'Show'),
      h('button', { class: 'btn ghost sm', onclick: async () => { await navigator.clipboard.writeText(await C.invoke('pw:reveal', p.id)); toast('Password copied'); } }, 'Copy'),
      h('button', { class: 'btn danger sm', onclick: async () => { if (!confirm('Remove the saved password for ' + p.origin.replace(/^https?:\/\//, '') + '?')) return; await C.invoke('pw:remove', p.id); draw(); } }, 'Remove')));
    }
  };
  drawList();
  const never = await C.invoke('pw:never:list').catch(() => []);
  if (never.length) { body.append(h('h2', {}, 'Sites you chose not to save for')); for (const o of never) body.append(h('div', { class: 'card row' }, h('div', { class: 'grow ell' }, String(o).replace(/^https?:\/\//, '')), h('button', { class: 'btn ghost sm', onclick: async () => { await C.invoke('pw:never:remove', o); draw(); } }, 'Ask me again'))); }
  if (st.mode === 'master') body.append(h('p', {}, h('button', { class: 'btn ghost sm', onclick: async () => { await C.invoke('pw:lock'); draw(); } }, 'Lock now')));
  else if (st.mode === 'os') body.append(h('p', { class: 'small dim' }, 'Want extra protection? You can add a master password in Settings.'));
}
draw();
