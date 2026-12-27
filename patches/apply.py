def sub(f,old,new):
    s=open(f).read(); assert s.count(old)==1,(f,old); open(f,'w').write(s.replace(old,new))
F='app/src/main/java/com/xdm/app/'
m='desktop/src/main/main.js'
sub(m,"""'Save image', click: () => w.downloadURL(p.srcURL) }, { type: 'separator' });""","""'Save image', click: () => w.downloadURL(p.srcURL) }, { label: 'Copy image', click: () => w.copyImageAt(p.x, p.y) }, { type: 'separator' });""")
sub(m,"""    { label: 'Inspect', click:""","""    { label: 'Save page', enabled: /^https?:/.test(w.getURL()), click: () => w.downloadURL(w.getURL()) },
    { label: 'Print…', click: () => w.print() },
    { label: 'Translate page', enabled: /^https?:/.test(w.getURL()), click: () => { const l = app.getLocale(); newTab(ctx, 'https://translate.google.com/translate?sl=auto&tl=' + encodeURIComponent(l.startsWith('zh') ? l : l.split('-')[0]) + '&u=' + encodeURIComponent(w.getURL())); } },
    { label: 'Select all', click: () => w.selectAll() }, { type: 'separator' },
    { label: 'Inspect', click:""")
t=F+'browser/BrowserTab.kt'
sub(t,"    fun print() {",'''    /** Opens the page through Google Translate, into the phone's language. */
    fun translate() {
        if (!url.startsWith("http")) return
        val locale = java.util.Locale.getDefault()
        val code = if (locale.language == "zh") locale.toLanguageTag() else locale.language
        load("https://translate.google.com/translate?sl=auto&tl=" + code + "&u=" + android.net.Uri.encode(url))
    }

    /** Shows only the article. Running it again reloads the normal page. */
    fun readerMode() {
        _web?.evaluateJavascript(READER_JS, null)
    }

    fun print() {''')
open(t,'a').write('''
private const val READER_JS = """(function(){
  if (document.getElementById('comet-reader')) { location.reload(); return; }
  var root = document.querySelector('article') || document.querySelector('[itemprop=articleBody]') || document.querySelector('main') || document.body;
  var box = document.createElement('div'); box.id = 'comet-reader';
  box.style.cssText = 'max-width:42em;margin:0 auto;padding:20px;font:19px/1.65 serif;color:#222;background:#faf8f3';
  var h = document.createElement('h1'); h.textContent = document.title; box.appendChild(h);
  root.querySelectorAll('h2,h3,p,pre,blockquote,ul,ol,figure,img').forEach(function(n){
    if (n.closest('nav,aside,footer,form')) return;
    var up = n.parentElement.closest('p,pre,blockquote,ul,ol,figure');
    if (up && root.contains(up)) return;
    var c = n.cloneNode(true);
    [c].concat(Array.from(c.querySelectorAll('*'))).forEach(function(e){ e.removeAttribute('style'); e.removeAttribute('class'); });
    if (c.tagName === 'IMG') c.style.maxWidth = '100%';
    c.querySelectorAll('img').forEach(function(i){ i.style.maxWidth = '100%'; });
    box.appendChild(c);
  });
  document.head.querySelectorAll('style,link[rel=stylesheet]').forEach(function(s){ s.remove(); });
  document.body.replaceChildren(box); document.body.style.cssText = 'margin:0;background:#faf8f3'; scrollTo(0,0);
})();"""
''')
c=F+'ui/BrowserChrome.kt'
sub(c,"    val find: () -> Unit,\n","    val find: () -> Unit,\n    val reader: () -> Unit,\n    val translate: () -> Unit,\n")
sub(c,'{ act(a.find) }\n','''{ act(a.find) }
                    MenuRow(Ic.INFO, "Reader mode", null, enabled = !s.isStart) { act(a.reader) }
                    MenuRow(Ic.SEARCH, "Translate page", null, enabled = !s.isStart) { act(a.translate) }
''')
sub(F+'MainActivity.kt',"        find = { onFinding(true) },\n","        find = { onFinding(true) },\n        reader = { tab.readerMode() },\n        translate = { tab.translate() },\n")
