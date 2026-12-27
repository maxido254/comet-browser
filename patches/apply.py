def edit(f, pairs):
    s=open(f,encoding='utf-8').read()
    for old,new in pairs:
        assert s.count(old)==1,(old,s.count(old))
        s=s.replace(old,new)
    open(f,'w',encoding='utf-8').write(s)
edit('desktop/src/main/hooks.js',[("  attach(ses) {\n","  attach(ses) {\n    require('./cookietimes').watch(ses);\n")])
edit('desktop/src/main/main.js',[("if (o.cookies) { ","""if (o.cookies && since) { await require('./cookietimes').clearSince(ctx.ses, since); done.push('cookies'); }
    else if (o.cookies) { """)])
edit('desktop/src/ui/static/p-settings.js',[(r"Cookies, site data and saved pages are always cleared for all time, because they don\u2019t keep a date.",r"With a shorter time range, only cookies first set in that time are removed. Other site data is cleared only with All time. Saved pages are always cleared in full.")])
edit('app/src/main/java/com/xdm/app/ui/AiPage.kt',[
('"Ask me anything."','"Type a question, or pick one below."'),
('"No saved chats yet."','"No chats yet."'),
('"Comet AI works offline after the download."','"Download it once, then chat without internet."'),
('"This phone\'s launcher can\'t add shortcuts from here"','"Your home screen app doesn\'t let Comet add this shortcut"'),
])
