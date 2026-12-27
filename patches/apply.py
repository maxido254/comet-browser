import re
def edit(f, pairs):
    s=open(f,encoding='utf-8').read()
    for old,new in pairs:
        assert s.count(old)==1,(old,s.count(old))
        s=s.replace(old,new)
    open(f,'w',encoding='utf-8').write(s)
# Windows: setup installer only
P='desktop/package.json'
s=open(P,encoding='utf-8').read()
s,n=re.subn(r'"nsis",\s*"portable"','"nsis"',s)
assert n==1
open(P,'w',encoding='utf-8').write(s)
T='app/src/main/java/com/xdm/app/browser/BrowserTab.kt'
s=open(T,encoding='utf-8').read()
# reader mode: find the block that holds most of the text
s,n=re.subn(r"  var root = document\.querySelector\('article'\)[^\n]*\n", lambda m: """  var size = function(e){ return e ? e.textContent.trim().length : 0; };
  var score = new Map(), total = 0, best = null;
  document.querySelectorAll('p').forEach(function(p){
    if (p.closest('nav,aside,footer,form')) return;
    var l = size(p), k = p.parentElement; total += l; score.set(k, (score.get(k) || 0) + l);
    if (!best || score.get(k) > score.get(best)) best = k;
  });
  var art = document.querySelector('[itemprop=articleBody]') || document.querySelector('article');
  var root = size(art) > 600 ? art : (best && score.get(best) > total / 2 ? best : document.querySelector('main') || document.body);
""", s)
assert n==1
open(T,'w',encoding='utf-8').write(s)
# pull-to-refresh: not while touching a panel, map or frame
edit(T,[
('    private var savedState: ByteArray? = null\n','''    private var savedState: ByteArray? = null

    /** True when the last touch began on something that scrolls or pans by itself. */
    @Volatile var touchInPanel = false
        private set

    private inner class PullGuard {
        @android.webkit.JavascriptInterface
        fun set(inside: Boolean) { touchInPanel = inside }
    }
'''),
('web.settings.apply {','web.addJavascriptInterface(PullGuard(), "CometPull")\n        web.settings.apply {'),
('val y = pendingScroll\n','''touchInPanel = false
                view.evaluateJavascript(PULL_JS, null)
                val y = pendingScroll
'''),
])
open(T,'a',encoding='utf-8').write('''
private const val PULL_JS = """(function(){
  if (window.__cometPull) return; window.__cometPull = true;
  document.addEventListener('touchstart', function(e){
    var n = e.target, inside = false;
    while (n && n.nodeType === 1 && n !== document.body && n !== document.documentElement) {
      var s = getComputedStyle(n);
      if (s.touchAction === 'none' || n.tagName === 'IFRAME' || (/(auto|scroll)/.test(s.overflowY) && n.scrollHeight > n.clientHeight)) { inside = true; break; }
      n = n.parentElement;
    }
    CometPull.set(inside);
  }, { capture: true, passive: true });
})();"""
''')
edit('app/src/main/java/com/xdm/app/MainActivity.kt',[('tab.web.scrollY > 0 }','tab.web.scrollY > 0 || tab.touchInPanel }')])
