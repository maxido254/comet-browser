'use strict';
const C = window.comet;
const err = (e) => String(e.message || e).replace(/^Error invoking remote method '[^']+': (Error: )?/, '');
async function draw() {
  const st = await C.invoke('pw:status'); const body = $('#body'); const top = $('#st'); body.textContent = ''; top.textContent = '';
  if (st.disabled) { body.append(h('div', { class: 'empty' }, 'Passwords are not saved in private or Tor windows.')); return; }
  const prot = st.mode === 'os' ? 'Protected by your computer’s own secure storage.' : st.mode === 'master' ? 'Protected by your master password.' : 'Choose a master password to start saving passwords.';
  top.append(h('p', { class: 'dim' }, prot));
  if (st.needsSetup || st.locked) {
    const pw = h('input', { class: 'input', type: 'password', placeholder: st.needsSetup ? 'New master password (6+ characters)' : 'Master password', style: 'max-width:320px' });
    const go = async () => { try { if (st.needsSetup) await C.invoke('pw:setupMaster', pw.value); else { const r = await C.invoke('pw:unlock', pw.value); if (!r.ok) return toast('Wrong password'); } draw(); } catch (e) { toast(err(e)); } };
    pw.addEventListener('keydown', (e) => { if (e.key === 'Enter') go(); });
    body.append(h('div', { class: 'row' }, pw, h('button', { class: 'btn', onclick: go }, st.needsSetup ? 'Set password' : 'Unlock')));
    return;
  }
  const site = h('input', { class: 'input', placeholder: 'https://example.com' }); const user = h('input', { class: 'input', placeholder: 'Username' }); const pass = h('input', { class: 'input', type: 'password', placeholder: 'Password' });
  body.append(h('div', { class: 'add' }, site, user, pass, h('button', { class: 'btn', onclick: async () => { try { await C.invoke('pw:add', site.value, user.value, pass.value); draw(); } catch (e) { toast(err(e)); } } }, 'Add')));
  const list = await C.invoke('pw:list');
  if (!list.length) body.append(h('div', { class: 'empty' }, 'No saved passwords yet. When you sign in to a site, Comet will offer to save it.'));
  for (const p of list) {
    const val = h('span', { class: 'mono dim' }, '••••••••'); let shown = false;
    body.append(h('div', { class: 'card row' }, favicon(p.origin, 28), h('div', { class: 'grow' }, h('div', { class: 'ell' }, p.origin.replace(/^https?:\/\//, '')), h('div', { class: 'small dim ell' }, p.user || '(no username)')), val,
      h('button', { class: 'btn ghost sm', onclick: async (e) => { shown = !shown; val.textContent = shown ? await C.invoke('pw:reveal', p.id) : '••••••••'; e.target.textContent = shown ? 'Hide' : 'Show'; } }, 'Show'),
      h('button', { class: 'btn ghost sm', onclick: async () => { await navigator.clipboard.writeText(await C.invoke('pw:reveal', p.id)); toast('Password copied'); } }, 'Copy'),
      h('button', { class: 'btn danger sm', onclick: async () => { await C.invoke('pw:remove', p.id); draw(); } }, 'Delete')));
  }
  if (st.mode === 'master') body.append(h('p', {}, h('button', { class: 'btn ghost sm', onclick: async () => { await C.invoke('pw:lock'); draw(); } }, 'Lock now')));
  else if (st.mode === 'os') body.append(h('p', { class: 'small dim' }, 'You can also protect these with your own master password from Settings.'));
}
draw();
