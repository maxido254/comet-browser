package com.xdm.app.tv

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout

/** True when the app runs on a television. */
fun isTv(c: Context): Boolean =
    (c.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION

/**
 * A pointer for web pages, moved with the remote's arrow keys. Press MENU (or the yellow button) to turn it on or off;
 * OK clicks, and pushing against the top or bottom edge scrolls the page. Does nothing on phones.
 */
class TvCursor(private val activity: Activity, private val web: () -> WebView?) {
    private val tv = isTv(activity)
    private var on = false
    private var x = 0f
    private var y = 0f
    private var step = 14f
    private var held = 0L
    private val dot = object : View(activity) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8FD6FF.toInt() }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF070A11.toInt(); style = Paint.Style.STROKE; strokeWidth = 4f }
        override fun onDraw(c: Canvas) { c.drawCircle(x, y, 16f, fill); c.drawCircle(x, y, 16f, ring) }
    }

    init {
        if (tv) {
            dot.visibility = View.GONE
            (activity.window.decorView as ViewGroup).addView(dot, FrameLayout.LayoutParams(-1, -1))
        }
    }

    private fun loc(w: WebView): IntArray { val a = IntArray(2); w.getLocationInWindow(a); return a }

    private fun tap(w: WebView, down: Boolean) {
        val t = SystemClock.uptimeMillis()
        val e = MotionEvent.obtain(t, t, if (down) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_UP, x - loc(w)[0], y - loc(w)[1], 0)
        w.dispatchTouchEvent(e); e.recycle()
    }

    /** Returns true when the key was used. */
    fun onKey(e: KeyEvent): Boolean {
        if (!tv) return false
        if (e.keyCode == KeyEvent.KEYCODE_MENU || e.keyCode == KeyEvent.KEYCODE_PROG_YELLOW) {
            if (e.action == KeyEvent.ACTION_UP) {
                on = !on
                if (on) { x = dot.width / 2f; y = dot.height / 2f }
                dot.visibility = if (on) View.VISIBLE else View.GONE
            }
            return true
        }
        val w = web()
        if (!on || w == null || !w.isShown) return false
        val dx = when (e.keyCode) { KeyEvent.KEYCODE_DPAD_LEFT -> -1; KeyEvent.KEYCODE_DPAD_RIGHT -> 1; else -> 0 }
        val dy = when (e.keyCode) { KeyEvent.KEYCODE_DPAD_UP -> -1; KeyEvent.KEYCODE_DPAD_DOWN -> 1; else -> 0 }
        if (dx != 0 || dy != 0) {
            if (e.action == KeyEvent.ACTION_DOWN) {
                if (e.repeatCount == 0) step = 14f else step = (step + 2f).coerceAtMost(60f)
                x = (x + dx * step).coerceIn(0f, dot.width.toFloat())
                val ny = y + dy * step
                val top = loc(w)[1].toFloat(); val bottom = top + w.height
                if (ny < top + 8f) w.scrollBy(0, -(step * 2).toInt()) else if (ny > bottom - 8f) w.scrollBy(0, (step * 2).toInt())
                y = ny.coerceIn(top + 8f, bottom - 8f)
                dot.invalidate()
            }
            return true
        }
        if (e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || e.keyCode == KeyEvent.KEYCODE_ENTER) {
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) tap(w, true)
            if (e.action == KeyEvent.ACTION_UP) tap(w, false)
            return true
        }
        return false
    }
}
