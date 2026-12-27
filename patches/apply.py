def edit(f, pairs):
    s=open(f,encoding='utf-8').read()
    for old,new in pairs:
        assert s.count(old)==1,(old,s.count(old))
        s=s.replace(old,new)
    open(f,'w',encoding='utf-8').write(s)
M='desktop/src/main/'
# "last hour" (and other ranges) for the download list
edit(M+'main.js',[('hls.clearFinished(); await aria.clearFinished();','hls.clearFinished(since); await aria.clearFinished(since);')])
edit(M+'hls.js',[
("push() { this.emit('update'); }","push() { for (const it of this.items.values()) if ((it.pub.status === 'complete' || it.pub.status === 'error') && !it.pub.finished) it.pub.finished = Date.now(); this.emit('update'); }"),
("clearFinished() { for (const [id, it] of this.items) if (it.pub.status === 'complete' || it.pub.status === 'error') this.items.delete(id);","clearFinished(since = 0) { for (const [id, it] of this.items) if ((it.pub.status === 'complete' || it.pub.status === 'error') && (!since || it.pub.finished >= since)) this.items.delete(id);"),
])
edit(M+'aria.js',[
("async clearFinished() { await this.rpc('aria2.purgeDownloadResult'); }","""async clearFinished(since = 0) {
    if (!since) return this.rpc('aria2.purgeDownloadResult');
    for (const [gid, at] of this.doneAt || []) if (at >= since) { try { await this.rpc('aria2.removeDownloadResult', [gid]); } catch (_) { /* already gone */ } this.doneAt.delete(gid); }
  }"""),
("    for (const x of list) { const m = this.meta.get(x.gid);","""    for (const x of list) if ((x.status === 'complete' || x.status === 'error') && !(this.doneAt || (this.doneAt = new Map())).has(x.gid)) this.doneAt.set(x.gid, Date.now());
    for (const x of list) { const m = this.meta.get(x.gid);"""),
])
# Windows installer: list Comet as a web browser under Default apps
open('desktop/build/installer.nsh','w',encoding='utf-8').write(r'''!macro customInstall
  WriteRegStr SHCTX "Software\Classes\CometHTML" "" "Comet web page"
  WriteRegStr SHCTX "Software\Classes\CometHTML\DefaultIcon" "" "$INSTDIR\${APP_EXECUTABLE_FILENAME},0"
  WriteRegStr SHCTX "Software\Classes\CometHTML\shell\open\command" "" '"$INSTDIR\${APP_EXECUTABLE_FILENAME}" "%1"'
  WriteRegStr SHCTX "Software\Clients\StartMenuInternet\Comet" "" "Comet"
  WriteRegStr SHCTX "Software\Clients\StartMenuInternet\Comet\DefaultIcon" "" "$INSTDIR\${APP_EXECUTABLE_FILENAME},0"
  WriteRegStr SHCTX "Software\Clients\StartMenuInternet\Comet\shell\open\command" "" '"$INSTDIR\${APP_EXECUTABLE_FILENAME}"'
  WriteRegStr SHCTX "Software\Clients\StartMenuInternet\Comet\Capabilities" "ApplicationName" "Comet"
  WriteRegStr SHCTX "Software\Clients\StartMenuInternet\Comet\Capabilities" "ApplicationDescription" "Comet web browser"
  WriteRegStr SHCTX "Software\Clients\StartMenuInternet\Comet\Capabilities\URLAssociations" "http" "CometHTML"
  WriteRegStr SHCTX "Software\Clients\StartMenuInternet\Comet\Capabilities\URLAssociations" "https" "CometHTML"
  WriteRegStr SHCTX "Software\RegisteredApplications" "Comet" "Software\Clients\StartMenuInternet\Comet\Capabilities"
!macroend

!macro customUnInstall
  DeleteRegKey SHCTX "Software\Classes\CometHTML"
  DeleteRegKey SHCTX "Software\Clients\StartMenuInternet\Comet"
  DeleteRegValue SHCTX "Software\RegisteredApplications" "Comet"
!macroend
''')
