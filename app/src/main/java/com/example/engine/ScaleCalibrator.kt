package com.example.engine

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Confere se o `worldToPixelScale` de uma animação corresponde aos seus pixels.
 *
 * Alguns pacotes trazem sprites reduzidos mais do que o arquivo informa, e o ninja encolhe na
 * perseguição. Aqui o ninja parado é procurado dentro dos quadros, na altura dos pés, em vários
 * tamanhos. A escala só é trocada quando a semelhança é alta e a diferença é clara.
 */
object ScaleCalibrator {

    const val MIN_SCORE = 0.75f
    /** Só corrige quando o ninja sairia com menos de 90% do tamanho. */
    const val MAX_RATIO_TO_FIX = 0.90f
    private const val LOWEST_RATIO = 0.55f
    private const val HIGHEST_RATIO = 1.12f
    private const val SCALE_STEPS = 30
    private const val WORK_HEIGHT = 48f
    private const val MIN_TEMPLATE_PX = 20f
    private const val BACKGROUND = 90f
    private const val WIDE_SEARCH_FRAMES = 4

    class Gray(val width: Int, val height: Int, val pixels: FloatArray)

    /** Quadro recortado e a posição do seu canto em relação aos pés, em pixels da animação. */
    class Sprite(val image: Gray, val offsetX: Float, val offsetY: Float)

    data class Match(val ratio: Float, val score: Float, val atSearchLimit: Boolean)

    /** Converte pixels ARGB em tons de cinza sobre um fundo neutro. */
    fun toGray(argb: IntArray, width: Int, height: Int): Gray {
        val out = FloatArray(width * height)
        for (i in out.indices) {
            val c = argb[i]
            val a = (c ushr 24 and 0xFF) / 255f
            val lum = 0.299f * (c shr 16 and 0xFF) + 0.587f * (c shr 8 and 0xFF) + 0.114f * (c and 0xFF)
            out[i] = lum * a + BACKGROUND * (1f - a)
        }
        return Gray(width, height, out)
    }

    /** Redimensiona por média de área, para reduções não criarem serrilhado. */
    fun resize(src: Gray, width: Int, height: Int): Gray {
        val w = max(1, width)
        val h = max(1, height)
        val out = FloatArray(w * h)
        val sx = src.width.toFloat() / w
        val sy = src.height.toFloat() / h
        for (y in 0 until h) {
            val y0 = min(src.height - 1, floor(y * sy).toInt())
            val y1 = max(y0 + 1, min(src.height, ceil((y + 1) * sy).toInt()))
            for (x in 0 until w) {
                val x0 = min(src.width - 1, floor(x * sx).toInt())
                val x1 = max(x0 + 1, min(src.width, ceil((x + 1) * sx).toInt()))
                var sum = 0f
                for (yy in y0 until y1) for (xx in x0 until x1) sum += src.pixels[yy * src.width + xx]
                out[y * w + x] = sum / ((y1 - y0) * (x1 - x0))
            }
        }
        return Gray(w, h, out)
    }

    /**
     * @param idle quadros do ninja parado (offsets em pixels do idle)
     * @param frames quadros da animação conferida (offsets em pixels dela)
     * @param declared tamanho do pixel da animação em relação ao do idle, segundo o arquivo
     * @return a melhor correspondência, ou null se o ninja for pequeno demais para medir
     */
    fun measure(idle: List<Sprite>, frames: List<Sprite>, declared: Float): Match? {
        val near = search(idle, frames, declared, wide = false) ?: return null
        if (near.score >= MIN_SCORE) return near
        // o golpe pode terminar com o ninja deslocado para o lado: procura na largura toda
        val wide = search(idle, frames.takeLast(WIDE_SEARCH_FRAMES), declared, wide = true)
        return if (wide != null && wide.score > near.score) wide else near
    }

    private fun search(idle: List<Sprite>, frames: List<Sprite>, declared: Float, wide: Boolean): Match? {
        if (idle.isEmpty() || frames.isEmpty() || declared <= 0f) return null
        var bestScore = -1f
        var bestStep = -1
        var bestRatio = 1f
        for (step in 0 until SCALE_STEPS) {
            val ratio = LOWEST_RATIO + (HIGHEST_RATIO - LOWEST_RATIO) * step / (SCALE_STEPS - 1)
            val scale = declared * ratio
            for (base in idle) {
                val tw = base.image.width * scale
                val th = base.image.height * scale
                if (th < MIN_TEMPLATE_PX) continue
                // trabalha em baixa resolução: basta para a precisão de ~2% e é muito mais rápido
                val work = min(1f, WORK_HEIGHT / th)
                val template = resize(base.image, (tw * work).roundToInt(), (th * work).roundToInt())
                val prepared = Prepared.of(template) ?: continue
                for (frame in frames) {
                    val target = if (work < 1f) {
                        resize(frame.image, (frame.image.width * work).roundToInt(), (frame.image.height * work).roundToInt())
                    } else {
                        frame.image
                    }
                    val expectedX = ((base.offsetX * scale - frame.offsetX) * work).roundToInt()
                    val expectedY = ((base.offsetY * scale - frame.offsetY) * work).roundToInt()
                    val reachX = max(3, (template.width * 0.35f).roundToInt())
                    val reachY = max(3, (template.height * 0.12f).roundToInt())
                    val columns = if (wide) {
                        -reachX..max(-reachX, target.width - template.width + reachX)
                    } else {
                        expectedX - reachX..expectedX + reachX
                    }
                    for (y in expectedY - reachY..expectedY + reachY) {
                        for (x in columns) {
                            val score = prepared.correlate(target, x, y)
                            if (score > bestScore) {
                                bestScore = score
                                bestStep = step
                                bestRatio = ratio
                            }
                        }
                    }
                }
            }
        }
        if (bestStep < 0) return null
        return Match(bestRatio, bestScore, bestStep == 0 || bestStep == SCALE_STEPS - 1)
    }

