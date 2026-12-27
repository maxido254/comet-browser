package com.xdm.app

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/**
 * Saved sign-ins. Passwords are locked with a key held in the phone's hardware-backed Keystore (see
 * [Secrets]); the usernames and site names are kept as they are so the list can be searched.
 *
 * A saved sign-in only ever goes back to the exact site it came from (same https address), and only
 * after the person taps "Fill". Pages cannot ask for it.
 */
object Vault {
    class Login(val id: String, val origin: String, val user: String, val locked: String, val time: Long)

    enum class Status { NEW, UPDATE, SAME }

    val logins = mutableStateListOf<Login>()
    val neverFor = mutableStateListOf<String>()

    private lateinit var prefs: SharedPreferences

    fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        prefs = ctx.applicationContext.getSharedPreferences("comet_vault", Context.MODE_PRIVATE)
        try {
            val arr = JSONArray(prefs.getString("logins", "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                logins.add(Login(o.getString("id"), o.getString("o"), o.optString("u"), o.getString("p"), o.optLong("t")))
            }
            val never = JSONArray(prefs.getString("never", "[]") ?: "[]")
            for (i in 0 until never.length()) neverFor.add(never.getString(i))
        } catch (_: Exception) {
            // A damaged file should not stop the browser from opening.
        }
    }

    /** "https://example.com" for a page address, or null when the page can't hold saved sign-ins. */
    fun originOf(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return try {
            val u = Uri.parse(url)
            val host = u.host?.lowercase(Locale.US) ?: return null
            if (!u.scheme.equals("https", true)) return null
            val port = if (u.port > 0 && u.port != 443) ":${u.port}" else ""
            "https://$host$port"
        } catch (_: Exception) {
            null
        }
    }

    fun forOrigin(origin: String): List<Login> = logins.filter { it.origin == origin }.sortedByDescending { it.time }

    fun password(l: Login): String? = Secrets.decrypt(l.locked)

    fun compare(origin: String, user: String, pass: String): Status {
        val same = logins.firstOrNull { it.origin == origin && it.user.equals(user, true) } ?: return Status.NEW
        return if (password(same) == pass) Status.SAME else Status.UPDATE
    }

    fun save(origin: String, user: String, pass: String) {
        if (pass.isEmpty()) return
        val i = logins.indexOfFirst { it.origin == origin && it.user.equals(user, true) }
        val entry = Login(
            if (i >= 0) logins[i].id else UUID.randomUUID().toString(),
            origin, user, Secrets.encrypt(pass), System.currentTimeMillis(),
        )
        if (i >= 0) logins[i] = entry else logins.add(entry)
        write()
    }

    fun remove(id: String) {
        logins.removeAll { it.id == id }
        write()
    }

    fun isNever(origin: String) = origin in neverFor

    fun never(origin: String) {
        if (origin !in neverFor) neverFor.add(origin)
        write()
    }

    fun allowAgain(origin: String) {
        neverFor.remove(origin)
        write()
    }

    private fun write() {
        val arr = JSONArray()
        logins.forEach { l ->
            arr.put(JSONObject().put("id", l.id).put("o", l.origin).put("u", l.user).put("p", l.locked).put("t", l.time))
        }
        prefs.edit().putString("logins", arr.toString()).putString("never", JSONArray(neverFor.toList()).toString()).apply()
    }
}

/** What the page reports back, and the small script that fills a form when the person asks. */
object VaultScript {
    const val BRIDGE = "CometVault"

    /**
     * Runs at the start of every page. It tells Comet when a sign-in form is shown or sent, and offers
     * a function Comet can call to fill the form after a tap. It never reads anything but the form itself.
     */
    const val JS = """(function(){try{
if(window.top!==window||window.__cometVault)return;window.__cometVault=1;
function vis(e){var r=e.getBoundingClientRect();return r.width>0&&r.height>0}
function pws(){return [].filter.call(document.querySelectorAll('input[type=password]'),function(e){return !e.disabled&&vis(e)})}
function userFor(pw){var scope=pw.form||document;var all=[].slice.call(scope.querySelectorAll('input'));
 var i=all.indexOf(pw);for(var k=i-1;k>=0;k--){var t=(all[k].type||'text').toLowerCase();
  if(['text','email','tel',''].indexOf(t)>=0&&!all[k].disabled&&vis(all[k]))return all[k]}return null}
function grab(){var f=pws().filter(function(e){return e.value});if(!f.length)return null;
 var cur=f[0],pass=cur.value;
 if(f.length>=3){pass=f[f.length-1].value}
 else if(f.length==2&&f[0].value!==f[1].value){pass=f[1].value}
 var u=userFor(cur);return{u:u?u.value:'',p:pass}}
function say(o){try{window.CometVault.postMessage(JSON.stringify(o))}catch(e){}}
function sent(){var g=grab();if(g)say({t:'submit',u:g.u,p:g.p})}
document.addEventListener('submit',sent,true);
document.addEventListener('click',function(e){var b=e.target&&e.target.closest&&e.target.closest('button,input[type=submit],[role=button]');if(b)setTimeout(sent,0)},true);
document.addEventListener('keydown',function(e){if(e.key==='Enter'&&e.target&&e.target.tagName==='INPUT')sent()},true);
document.addEventListener('focusin',function(e){var t=e.target;if(t&&t.tagName==='INPUT'&&pws().length)say({t:'form'})},true);
function put(el,v){var d=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value');d.set.call(el,v);
 el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}))}
window.__cometFill=function(u,p){var f=pws()[0];if(!f)return 0;var uf=userFor(f);if(uf&&u)put(uf,u);put(f,p);return 1};
}catch(e){}})();"""
}
