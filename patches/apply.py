A='app/src/main/'
J=A+'java/com/xdm/app/'
def edit(f, pairs):
    s=open(f,encoding='utf-8').read()
    for old,new in pairs:
        assert s.count(old)==1,old
        s=s.replace(old,new)
    open(f,'w',encoding='utf-8').write(s)
# scroll restore limits
edit(J+'browser/BrowserTab.kt',[
('if (y > 0) view.postDelayed({ view.scrollTo(0, y) }, 400)','if (y > 0) restoreScroll(view, y, 20, view.scrollY)'),
('100_000','1_000_000'),
('    fun writeState(','''    /** Keeps trying while the page is still growing. Stops as soon as the person scrolls. */
    private fun restoreScroll(v: WebView, y: Int, tries: Int, last: Int) {
        v.postDelayed({
            if (_web === v && v.scrollY == last) {
                v.scrollTo(0, y)
                if (v.scrollY < y - 20 && tries > 0) restoreScroll(v, y, tries - 1, v.scrollY)
            }
        }, 500)
    }

    fun writeState('''),
])
# picture-in-picture for fullscreen video
edit(A+'AndroidManifest.xml',[('android:launchMode="singleTask"','android:launchMode="singleTask"\n            android:supportsPictureInPicture="true"')])
edit(J+'MainActivity.kt',[('    override fun onStop() {','''    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (host.customView != null && packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            try { enterPictureInPictureMode(android.app.PictureInPictureParams.Builder().build()) } catch (_: Exception) { }
        }
    }

    override fun onStop() {''')])
# bookmark folders
edit(J+'Library.kt',[
('val time: Long = 0L)','val time: Long = 0L, val folder: String = "")'),
('o.optLong("time"))','o.optLong("time"), o.optString("folder"))'),
('.put("time", it.time))','.put("time", it.time).put("folder", it.folder))'),
('    fun removeBookmark(','''    fun moveBookmark(entry: Entry, folder: String) {
        val i = bookmarks.indexOf(entry)
        if (i < 0) return
        bookmarks[i] = entry.copy(folder = folder.trim())
        write("bookmarks", bookmarks)
    }

    fun removeBookmark('''),
])
edit(J+'ui/LibraryPage.kt',[
('import androidx.compose.runtime.getValue\n','''import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
'''),
('val entries = if (tab == 0) Library.bookmarks else Library.history\n','''var folder by remember { mutableStateOf("") }
    var moving by remember { mutableStateOf<Library.Entry?>(null) }
    val folders = Library.bookmarks.map { it.folder }.filter { it.isNotEmpty() }.distinct().sorted()
    if (folder !in folders) folder = ""
    val entries = if (tab == 1) Library.history else Library.bookmarks.filter { folder.isEmpty() || it.folder == folder }
    moving?.let { e -> MoveDialog(e, folders) { moving = null } }
'''),
('        if (entries.isEmpty()) {\n','''        if (tab == 0 && folders.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                (listOf("") + folders).forEach { f ->
                    FilterChip(selected = folder == f, onClick = { folder = f }, label = { Text(f.ifEmpty { "All" }) })
                    Spacer(Modifier.size(8.dp))
                }
            }
        }
        if (entries.isEmpty()) {
'''),
('                        IconTap(onClick = { if (tab == 0) Library.removeBookmark(e)','''                        if (tab == 0) TextButton(onClick = { moving = e }) { Text("Move") }
                        IconTap(onClick = { if (tab == 0) Library.removeBookmark(e)'''),
])
open(J+'ui/LibraryPage.kt','a',encoding='utf-8').write('''
@Composable
private fun MoveDialog(e: Library.Entry, folders: List<String>, onClose: () -> Unit) {
    var name by remember { mutableStateOf(e.folder) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Move to folder") },
        text = {
            Column {
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Folder name (empty for none)") })
                folders.forEach { f -> TextButton(onClick = { name = f }) { Text(f) } }
            }
        },
        confirmButton = { TextButton(onClick = { Library.moveBookmark(e, name); onClose() }) { Text("Move") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}
''')