    /** Fator a aplicar sobre a escala do arquivo, ou null quando ela deve ser mantida. */
    fun correction(match: Match?): Float? = match
        ?.takeIf { !it.atSearchLimit && it.score >= MIN_SCORE && it.ratio < MAX_RATIO_TO_FIX }
        ?.ratio

    /* ---------- Consenso entre poses de referência ---------- */

    /** Semelhança mínima de cada referência no voto por consenso. */
    const val CONSENSUS_MIN_SCORE = 0.40f
    /** Quantas referências precisam concordar. */
    const val CONSENSUS_MIN_VOTES = 3
    /** Diferença máxima entre a menor e a maior medida aceita. */
    const val CONSENSUS_MAX_SPREAD = 0.12f

    /**
     * Quadros de uma pose de referência (idle, corrida, carga...) já na escala do idle.
     * @param declared tamanho do pixel da animação conferida em relação ao desta referência
     */
    class Reference(val sprites: List<Sprite>, val declared: Float)

    /**
     * Mede a animação contra uma referência, devolvendo a correspondência mesmo quando a
     * semelhança é baixa, para entrar no voto por consenso.
     */
    fun measureAgainst(reference: Reference, frames: List<Sprite>): Match? =
        measure(reference.sprites, frames, reference.declared)

    /**
     * O voto por consenso só vale a pena (cada referência custa uma busca) quando o idle,
     * mesmo sem semelhança suficiente, já aponta um ninja menor.
     */
    fun worthConsensus(idleMatch: Match?): Boolean = idleMatch != null && idleMatch.ratio < MAX_RATIO_TO_FIX

    /**
     * Quando nenhuma pose sozinha é parecida o bastante (golpes com pose muito diferente do idle,
     * como a perseguição), várias poses medindo o mesmo tamanho ainda dão uma resposta confiável.
     * @return fator a aplicar, ou null quando não há concordância clara de que o ninja encolheu
     */
    fun consensusCorrection(matches: List<Match?>): Float? {
        val votes = matches.filterNotNull()
            .filter { !it.atSearchLimit && it.score >= CONSENSUS_MIN_SCORE }
            .map { it.ratio }
            .sorted()
        if (votes.size < CONSENSUS_MIN_VOTES) return null
        if (votes.last() - votes.first() > CONSENSUS_MAX_SPREAD) return null
        val median = if (votes.size % 2 == 1) {
            votes[votes.size / 2]
        } else {
            (votes[votes.size / 2 - 1] + votes[votes.size / 2]) / 2f
        }
        return median.takeIf { it < MAX_RATIO_TO_FIX }
    }

    /** Modelo já centrado na média, para a correlação normalizada. */
    private class Prepared(val width: Int, val height: Int, val centered: FloatArray, val energy: Float) {

        fun correlate(target: Gray, left: Int, top: Int): Float {
            var sum = 0f
            var sumSq = 0f
            var cross = 0f
            var i = 0
            for (y in top until top + height) {
                val inside = y >= 0 && y < target.height
                for (x in left until left + width) {
                    val v = if (inside && x >= 0 && x < target.width) target.pixels[y * target.width + x] else BACKGROUND
                    sum += v
                    sumSq += v * v
                    cross += v * centered[i++]
                }
            }
            val variance = sumSq - sum * sum / (width * height)
            return if (variance < 1f) -1f else cross / sqrt(variance * energy)
        }

        companion object {
            fun of(image: Gray): Prepared? {
                var mean = 0f
                for (v in image.pixels) mean += v
                mean /= image.pixels.size
                var energy = 0f
                val centered = FloatArray(image.pixels.size) {
                    val d = image.pixels[it] - mean
                    energy += d * d
                    d
                }
                return if (energy < 1f) null else Prepared(image.width, image.height, centered, energy)
            }
        }
    }
}
