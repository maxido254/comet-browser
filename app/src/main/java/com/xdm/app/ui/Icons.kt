package com.xdm.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

enum class Ic {
    HOME, TABS, BOOKMARK, MENU, SEARCH, SPARKLE, PHOTO, SEND, BACK, FORWARD, RELOAD,
    CLOSE, DOWNLOAD, SHARE, PLUS, GRID, CLOCK, GEAR, INFO,
}

/** Icons are drawn in code on a 24 x 24 grid, so the app needs no icon library. */
@Composable
fun CometIcon(
    ic: Ic,
    tint: Color,
    size: Dp = 24.dp,
    filled: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val sw = 2f * u
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)

        fun o(x: Float, y: Float) = Offset(x * u, y * u)

        fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
            drawLine(tint, o(x1, y1), o(x2, y2), strokeWidth = sw, cap = StrokeCap.Round)
        }

        fun poly(fill: Boolean, vararg c: Float, close: Boolean = true) {
            val p = Path()
            p.moveTo(c[0] * u, c[1] * u)
            var i = 2
            while (i < c.size) {
                p.lineTo(c[i] * u, c[i + 1] * u)
                i += 2
            }
            if (close) p.close()
            drawPath(p, tint, style = if (fill) Fill else stroke)
        }

        when (ic) {
            Ic.HOME -> poly(
                filled,
                12f, 3f, 21f, 11f, 19f, 11f, 19f, 20f, 14f, 20f, 14f, 14f, 10f, 14f, 10f, 20f, 5f, 20f, 5f, 11f, 3f, 11f,
            )
            Ic.TABS -> {
                poly(filled, 12f, 3f, 21f, 8f, 12f, 13f, 3f, 8f)
                poly(false, 3f, 12f, 12f, 17f, 21f, 12f, close = false)
                poly(false, 3f, 16f, 12f, 21f, 21f, 16f, close = false)
            }
            Ic.BOOKMARK -> poly(filled, 6f, 3f, 18f, 3f, 18f, 21f, 12f, 16f, 6f, 21f)
            Ic.MENU -> {
                line(4f, 6f, 20f, 6f)
                line(4f, 12f, 20f, 12f)
                line(4f, 18f, 20f, 18f)
            }
            Ic.SEARCH -> {
                drawCircle(tint, 6.5f * u, o(10.5f, 10.5f), style = stroke)
                line(15.5f, 15.5f, 21f, 21f)
            }
            Ic.SPARKLE -> poly(
                true,
                12f, 2f, 14.6f, 9.4f, 22f, 12f, 14.6f, 14.6f, 12f, 22f, 9.4f, 14.6f, 2f, 12f, 9.4f, 9.4f,
            )
            Ic.PHOTO -> {
                drawRoundRect(tint, o(3f, 5f), Size(18f * u, 14f * u), CornerRadius(2.5f * u), style = stroke)
                drawCircle(tint, 1.6f * u, o(9f, 10f))
                poly(false, 3f, 17f, 9f, 12f, 13f, 16f, 16f, 13f, 21f, 18f, close = false)
            }
            Ic.SEND -> {
                line(12f, 19f, 12f, 5f)
                poly(false, 6f, 11f, 12f, 5f, 18f, 11f, close = false)
            }
            Ic.BACK -> poly(false, 15f, 5f, 8f, 12f, 15f, 19f, close = false)
            Ic.FORWARD -> poly(false, 9f, 5f, 16f, 12f, 9f, 19f, close = false)
            Ic.RELOAD -> {
                drawArc(
                    tint, startAngle = -50f, sweepAngle = 300f, useCenter = false,
                    topLeft = o(4f, 4f), size = Size(16f * u, 16f * u), style = stroke,
                )
                line(9.26f, 4.48f, 4.9f, 3.31f)
                line(9.26f, 4.48f, 6.68f, 8.17f)
            }
            Ic.CLOSE -> {
                line(6f, 6f, 18f, 18f)
                line(18f, 6f, 6f, 18f)
            }
            Ic.DOWNLOAD -> {
                line(12f, 4f, 12f, 15f)
                poly(false, 7f, 11f, 12f, 16f, 17f, 11f, close = false)
                line(5f, 20f, 19f, 20f)
            }
            Ic.SHARE -> {
                drawCircle(tint, 2.6f * u, o(18f, 5.5f), style = stroke)
                drawCircle(tint, 2.6f * u, o(6f, 12f), style = stroke)
                drawCircle(tint, 2.6f * u, o(18f, 18.5f), style = stroke)
                line(8.3f, 10.8f, 15.7f, 6.7f)
                line(8.3f, 13.2f, 15.7f, 17.3f)
            }
            Ic.PLUS -> {
                line(12f, 5f, 12f, 19f)
                line(5f, 12f, 19f, 12f)
            }
            Ic.GRID -> {
                val r = CornerRadius(1.6f * u)
                val s = Size(7f * u, 7f * u)
                drawRoundRect(tint, o(3f, 3f), s, r)
                drawRoundRect(tint, o(14f, 3f), s, r)
                drawRoundRect(tint, o(3f, 14f), s, r)
                drawRoundRect(tint, o(14f, 14f), s, r)
            }
            Ic.CLOCK -> {
                drawCircle(tint, 9f * u, o(12f, 12f), style = stroke)
                poly(false, 12f, 7f, 12f, 12f, 16f, 14f, close = false)
            }
            Ic.GEAR -> {
                drawCircle(tint, 3.2f * u, o(12f, 12f), style = stroke)
                for (k in 0 until 8) {
                    val a = Math.toRadians(k * 45.0).toFloat()
                    line(
                        12f + 6.4f * cos(a), 12f + 6.4f * sin(a),
                        12f + 9.4f * cos(a), 12f + 9.4f * sin(a),
                    )
                }
                drawCircle(tint, 6.4f * u, o(12f, 12f), style = stroke)
            }
            Ic.INFO -> {
                drawCircle(tint, 9f * u, o(12f, 12f), style = stroke)
                line(12f, 11f, 12f, 17f)
                drawCircle(tint, 1.2f * u, o(12f, 7.5f))
            }
        }
    }
}

/** A round 44dp tap target for an icon. */
@Composable
fun IconTap(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
        content = content,
    )
}
