package com.example.engine

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.example.model.NatureKey
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Desenho dos tiros por elemento e dos efeitos de status sobre os ninjas.
 *
 * Tudo é procedural (Canvas), animado pelo relógio da batalha, sem imagens novas: o tiro
 * de cada elemento tem cara própria (bola de fogo, esfera d'água, redemoinho de vento,
 * esfera elétrica, pedra), e cada efeito aparece no corpo de quem o tem, além de um selo
 * colorido sobre a barra de vida.
 */
internal object BattleFx {

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val path = Path()
    private val rect = RectF()

    private fun c(hex: String) = Color.parseColor(hex)

    private fun alpha(color: Int, a: Float): Int =
        Color.argb((a.coerceIn(0f, 1f) * 255).toInt(), Color.red(color), Color.green(color), Color.blue(color))

    // ───────────────────────────── tiros ─────────────────────────────

    /** Tiro em voo: [trail] vai do mais antigo ao mais novo; [t] em segundos. */
    fun drawProjectile(
        canvas: Canvas,
        nature: NatureKey,
        x: Float,
        y: Float,
        vx: Float,
        vy: Float,
        trail: List<Pair<Float, Float>>,
        t: Float,
    ) {
        val angle = atan2(vy, vx)
        when (nature) {
            NatureKey.FIRE -> drawFire(canvas, x, y, angle, trail, t)
            NatureKey.WATER -> drawWater(canvas, x, y, angle, trail, t)
            NatureKey.WIND -> drawWind(canvas, x, y, trail, t)
            NatureKey.THUNDER -> drawThunder(canvas, x, y, trail)
            NatureKey.EARTH -> drawEarth(canvas, x, y, trail, t)
        }
    }

    /** Rastro afinando: largura de [w0] na cauda até [w1] na cabeça. */
    private fun ribbon(canvas: Canvas, trail: List<Pair<Float, Float>>, colors: List<Int>, w0: Float, w1: Float) {
        if (trail.size < 2) return
        for (i in 1 until trail.size) {
            val f = i.toFloat() / (trail.size - 1)
            val (x0, y0) = trail[i - 1]
            val (x1, y1) = trail[i]
            stroke.shader = null
            stroke.strokeWidth = w0 + (w1 - w0) * f
            val ci = min(colors.size - 1, (f * colors.size).toInt())
            stroke.color = alpha(colors[ci], 0.15f + 0.75f * f)
            canvas.drawLine(x0, y0, x1, y1, stroke)
        }
    }

    private fun glow(canvas: Canvas, x: Float, y: Float, r: Float, inner: Int, outer: Int) {
        fill.shader = RadialGradient(x, y, r, intArrayOf(inner, outer, Color.TRANSPARENT), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y, r, fill)
        fill.shader = null
    }

    private fun drawFire(canvas: Canvas, x: Float, y: Float, angle: Float, trail: List<Pair<Float, Float>>, t: Float) {
        ribbon(canvas, trail, listOf(c("#7F1D1D"), c("#DC2626"), c("#F97316"), c("#FDE047")), 2f, 15f)
        glow(canvas, x, y, 30f, alpha(c("#F97316"), 0.55f), alpha(c("#DC2626"), 0.25f))
        // línguas de fogo para trás, tremendo
        val back = angle + PI.toFloat()
        for (k in -1..1) {
            val a = back + k * 0.45f + sin(t * 23f + k * 2f) * 0.12f
            val len = 20f + sin(t * 31f + k) * 5f
            path.reset()
            path.moveTo(x + cos(a + 1.4f) * 7f, y + sin(a + 1.4f) * 7f)
            path.quadTo(x + cos(a) * len * 0.6f, y + sin(a) * len * 0.6f + 2f, x + cos(a) * len, y + sin(a) * len)
            path.quadTo(x + cos(a) * len * 0.6f, y + sin(a) * len * 0.6f - 2f, x + cos(a - 1.4f) * 7f, y + sin(a - 1.4f) * 7f)
            path.close()
            fill.color = if (k == 0) c("#FDBA74") else c("#EA580C")
            canvas.drawPath(path, fill)
        }
        fill.shader = RadialGradient(x, y, 11f, intArrayOf(Color.WHITE, c("#FDE047"), c("#F97316")), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y, 11f, fill)
        fill.shader = null
    }

