def edit(f, pairs):
    s=open(f,encoding='utf-8').read()
    for old,new in pairs:
        assert old in s,old
        s=s.replace(old,new)
    open(f,'w',encoding='utf-8').write(s)
# PC: lock icon opens site information
edit('desktop/src/main/main.js',[("  handle('menu:shield',","""  handle('menu:site', async (ctx, e, x, y) => {
    const wc = ctx.active && ctx.active.view.webContents; if (!wc) return;
    let u; try { u = new URL(wc.getURL()); } catch (_) { return; }
    if (!/^https?:$/.test(u.protocol)) return;
    const n = (await wc.session.cookies.get({ url: u.href })).length;
    Menu.buildFromTemplate([
      { label: u.hostname, enabled: false },
      { label: u.protocol === 'https:' ? 'Connection is encrypted' : 'Not secure: don\\u2019t enter passwords or card details', enabled: false },
      { label: n === 1 ? '1 cookie for this page' : n + ' cookies for this page', enabled: false },
      { type: 'separator' },
      { label: 'Clear this site\\u2019s data and reload', click: async () => { await wc.session.clearStorageData({ origin: u.origin }); if (!wc.isDestroyed()) wc.reload(); } },
    ]).popup({ window: ctx.win, x: Math.round(x), y: Math.round(y) });
  });
  handle('menu:shield',""")])
open('desktop/src/ui/static/topbar.js','a',encoding='utf-8').write("""
$('#lk').style.cursor = 'pointer';
$('#lk').onclick = (e) => { const r = e.currentTarget.getBoundingClientRect(); C.invoke('menu:site', r.left, r.bottom); };
""")
# Android: plainer wording
U='app/src/main/java/com/xdm/app/ui/'
edit(U+'HomePage.kt',[('"Can\'t load stories right now."','"Stories aren\'t loading. Check your internet and try again."')] if "Can't load stories" in open(U+'HomePage.kt',encoding='utf-8').read() else [])
edit(U+'AiPage.kt',[('"AI model settings"','"Choose your AI"')] if 'AI model settings' in open(U+'AiPage.kt',encoding='utf-8').read() else [])
edit(U+'LibraryPage.kt',[('Then choose Bookmark','then tap Bookmark')] if 'Then choose Bookmark' in open(U+'LibraryPage.kt',encoding='utf-8').read() else [('Open a page, then choose Bookmark in the menu.','Open a page, open the menu and tap Bookmark.')])
