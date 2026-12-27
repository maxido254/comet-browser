def edit(f, fn):
    s=open(f,encoding='utf-8').read()
    open(f,'w',encoding='utf-8').write(fn(s))
def swap(s,old,new):
    assert s.count(old)==1,old
    return s.replace(old,new)
def host(s):
    a=s.index('private fun WebHost(tab: BrowserTab) {')
    b=s.index('// ---- settings ----',a)
    return s[:a]+'''private fun WebHost(tab: BrowserTab) {
    AndroidView(
        factory = { c ->
            SwipeRefreshLayout(c).apply {
                val frame = FrameLayout(c)
                addView(frame)
                tag = frame
            }
        },
        update = { pull ->
            val container = pull.tag as FrameLayout
            // Only pull when the page is already at its top.
            pull.setOnChildScrollUpCallback { _, _ -> !tab.hasWeb || tab.isStart || tab.web.scrollY > 0 }
            pull.setOnRefreshListener {
                tab.web.reload()
                pull.postDelayed({ pull.isRefreshing = false }, 800)
            }
            if (tab.isStart && !tab.hasWeb) {
                // A home-screen tab has no page yet, so there is nothing to attach.
                container.removeAllViews()
            } else if (container.getChildAt(0) !== tab.web) {
                container.removeAllViews()
                (tab.web.parent as? ViewGroup)?.removeView(tab.web)
                container.addView(
                    tab.web,
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
                )
            }
        },
        onRelease = { (it.tag as FrameLayout).removeAllViews() },
        modifier = Modifier.fillMaxSize(),
    )
}

'''+s[b:]
F='app/src/main/java/com/xdm/app/MainActivity.kt'
edit(F, lambda s: swap(host(s),'import android.view.WindowManager\n','import android.view.WindowManager\nimport androidx.swiperefreshlayout.widget.SwipeRefreshLayout\n'))
edit('app/build.gradle.kts', lambda s: swap(s,'    implementation("androidx.core:core-ktx:1.13.1")\n','    implementation("androidx.core:core-ktx:1.13.1")\n    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")\n'))
