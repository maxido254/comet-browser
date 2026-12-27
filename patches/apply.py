f='app/src/main/java/com/xdm/app/ui/PasswordsPage.kt'
s=open(f,encoding='utf-8').read()
old='Text("Add a password") }\n        }\n'
assert s.count(old)==1
s=s.replace(old,old+'        item { ExportPasswords() }\n')
s+='''
/** Saves every password to a CSV file the person picks, after the phone's lock check. */
@Composable
private fun ExportPasswords() {
    val ctx = LocalContext.current
    val unlock = rememberUnlock()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        fun cell(v: String) = "\\"" + v.replace("\\"", "\\"\\"") + "\\""
        val csv = StringBuilder("name,url,username,password\\r\\n")
        var skipped = 0
        for (l in Vault.logins) {
            val p = Vault.password(l)
            if (p == null) { skipped++; continue }
            csv.append(listOf(l.origin.substringAfter("://"), l.origin, l.user, p).joinToString(",") { cell(it) }).append("\\r\\n")
        }
        val ok = try {
            ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(csv.toString().toByteArray()) } != null
        } catch (e: Exception) { false }
        val message = if (!ok) "Couldn\\u2019t save the file" else if (skipped > 0) "Saved, but $skipped couldn\\u2019t be read" else "Passwords saved. Delete the file when you\\u2019re done."
        Toast.makeText(ctx, message, Toast.LENGTH_LONG).show()
    }
    OutlinedButton(
        onClick = { unlock { save.launch("Comet Passwords.csv") } },
        enabled = Vault.logins.isNotEmpty(),
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Export passwords") }
}
'''
open(f,'w',encoding='utf-8').write(s)