    private fun drawWater(canvas: Canvas, x: Float, y: Float, angle: Float, trail: List<Pair<Float, Float>>, t: Float) {
        ribbon(canvas, trail, listOf(c("#1E3A8A"), c("#2563EB"), c("#38BDF8"), c("#BAE6FD")), 1.5f, 10f)
        glow(canvas, x, y, 24f, alpha(c("#38BDF8"), 0.4f), alpha(c("#1D4ED8"), 0.15f))
        // esfera levemente achatada no sentido do voo, ondulando
        val wobble = 1f + sin(t * 18f) * 0.08f
        canvas.save()
        canvas.rotate(Math.toDegrees(angle.toDouble()).toFloat(), x, y)
        rect.set(x - 12f * wobble, y - 10f / wobble, x + 12f * wobble, y + 10f / wobble)
        fill.shader = RadialGradient(x - 3f, y - 3f, 13f, intArrayOf(c("#E0F2FE"), c("#38BDF8"), c("#1D4ED8")), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        canvas.drawOval(rect, fill)
        fill.shader = null
        canvas.restore()
        fill.color = alpha(Color.WHITE, 0.85f)
        canvas.drawCircle(x - 4f, y - 4f, 3f, fill)
        stroke.color = alpha(c("#E0F2FE"), 0.6f)
        stroke.strokeWidth = 1.5f
        canvas.drawCircle(x, y, 15f + sin(t * 12f) * 2f, stroke)
    }

    private fun drawWind(canvas: Canvas, x: Float, y: Float, trail: List<Pair<Float, Float>>, t: Float) {
        // fios de vento seguindo o rastro, de lado a lado
        if (trail.size >= 2) {
            for (side in listOf(-1f, 1f)) {
                path.reset()
                trail.forEachIndexed { i, (px, py) ->
                    val off = side * (3f + i * 0.25f) * sin(i * 0.6f + t * 14f)
                    if (i == 0) path.moveTo(px, py + off) else path.lineTo(px, py + off)
                }
                stroke.color = alpha(c("#D9F99D"), 0.55f)
                stroke.strokeWidth = 2f
                canvas.drawPath(path, stroke)
            }
        }
        glow(canvas, x, y, 26f, alpha(c("#ECFCCB"), 0.45f), alpha(c("#84CC16"), 0.15f))
        // redemoinho: três arcos girando rápido
        val spin = t * 900f
        for (k in 0 until 3) {
            val r = 9f + k * 4.5f
            rect.set(x - r, y - r, x + r, y + r)
            stroke.color = alpha(if (k == 1) Color.WHITE else c("#BEF264"), 0.9f - k * 0.2f)
            stroke.strokeWidth = 3f - k * 0.6f
            canvas.drawArc(rect, spin * (1f + k * 0.3f) + k * 120f, 200f, false, stroke)
        }
        fill.color = alpha(Color.WHITE, 0.9f)
        canvas.drawCircle(x, y, 4.5f, fill)
    }

    /** Linha quebrada de raio de (x0,y0) a (x1,y1). */
    private fun bolt(canvas: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, segments: Int, jitter: Float) {
        path.reset()
        path.moveTo(x0, y0)
        for (i in 1 until segments) {
            val f = i.toFloat() / segments
            path.lineTo(
                x0 + (x1 - x0) * f + (Random.nextFloat() - 0.5f) * jitter,
                y0 + (y1 - y0) * f + (Random.nextFloat() - 0.5f) * jitter,
            )
        }
        path.lineTo(x1, y1)
        canvas.drawPath(path, stroke)
    }

    private fun drawThunder(canvas: Canvas, x: Float, y: Float, trail: List<Pair<Float, Float>>) {
        // rastro em zigue-zague, redesenhado a cada quadro
        if (trail.size >= 2) {
            stroke.color = alpha(c("#67E8F9"), 0.7f)
            stroke.strokeWidth = 2.5f
            path.reset()
            trail.forEachIndexed { i, (px, py) ->
                val j = (Random.nextFloat() - 0.5f) * 7f
                if (i == 0) path.moveTo(px + j, py - j) else path.lineTo(px + j, py - j)
            }
            canvas.drawPath(path, stroke)
            stroke.color = alpha(Color.WHITE, 0.8f)
            stroke.strokeWidth = 1f
            canvas.drawPath(path, stroke)
        }
        glow(canvas, x, y, 30f, alpha(c("#A5F3FC"), 0.6f), alpha(c("#0891B2"), 0.25f))
        // raios saindo da esfera
        stroke.strokeWidth = 1.8f
        repeat(4) {
            val a = Random.nextFloat() * 2f * PI.toFloat()
            val len = 16f + Random.nextFloat() * 14f
            stroke.color = if (it % 2 == 0) Color.WHITE else c("#67E8F9")
            bolt(canvas, x, y, x + cos(a) * len, y + sin(a) * len, 4, 7f)
        }
        fill.shader = RadialGradient(x, y, 9f, intArrayOf(Color.WHITE, c("#CFFAFE"), c("#22D3EE")), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y, 9f, fill)
        fill.shader = null
    }

    private val ROCK = floatArrayOf(1f, 0.82f, 1.05f, 0.9f, 0.78f, 1f, 0.86f)

    private fun drawEarth(canvas: Canvas, x: Float, y: Float, trail: List<Pair<Float, Float>>, t: Float) {
        // poeira
        trail.forEachIndexed { i, (px, py) ->
            if (i % 3 != 0) return@forEachIndexed
            val f = i.toFloat() / max(1, trail.size - 1)
            fill.color = alpha(c("#A8A29E"), 0.12f + 0.3f * f)
            canvas.drawCircle(px, py, 3f + f * 6f, fill)
        }
        // pedra irregular girando
        val rot = t * 9f
        path.reset()
        for (k in ROCK.indices) {
            val a = rot + k * (2f * PI.toFloat() / ROCK.size)
            val r = 13f * ROCK[k]
            if (k == 0) path.moveTo(x + cos(a) * r, y + sin(a) * r) else path.lineTo(x + cos(a) * r, y + sin(a) * r)
        }
        path.close()
        fill.shader = RadialGradient(x - 4f, y - 4f, 16f, intArrayOf(c("#D6A86A"), c("#92400E"), c("#44403C")), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        canvas.drawPath(path, fill)
        fill.shader = null
        stroke.color = c("#292524")
        stroke.strokeWidth = 2f
        canvas.drawPath(path, stroke)
        // trincas
        stroke.color = alpha(c("#1C1917"), 0.7f)
        stroke.strokeWidth = 1.2f
        canvas.drawLine(x + cos(rot) * 2f, y + sin(rot) * 2f, x + cos(rot + 1f) * 9f, y + sin(rot + 1f) * 9f, stroke)
        canvas.drawLine(x, y, x + cos(rot + 3f) * 8f, y + sin(rot + 3f) * 8f, stroke)
    }

    // ───────────────────────────── efeitos no ninja ─────────────────────────────

    /** Estado visível de um lutador para os efeitos. */
    data class StatusLook(
        val burn: Int,
        val poison: Int,
        val paralyzed: Boolean,
        val sealed: Boolean,
        val slowed: Boolean,
        val suppress: Int,
        val shield: Int,
        val immune: Boolean,
        val ironWillReady: Boolean,
    )

    /**
     * Efeitos desenhados no corpo: chamas, bolhas de veneno, raios da paralisia, selo,
     * gelo da lentidão, aura do suprimido e a bolha do escudo. [feetY] é o chão; [h] a altura.
     */
    fun drawStatusOnBody(canvas: Canvas, x: Float, feetY: Float, h: Float, w: Float, s: StatusLook, t: Float) {
        val cy = feetY - h * 0.5f
        val halfW = max(18f, w * 0.38f)

        if (s.suppress > 0) {
            // aura vermelha pulsando e setas para baixo sobre a cabeça
            val pulse = 0.5f + 0.5f * sin(t * 6f)
            glow(canvas, x, cy, h * 0.75f, alpha(c("#DC2626"), 0.18f + 0.12f * pulse), alpha(c("#7F1D1D"), 0.08f))
            for (k in 0 until 2) {
                val yy = feetY - h - 30f + k * 8f + (t * 20f % 8f)
                stroke.color = alpha(c("#F87171"), 0.9f - k * 0.3f)
                stroke.strokeWidth = 3f
                canvas.drawLine(x - 7f, yy, x, yy + 6f, stroke)
                canvas.drawLine(x, yy + 6f, x + 7f, yy, stroke)
            }
        }

        if (s.slowed) {
            // gelo nos pés: elipse azul-clara e cristais
            rect.set(x - halfW - 6f, feetY - 6f, x + halfW + 6f, feetY + 6f)
            fill.color = alpha(c("#BAE6FD"), 0.55f)
            canvas.drawOval(rect, fill)
            for (k in -2..2) {
                val bx = x + k * halfW * 0.45f
                val hh = 18f - abs(k) * 2f
                path.reset()
                path.moveTo(bx - 4f, feetY)
                path.lineTo(bx, feetY - hh)
                path.lineTo(bx + 4f, feetY)
                path.close()
                fill.color = alpha(c("#E0F2FE"), 0.9f)
                canvas.drawPath(path, fill)
                stroke.color = alpha(c("#38BDF8"), 0.9f)
                stroke.strokeWidth = 1.2f
                canvas.drawPath(path, stroke)
            }
        }

        if (s.sealed) {
            // selo: círculo roxo girando nos pés, com marcas
            val rot = t * 90f
            rect.set(x - halfW - 14f, feetY - 9f, x + halfW + 14f, feetY + 9f)
            stroke.color = alpha(c("#A855F7"), 0.95f)
            stroke.strokeWidth = 2.5f
            canvas.drawOval(rect, stroke)
            stroke.strokeWidth = 3.5f
            for (k in 0 until 8) {
                canvas.drawArc(rect, rot + k * 45f, 12f, false, stroke)
            }
            // corrente fina subindo pelo corpo
            stroke.color = alpha(c("#C084FC"), 0.7f)
            stroke.strokeWidth = 1.6f
            for (k in 0 until 4) {
                val yy = feetY - 8f - k * (h * 0.18f)
                rect.set(x - 5f, yy - 4f, x + 5f, yy + 4f)
                canvas.drawOval(rect, stroke)
            }
        }

        if (s.poison > 0) {
            // bolhas roxas subindo
            for (k in 0 until 5) {
                val phase = (t * 0.9f + k * 0.21f) % 1f
                val bx = x + sin(k * 2.1f + t * 2f) * halfW * 0.8f
                val by = feetY - phase * h * 1.05f
                fill.color = alpha(if (k % 2 == 0) c("#A855F7") else c("#4ADE80"), 0.75f * (1f - phase))
                canvas.drawCircle(bx, by, 3f + (k % 3), fill)
            }
        }

        if (s.burn > 0) {
            // chamas tremendo em volta do corpo
            for (k in 0 until 4) {
                val bx = x + (k - 1.5f) * halfW * 0.55f
                val base = feetY - h * (0.15f + 0.22f * (k % 2))
                val len = 16f + sin(t * 19f + k * 1.7f) * 5f
                path.reset()
                path.moveTo(bx - 5f, base)
                path.quadTo(bx - 4f, base - len * 0.6f, bx + sin(t * 13f + k) * 3f, base - len)
                path.quadTo(bx + 4f, base - len * 0.6f, bx + 5f, base)
                path.close()
                fill.color = alpha(c("#F97316"), 0.85f)
                canvas.drawPath(path, fill)
                fill.color = alpha(c("#FDE047"), 0.9f)
                canvas.drawCircle(bx, base - 3f, 2.5f, fill)
            }
        }

        if (s.paralyzed) {
            // raios amarelos em volta do corpo
            stroke.strokeWidth = 2f
            repeat(3) {
                val a0 = Random.nextFloat() * 2f * PI.toFloat()
                val r = halfW + 8f
                stroke.color = if (it == 0) Color.WHITE else c("#FDE047")
                bolt(canvas, x + cos(a0) * r, cy + sin(a0) * h * 0.45f, x + cos(a0 + 1.2f) * r, cy + sin(a0 + 1.2f) * h * 0.45f, 5, 10f)
            }
        }

        if (s.shield > 0) {
            // bolha hexagonal do escudo
            val r = max(h * 0.62f, 40f)
            val pulse = 1f + sin(t * 4f) * 0.03f
            path.reset()
            for (k in 0 until 6) {
                val a = PI.toFloat() / 6f + k * PI.toFloat() / 3f
                val px = x + cos(a) * r * 0.8f * pulse
                val py = cy + sin(a) * r * pulse
                if (k == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            path.close()
            fill.color = alpha(c("#38BDF8"), 0.14f)
            canvas.drawPath(path, fill)
            stroke.color = alpha(c("#7DD3FC"), 0.85f)
            stroke.strokeWidth = 2.5f
            canvas.drawPath(path, stroke)
        }

        if (s.immune) {
            stroke.color = alpha(c("#FACC15"), 0.7f)
            stroke.strokeWidth = 1.5f
            rect.set(x - 12f, feetY - h - 26f, x + 12f, feetY - h - 20f)
            canvas.drawOval(rect, stroke)
        }
    }

    /** Selo colorido com texto (efeitos em cima, por cor; benefícios com borda). */
    private data class Badge(val label: String, val color: Int, val buff: Boolean)

    /** Selos sobre a barra de vida: negativos à esquerda, benefícios à direita. [y] = base dos selos. */
    fun drawBadges(canvas: Canvas, x: Float, y: Float, s: StatusLook, typeface: android.graphics.Typeface?) {
        val badges = buildList {
            if (s.burn > 0) add(Badge("CHAMAS ${s.burn}", c("#EA580C"), false))
            if (s.poison > 0) add(Badge("VENENO ${s.poison}", c("#9333EA"), false))
            if (s.paralyzed) add(Badge("PARALISIA", c("#CA8A04"), false))
            if (s.sealed) add(Badge("SELADO", c("#7C3AED"), false))
            if (s.slowed) add(Badge("LENTO", c("#0284C7"), false))
            if (s.suppress > 0) add(Badge("SUPRIMIDO ${s.suppress}", c("#DC2626"), false))
            if (s.shield > 0) add(Badge("ESCUDO ${s.shield}", c("#0EA5E9"), true))
            if (s.immune) add(Badge("IMUNE", c("#CA8A04"), true))
            if (s.ironWillReady) add(Badge("FERRO", c("#64748B"), true))
        }
        if (badges.isEmpty()) return
        text.typeface = typeface
        text.textSize = 8.5f
        val gap = 3f
        val widths = badges.map { text.measureText(it.label) + 8f }
        val total = widths.sum() + gap * (badges.size - 1)
        var left = x - total / 2f
        badges.forEachIndexed { i, b ->
            val w = widths[i]
            rect.set(left, y - 11f, left + w, y)
            fill.color = if (b.buff) alpha(c("#0B1220"), 0.85f) else b.color
            canvas.drawRoundRect(rect, 5f, 5f, fill)
            if (b.buff) {
                stroke.color = b.color
                stroke.strokeWidth = 1.4f
                canvas.drawRoundRect(rect, 5f, 5f, stroke)
            }
            text.color = if (b.buff) b.color else Color.WHITE
            canvas.drawText(b.label, left + w / 2f, y - 3f, text)
            left += w + gap
        }
    }

    /** Cor de cada efeito, para o destaque no momento em que ele é aplicado. */
    fun statusColor(label: String): Int = when (label) {
        "Chamas" -> c("#F97316")
        "Veneno" -> c("#A855F7")
        "Paralisia" -> c("#FDE047")
        "Selado" -> c("#A78BFA")
        "Lento" -> c("#7DD3FC")
        "Suprimido" -> c("#F87171")
        "Vontade de Ferro", "Imune à paralisia" -> c("#E2E8F0")
        else -> c("#FDE047")
    }
}
