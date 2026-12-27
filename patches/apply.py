def edit(f, pairs):
    s=open(f,encoding='utf-8').read()
    for old,new,n in pairs:
        assert s.count(old)==n,(old,s.count(old))
        s=s.replace(old,new)
    open(f,'w',encoding='utf-8').write(s)
M='desktop/src/main/'
edit(M+'main.js',[
("  handle('menu:shield',","""  handle('menu:shield',""",1),
("    Menu.buildFromTemplate([\n      { label: n ? `${n} ads","""    const host = shieldHost(ctx.active && ctx.active.view.webContents.getURL());
    Menu.buildFromTemplate([
      { label: n ? `${n} ads""",1),
("      { label: 'Privacy settings…', click: () => openInternal(ctx, 'comet://settings#privacy') },","""      { label: host ? 'Allow ads on ' + host : 'Allow ads on this site', type: 'checkbox', enabled: !!host && !!settings.get('adblock'), checked: (settings.get('shieldOff') || []).includes(host), click: (mi) => {
        const rest = (settings.get('shieldOff') || []).filter((h) => h !== host);
        settings.set('shieldOff', mi.checked ? [...rest, host] : rest);
        if (ctx.active) ctx.active.view.webContents.reload();
      } },
      { label: 'Privacy settings…', click: () => openInternal(ctx, 'comet://settings#privacy') },""",1),
# pop-up and redirect blocking
("if (!settings.get('adblock') || !adblock.ready ||","if (!shieldOn(tab.url) || !adblock.ready ||",1),
("if (settings.get('adblock') && /^https?:/i.test(url) &&","if (shieldOn(tab.url) && /^https?:/i.test(url) &&",1),
# hidden ad boxes and injected scripts
("o.role !== 'tab' || !settings.get('adblock') || !e.senderFrame","o.role !== 'tab' || !e.senderFrame || !shieldOn(e.sender.getURL())",2),
("const getSettings = () => settings.data;\n","""const getSettings = () => settings.data;
const shieldHost = (u) => { try { const x = new URL(u); return /^https?:$/.test(x.protocol) ? x.hostname.replace(/^www\\./, '') : ''; } catch (_) { return ''; } };
const shieldOn = (u) => !!settings.get('adblock') && !(settings.get('shieldOff') || []).includes(shieldHost(u));
""",1),
])
# network requests
edit(M+'hooks.js',[("} else if (st.adblock) {","""} else if (st.adblock && !(st.shieldOff || []).includes(((u) => { try { return new URL(u).hostname.replace(/^www\\./, ''); } catch (_) { return ''; } })(this.topUrl(d.webContentsId) || d.referrer))) {""",1)])
