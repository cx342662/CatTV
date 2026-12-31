package com.github.avbox.osc.ui.page

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

internal class HolidayScene(private val kind: String, seed: Int = Random.nextInt(), compact: Boolean = false) {
    private val fireworks = if (kind == "fireworks") HolidayFireworks(seed, compact) else null
    private val motion = if (fireworks == null) HolidayMotion(kind, seed, compact) else null
    private val pose = HolidayMotion.Pose()
    private val crystal by lazy(LazyThreadSafetyMode.NONE) {
        Path().apply {
            repeat(6) { arm ->
                val a = arm * PI.toFloat() / 3
                val axis = Offset(cos(a), sin(a))
                val side = Offset(-axis.y, axis.x)
                fun segment(start: Offset, end: Offset) {
                    moveTo(start.x, start.y)
                    lineTo(end.x, end.y)
                }
                segment(Offset.Zero, axis * 10f)
                for (sign in listOf(-1f, 1f)) {
                    segment(axis * 6f, axis * 8.4f + side * (sign * 2.5f))
                    segment(axis * 4f, axis * 5.6f + side * (sign * 2.1f))
                    segment(axis * 3f, axis * 2.25f + side * (sign * 1.299f))
                }
            }
        }
    }
    private val petal by lazy(LazyThreadSafetyMode.NONE) {
        Path().apply {
            moveTo(0f, 10f)
            cubicTo(-12f, 0f, -7f, -13f, 0f, -6f)
            cubicTo(7f, -13f, 12f, 0f, 0f, 10f)
            close()
        }
    }
    private val stroke = Stroke(1.25f, cap = StrokeCap.Round)
    private val highlight = Stroke(1.9f, cap = StrokeCap.Round)
    private val halo by lazy(LazyThreadSafetyMode.NONE) {
        Brush.radialGradient(listOf(Color(0xffffef85), Color(0x62ffb726), Color(0x00ffb726)), Offset.Zero, 14f)
    }
    private val meteorTail by lazy(LazyThreadSafetyMode.NONE) {
        Brush.linearGradient(
            listOf(Color.White, Color(0xffa4eaff), Color(0x005595ff)),
            Offset.Zero, Offset(78f, -44f)
        )
    }

    fun draw(scope: DrawScope, seconds: Float) = with(scope) {
        if (size.isEmpty()) return@with
        if (fireworks != null) {
            drawIntoCanvas { fireworks.draw(it.nativeCanvas, size.width, size.height, density, seconds) }
            return@with
        }
        val paths = motion ?: return@with
        for (i in 0 until paths.count) {
            if (!paths.sample(i, seconds, size.width, size.height, density, pose)) continue
            val alpha = pose.alpha
            withTransform({
                translate(pose.x, pose.y)
                rotate(pose.rotation, Offset.Zero)
                scale(pose.size * pose.width, pose.size, Offset.Zero)
            }) {
                when (kind) {
                    "meteor" -> drawMeteor(alpha, pose.progress)
                    "paws" -> drawSteps(alpha, pose.progress)
                    "fireflies" -> {
                        drawCircle(halo, 14f, Offset.Zero, alpha)
                        drawCircle(Color(0xfffffcd4), 1.1f + alpha * 1.3f, Offset.Zero, alpha)
                    }
                    "lantern" -> {
                        val gold = Color(0xffffce66).copy(alpha = alpha)
                        drawCircle(halo, 14f, Offset.Zero, alpha * .58f)
                        drawLine(gold, Offset(0f, 8f), Offset(-pose.sway * 3f, 16f), 1.4f)
                        drawCircle(gold, 1.6f, Offset(-pose.sway * 1.6f, 12f))
                        drawOval(Color(0xffe33335), Offset(-10f, -9f), Size(20f, 18f), alpha)
                        drawOval(Color(0xffff852f), Offset(-6f, -9f), Size(12f, 18f), alpha * .78f)
                        drawOval(gold, Offset(-5f, -9f), Size(10f, 18f), style = stroke)
                        drawLine(gold, Offset(-4f, -9f), Offset(4f, -9f), 2f)
                        drawLine(gold, Offset(-4f, 9f), Offset(4f, 9f), 2f)
                    }
                    "bubbles" -> {
                        drawCircle(Color(0x36a7eaff), 10f, Offset.Zero, alpha)
                        drawCircle(Color(0xffabecff), 10f, Offset.Zero, alpha, style = stroke)
                        drawArc(Color.White, 204f, 50f, false, Offset(-7f,-7f), Size(14f,14f), alpha, highlight)
                        drawCircle(Color.White, 1.25f, Offset(-3f, -3f), alpha)
                        drawArc(Color(0xffffacd9), 32f, 64f, false, Offset(-9f,-9f), Size(18f,18f), alpha, stroke)
                    }
                    "snow" -> drawPath(crystal, Color(0xffecfaff), alpha, style = stroke)
                    "petals" -> {
                        drawPath(petal, if (i % 2 == 0) Color(0xffffafc7) else Color(0xffffdfe8), alpha)
                        drawLine(Color.White.copy(alpha = alpha * .65f), Offset(0f, 8f), Offset(0f, -2f), .9f)
                    }
                    else -> {
                        val gold = Color(0xffffd47c).copy(alpha = alpha)
                        drawRoundRect(Color(0xffe22238), Offset(-7f,-10f), Size(14f,20f), CornerRadius(2f), alpha = alpha)
                        drawRoundRect(Color(0xffff5944), Offset(-7f,-10f), Size(14f,6f), CornerRadius(2f), alpha = alpha)
                        drawLine(gold, Offset(-7f,-6f), Offset(0f,-2f), 1f)
                        drawLine(gold, Offset(7f,-6f), Offset(0f,-2f), 1f)
                        drawCircle(gold, 2.4f, Offset(0f,-2f))
                        drawLine(gold, Offset(-3f, 7f), Offset(3f, 7f), .8f)
                    }
                }
            }
        }
    }

    private fun DrawScope.drawMeteor(alpha: Float, progress: Float) {
        val tail = Offset(78f, -44f)
        drawLine(meteorTail, Offset.Zero, tail, 6f, alpha = alpha * .16f)
        drawLine(meteorTail, Offset.Zero, tail, 1.55f, alpha = alpha)
        drawCircle(Color(0xff80cdff), 5.5f, Offset.Zero, alpha * .34f)
        drawCircle(Color.White, 2f, Offset.Zero, alpha)
        repeat(5) { k ->
            val p = (progress * 3 + k * .2f) % 1f
            val point = tail * p + Offset(0f, (k - 2) * p * 5f)
            drawCircle(Color.White, 1.2f - p, point, alpha * (1f - p))
        }
    }

    private fun DrawScope.drawSteps(alpha: Float, progress: Float) {
        repeat(5) { step ->
            val t = (progress - step * .135f) / .46f
            if (t <= 0f || t >= 1f) return@repeat
            val side = if (step % 2 == 0) -1f else 1f
            val paw = Color(0xffffc0cb).copy(alpha = alpha * min(1f, min(t * 6f, (1f - t) * 1.6f)))
            withTransform({
                translate(side * 9f, -step * 19f)
                rotate(side * 14, Offset.Zero)
            }) {
                drawOval(paw, Offset(-6f, 0f), Size(12f, 9f))
                repeat(4) { toe ->
                    drawCircle(paw, 2f, Offset(toe * 5f - 7.5f, if (toe in 1..2) -5f else -2f))
                }
            }
        }
    }
}
