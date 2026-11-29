package com.example.engine

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Aura de carga de chakra do ninja que está na vez, desenhada em código na cor do elemento.
 * Funciona com qualquer ninja, inclusive os importados, sem exigir arquivos no pacote.
 */
object ChakraAura {

    private const val TONGUES = 11
    private const val SPARKS = 14
    private const val TAU = (2.0 * PI).toFloat()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
    }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
    }
    private val flame = Path()

    private var glow: RadialGradient? = null
    private var glowColor = 0

    private fun tint(color: Int, alpha: Int, white: Float = 0f): Int {
        fun mix(c: Int) = (c + (255 - c) * white).toInt().coerceIn(0, 255)
        return Color.argb(alpha.coerceIn(0, 255), mix(Color.red(color)), mix(Color.green(color)), mix(Color.blue(color)))
    }

    /** Fração de 0 a 1 que se repete a cada [periodMs], deslocada por [offset]. */
    private fun cycle(timeMs: Long, periodMs: Long, offset: Float): Float {
        val t = (timeMs % periodMs).toFloat() / periodMs + offset
        return t - t.toInt()
    }

    /** Parte desenhada atrás do ninja: brilho, anéis no chão e labaredas. */
    fun drawBehind(canvas: Canvas, x: Float, feetY: Float, bodyHeight: Float, color: Int, timeMs: Long) {
        val h = max(40f, bodyHeight)
        val half = h * 0.46f
        val pulse = 0.5f + 0.5f * sin(cycle(timeMs, 900L, 0f) * TAU)

        // brilho oval em volta do corpo
        if (glow == null || glowColor != color) {
            glowColor = color
            glow = RadialGradient(0f, 0f, 1f, tint(color, 150), tint(color, 0), Shader.TileMode.CLAMP)
        }
        canvas.save()
        canvas.translate(x, feetY - h * 0.5f)
        canvas.scale(half * (1.25f + 0.12f * pulse), h * (0.82f + 0.06f * pulse))
        fill.shader = glow
        canvas.drawCircle(0f, 0f, 1f, fill)
        fill.shader = null
        canvas.restore()

        // anéis que se expandem a partir dos pés
        for (i in 0 until 2) {
            val p = cycle(timeMs, 1100L, i * 0.5f)
            val rx = half * (0.55f + 0.9f * p)
            line.color = tint(color, (210 * (1f - p)).toInt(), 0.2f)
            line.strokeWidth = 1f + 2.5f * (1f - p)
            canvas.drawOval(x - rx, feetY - rx * 0.24f, x + rx, feetY + rx * 0.24f, line)
        }

        // labaredas subindo, mais altas no centro
        for (i in 0 until TONGUES) {
            val side = i / (TONGUES - 1f) * 2f - 1f
            val p = cycle(timeMs, 520L + (i % 4) * 90L, i * 0.37f)
            val flicker = sin(p * PI.toFloat())
            val baseX = x + side * half * 0.92f
            val baseY = feetY - (1f - side * side) * h * 0.04f - p * h * 0.18f
            val height = h * (0.42f + 0.72f * (1f - side * side)) * (0.62f + 0.38f * flicker)
            val width = half * 0.27f * (1f - 0.35f * p)
            val sway = sin((p + i * 0.21f) * TAU) * width * 0.65f
            val tipX = baseX + side * half * 0.22f + sway
            val tipY = baseY - height
            flame.reset()
            flame.moveTo(baseX - width, baseY)
            flame.quadTo(baseX - width * 0.9f - sway * 0.4f, baseY - height * 0.55f, tipX, tipY)
            flame.quadTo(baseX + width * 0.9f - sway * 0.4f, baseY - height * 0.45f, baseX + width, baseY)
            flame.close()
            fill.color = tint(color, (35 + 80 * flicker).toInt())
            canvas.drawPath(flame, fill)
        }
    }

    /** Fagulhas leves desenhadas à frente, sem esconder o ninja. */
    fun drawFront(canvas: Canvas, x: Float, feetY: Float, bodyHeight: Float, color: Int, timeMs: Long) {
        val h = max(40f, bodyHeight)
        val half = h * 0.46f
        for (i in 0 until SPARKS) {
            val p = cycle(timeMs, 760L + (i % 5) * 110L, i * 0.173f)
            val lane = cycle(0L, 1L, i * 0.618f) * 2f - 1f
            val px = x + lane * half * (1.05f - 0.25f * p)
            val py = feetY - p * h * 1.3f
            val length = h * 0.1f * (1f - p) + 2f
            val alpha = (200 * min(1f, p * 5f) * (1f - p)).toInt()
            line.color = tint(color, alpha, 0.55f)
            line.strokeWidth = 1.6f
            canvas.drawLine(px, py, px, py - length, line)
        }
    }
}
