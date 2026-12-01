package com.slowpixels.compactbible.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.gridUnitsAsDp
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.cos
import kotlin.math.sin

/*
 * Little pen drawings, after the Kompakt's: a different one each day of the week and a night sky after dark, drawn on
 * a 360 × 120 sheet in the theme's ink, one thin weight of line. They give Home something to smile at, the way a
 * woodcut does in an old Bible. Small pictures to match: the sun or moon beside the day's reading, and a ticked list
 * beside a plan.
 */

/** The pen's one weight of line, in grid units: a little lighter than LightOS's icons. */
private const val PEN = 0.12f

@Composable
private fun penWidth(): Float = with(LocalDensity.current) { PEN.gridUnitsAsDp().toPx() }

/** Night for the drawings: from six in the evening until five in the morning, as on the Kompakt. */
fun isNight(now: LocalTime = LocalTime.now()) = now.hour >= 18 || now.hour < 5

private class Pen(val d: DrawScope, val ink: Color, val paper: Color, weight: Float) {
    val k = d.size.height / 120f
    val line = Stroke(weight, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun p(x: Float, y: Float) = Offset(x * k, y * k)
    fun path(fill: Boolean = false, block: Path.() -> Unit) {
        val path = Path().apply(block)
        if (fill) d.drawPath(path, ink) else d.drawPath(path, ink, style = line)
    }
    fun Path.m(x: Float, y: Float) = moveTo(x * k, y * k)
    fun Path.l(x: Float, y: Float) = lineTo(x * k, y * k)
    fun Path.q(a: Float, b: Float, x: Float, y: Float) = quadraticTo(a * k, b * k, x * k, y * k)
    fun seg(x1: Float, y1: Float, x2: Float, y2: Float) = d.drawLine(ink, p(x1, y1), p(x2, y2), line.width, StrokeCap.Round)
    fun circle(x: Float, y: Float, r: Float, fill: Boolean = false) {
        if (fill) d.drawCircle(ink, r * k, p(x, y)) else d.drawCircle(ink, r * k, p(x, y), style = line)
    }
    fun rays(x: Float, y: Float, r1: Float, r2: Float, from: Int, to: Int, step: Int) {
        var a = from
        while (a <= to) {
            val t = Math.toRadians(a.toDouble())
            seg(x + r1 * cos(t).toFloat(), y + r1 * sin(t).toFloat(), x + r2 * cos(t).toFloat(), y + r2 * sin(t).toFloat())
            a += step
        }
    }
    fun bird(x: Float, y: Float, s: Float = 7f) = path { m(x - s, y - s * 0.3f); q(x - s * 0.4f, y - s * 0.8f, x, y); q(x + s * 0.4f, y - s * 0.8f, x + s, y - s * 0.3f) }
    fun star(x: Float, y: Float, s: Float = 4f) { seg(x - s, y, x + s, y); seg(x, y - s, x, y + s) }
    /** Solid paper under its line, so a hill hides what's behind it. */
    fun hill(x1: Float, y1: Float, top: Float, topY: Float, x2: Float, y2: Float) {
        d.drawPath(Path().apply { m(x1, y1); q(top, topY, x2, y2); l(x2, 116f); l(x1, 116f); close() }, paper)
        path { m(x1, y1); q(top, topY, x2, y2) }
    }
    fun white(block: Path.() -> Unit) = d.drawPath(Path().apply(block), paper)
    fun waves(y: Float, from: Float, to: Float, step: Float = 30f) {
        var x = from
        while (x < to) { path { m(x, y); q(x + step / 4, y - 5, x + step / 2, y); q(x + step * 3 / 4, y + 5, x + step, y) }; x += step + 12 }
    }
    fun sheep(x: Float, y: Float) {
        white { m(x - 14, y + 1); l(x - 14, y - 12); l(x + 12, y - 16); l(x + 14, y + 1); close() }
        path {
            m(x - 13, y); q(x - 18, y - 6, x - 12, y - 10); q(x - 10, y - 17, x - 3, y - 14); q(x + 3, y - 18, x + 8, y - 13)
            q(x + 15, y - 12, x + 13, y - 5); q(x + 15, y + 1, x + 8, y + 1); l(x - 13, y)
        }
        circle(x + 16, y - 11, 4.5f, fill = true)
        seg(x - 7, y + 1, x - 7, y + 8); seg(x + 6, y + 1, x + 6, y + 8)
    }
}

private fun Pen.sunrise() {
    circle(180f, 92f, 24f)
    rays(180f, 92f, 32f, 44f, 190, 350, 20)
    bird(84f, 30f); bird(108f, 44f, 5f); bird(276f, 36f, 6f)
    hill(0f, 104f, 80f, 62f, 190f, 112f)
    hill(150f, 112f, 280f, 58f, 360f, 98f)
    seg(0f, 116f, 360f, 116f)
}

private fun Pen.sea() {
    path { m(140f, 88f); l(226f, 88f); q(222f, 104f, 204f, 106f); l(160f, 106f); q(146f, 104f, 140f, 88f) }
    seg(182f, 88f, 182f, 22f)
    path { m(186f, 26f); q(226f, 50f, 224f, 78f); l(186f, 78f); l(186f, 26f) }
    path { m(178f, 34f); q(150f, 56f, 150f, 78f); l(178f, 78f); l(178f, 34f) }
    circle(300f, 32f, 13f); rays(300f, 32f, 19f, 26f, 0, 330, 30)
    path { m(40f, 40f); q(46f, 26f, 60f, 32f); q(72f, 20f, 84f, 32f); q(98f, 32f, 96f, 42f); l(40f, 42f); q(34f, 42f, 40f, 40f) }
    waves(112f, 6f, 340f); waves(100f, 26f, 120f); waves(100f, 246f, 350f)
}

private fun Pen.shepherd() {
    hill(0f, 92f, 150f, 42f, 360f, 96f)
    sheep(116f, 80f); sheep(214f, 76f); sheep(282f, 92f)
    seg(58f, 76f, 58f, 112f); path { m(58f, 76f); q(58f, 62f, 70f, 66f); q(74f, 72f, 68f, 76f) }
    circle(308f, 26f, 11f); rays(308f, 26f, 16f, 22f, 0, 330, 30)
    bird(60f, 28f, 6f); bird(84f, 20f, 5f)
    seg(0f, 116f, 360f, 116f)
}

private fun Pen.olive() {
    path { m(170f, 112f); q(176f, 88f, 168f, 70f); m(190f, 112f); q(186f, 90f, 196f, 72f) }
    path {
        m(128f, 64f); q(114f, 50f, 132f, 40f); q(130f, 20f, 156f, 24f); q(176f, 6f, 198f, 24f)
        q(226f, 18f, 228f, 42f); q(246f, 52f, 230f, 66f); q(222f, 80f, 200f, 72f); q(180f, 84f, 160f, 72f); q(138f, 80f, 128f, 64f)
    }
    for ((x, y) in listOf(150f to 46f, 176f to 36f, 202f to 44f, 168f to 60f, 214f to 58f, 190f to 58f)) circle(x, y, 2.6f, fill = true)
    hill(0f, 112f, 90f, 84f, 170f, 112f); hill(190f, 112f, 280f, 84f, 360f, 110f)
    circle(58f, 34f, 12f); rays(58f, 34f, 18f, 25f, 0, 330, 30)
    bird(296f, 34f); seg(0f, 116f, 360f, 116f)
}

private fun Pen.lamp() {
    path { m(142f, 88f); l(204f, 88f); l(232f, 78f); q(230f, 94f, 206f, 98f); q(198f, 108f, 174f, 108f); q(148f, 108f, 142f, 88f) }
    path { m(142f, 92f); q(128f, 92f, 130f, 100f); q(132f, 106f, 150f, 104f) }
    path { m(228f, 70f); q(218f, 58f, 228f, 40f); q(240f, 58f, 228f, 70f) }
    rays(228f, 56f, 24f, 34f, 170, 370, 25)
    seg(70f, 112f, 290f, 112f)
    star(84f, 40f); star(300f, 32f); star(120f, 22f, 3f); star(330f, 66f, 3f); star(46f, 70f, 3f)
}

private fun Pen.dove() {
    path { m(142f, 58f); q(166f, 40f, 196f, 52f); q(214f, 56f, 224f, 44f); q(230f, 40f, 236f, 44f); l(246f, 48f); l(236f, 52f); q(230f, 74f, 196f, 78f); q(164f, 80f, 112f, 66f); q(130f, 64f, 142f, 58f) }
    path { m(176f, 50f); q(150f, 20f, 112f, 14f); q(130f, 34f, 158f, 50f) }
    path { m(190f, 50f); q(186f, 24f, 164f, 10f); q(176f, 34f, 176f, 50f) }
    circle(228f, 47f, 1.6f, fill = true)
    path { m(246f, 49f); q(262f, 52f, 270f, 62f) }
    path { m(262f, 54f); q(268f, 50f, 272f, 52f); q(268f, 56f, 262f, 54f) }
    path { m(266f, 60f); q(274f, 58f, 276f, 62f); q(270f, 64f, 266f, 60f) }
    hill(0f, 112f, 110f, 88f, 220f, 114f); hill(180f, 114f, 290f, 92f, 360f, 110f)
    seg(0f, 116f, 360f, 116f)
}

private fun Pen.mountain() {
    path { m(70f, 112f); l(150f, 34f); l(190f, 76f); l(216f, 52f); l(290f, 112f) }
    path { m(132f, 52f); l(144f, 60f); l(150f, 50f); l(160f, 60f); l(168f, 52f) }
    rays(150f, 34f, 12f, 26f, 215, 325, 22)
    bird(64f, 44f); bird(86f, 30f, 5f); bird(296f, 40f, 6f)
    seg(0f, 116f, 360f, 116f)
}

private fun Pen.night() {
    path { m(286f, 16f); q(254f, 30f, 272f, 62f); q(292f, 72f, 310f, 52f); q(278f, 56f, 286f, 16f) }
    for ((x, y) in listOf(44f to 26f, 90f to 50f, 130f to 20f, 176f to 40f, 214f to 16f, 332f to 28f, 236f to 58f, 22f to 62f)) star(x, y)
    for ((x, y) in listOf(68f to 16f, 152f to 62f, 340f to 72f, 112f to 72f)) star(x, y, 2.2f)
    hill(0f, 104f, 90f, 74f, 200f, 112f); hill(160f, 112f, 280f, 80f, 360f, 100f)
    white { m(96f, 116f); l(96f, 90f); l(116f, 74f); l(136f, 90f); l(136f, 116f); close() }
    path { m(96f, 116f); l(96f, 90f); l(116f, 74f); l(136f, 90f); l(136f, 116f) }
    seg(92f, 93f, 116f, 74f)
    path(fill = true) { m(110f, 94f); l(122f, 94f); l(122f, 106f); l(110f, 106f) }
    seg(0f, 116f, 360f, 116f)
}

/** What each drawing shows, for a screen reader. */
private fun about(night: Boolean, day: Int) = if (night) "a house under the moon and stars" else when (day) {
    1 -> "the sun rising over hills"
    2 -> "a sailing boat on the sea"
    3 -> "sheep on a hillside"
    4 -> "an olive tree"
    5 -> "a dove with an olive branch"
    6 -> "a mountain in the sun"
    else -> "a lamp burning under the stars"
}

/** Today's drawing: one for each day of the week, and the night sky at [night]. Its ground runs the whole width. */
@Composable
fun Scene(date: LocalDate, night: Boolean, modifier: Modifier = Modifier) {
    val ink = LightThemeTokens.colors.content
    val paper = LightThemeTokens.colors.background
    val weight = penWidth()
    val day = date.dayOfWeek.value
    Canvas(modifier.fillMaxWidth().height(SCENE_HEIGHT.gridUnitsAsDp()).semantics { contentDescription = "A pen drawing: " + about(night, day) }) {
        val pen = Pen(this, ink, paper, weight)
        translate(left = (size.width - 360f * pen.k) / 2) {
            if (night) pen.night() else when (day) {
                1 -> pen.sunrise()
                2 -> pen.sea()
                3 -> pen.shepherd()
                4 -> pen.olive()
                5 -> pen.dove()
                6 -> pen.mountain()
                else -> pen.lamp()
            }
        }
        val ground = 116f * pen.k
        if (night || day != 2 && day != 7) drawLine(ink, Offset(0f, ground), Offset(size.width, ground), weight, StrokeCap.Round)
    }
}

/** The drawing's height in grid units: about a fifth of the screen, its sheet three quarters of the width. */
const val SCENE_HEIGHT = 6.75f

/** A row's picture: the morning sun on the horizon, or a crescent and a star. [size] in grid units. */
@Composable
fun DayGlyph(evening: Boolean, modifier: Modifier = Modifier, size: Float = GLYPH) {
    val ink = LightThemeTokens.colors.content
    val w = penWidth()
    Canvas(modifier.size(size.gridUnitsAsDp())) {
        val s = this.size.width
        val line = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round)
        if (evening) {
            drawPath(Path().apply {
                moveTo(s * 0.58f, s * 0.12f); quadraticTo(s * 0.14f, s * 0.26f, s * 0.26f, s * 0.64f); quadraticTo(s * 0.46f, s * 0.94f, s * 0.82f, s * 0.68f)
                quadraticTo(s * 0.4f, s * 0.66f, s * 0.58f, s * 0.12f)
            }, ink, style = line)
            drawLine(ink, Offset(s * 0.7f, s * 0.26f), Offset(s * 0.7f, s * 0.42f), w, StrokeCap.Round)
            drawLine(ink, Offset(s * 0.62f, s * 0.34f), Offset(s * 0.78f, s * 0.34f), w, StrokeCap.Round)
        } else {
            val c = Offset(s / 2, s * 0.62f)
            drawArc(ink, 180f, 180f, false, Offset(c.x - s * 0.2f, c.y - s * 0.2f), Size(s * 0.4f, s * 0.4f), style = line)
            drawLine(ink, Offset(s * 0.08f, c.y), Offset(s * 0.92f, c.y), w, StrokeCap.Round)
            for (a in listOf(200, 235, 270, 305, 340)) {
                val t = Math.toRadians(a.toDouble())
                drawLine(ink, Offset(c.x + s * 0.29f * cos(t).toFloat(), c.y + s * 0.29f * sin(t).toFloat()),
                    Offset(c.x + s * 0.4f * cos(t).toFloat(), c.y + s * 0.4f * sin(t).toFloat()), w, StrokeCap.Round)
            }
            drawLine(ink, Offset(s * 0.28f, s * 0.78f), Offset(s * 0.72f, s * 0.78f), w, StrokeCap.Round)
        }
    }
}

/** A row's picture for a plan: a ticked card. [size] in grid units. */
@Composable
fun PlanGlyph(modifier: Modifier = Modifier, size: Float = GLYPH) {
    val ink = LightThemeTokens.colors.content
    val w = penWidth()
    Canvas(modifier.size(size.gridUnitsAsDp())) {
        val s = this.size.width
        val line = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(ink, Offset(s * 0.16f, s * 0.1f), Size(s * 0.68f, s * 0.8f), CornerRadius(s * 0.1f), style = line)
        drawPath(Path().apply { moveTo(s * 0.32f, s * 0.5f); lineTo(s * 0.45f, s * 0.63f); lineTo(s * 0.69f, s * 0.36f) }, ink, style = line)
    }
}

/** The pictures' size beside a row, in grid units. */
const val GLYPH = 1.5f
