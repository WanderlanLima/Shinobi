package com.example.engine

import kotlin.math.max

/**
 * Posição do golpe em relação aos pés do atacante, em unidades do mundo.
 * [forward] cresce para a frente do ninja; [vertical] é negativo para cima.
 */
data class ImpactOffset(val forward: Float, val vertical: Float, val timeMs: Int = 0)

/** Um quadro da animação já renderizado (pixels ARGB), com o ninja virado para a direita. */
class ImpactFrame(val pixels: IntArray, val width: Int, val height: Int, val timeMs: Int = 0)

/**
 * Descobre onde a explosão/golpe é desenhada dentro do spritesheet.
 * Sem dependências de Android para poder ser testado isoladamente.
 */
object ImpactLocator {

    private const val MIN_ALPHA = 40
    private const val MIN_FORWARD_PIXELS = 12

    private fun weightOf(argb: Int): Float {
        val a = argb ushr 24 and 0xFF
        if (a < MIN_ALPHA) return 0f
        val r = argb shr 16 and 0xFF
        val g = argb shr 8 and 0xFF
        val b = argb and 0xFF
        // Brilho ao quadrado: o clarão da explosão pesa mais que fumaça, rastro ou sombra.
        val light = max(r, max(g, b)) / 255f
        val alpha = a / 255f
        return alpha * alpha * (0.15f + light * light)
    }

    /**
     * @param originX posição dos pés do atacante dentro do quadro, em pixels (idem [originY])
     * @param worldPerPixel quantas unidades do mundo cada pixel do quadro representa
     * @param bodyReach até esta distância à frente dos pés os pixels são considerados o próprio corpo
     * @return o centro (mediana ponderada) do quadro com mais efeito à frente, ou null se não houver
     */
    fun locate(
        frames: List<ImpactFrame>,
        originX: Float,
        originY: Float,
        worldPerPixel: Float,
        bodyReach: Float,
    ): ImpactOffset? {
        val firstColumn = max(0, (originX + bodyReach / worldPerPixel).toInt())
        var best: ImpactFrame? = null
        var bestMass = 0f
        for (frame in frames) {
            var mass = 0f
            var count = 0
            for (y in 0 until frame.height) {
                for (x in firstColumn until frame.width) {
                    val w = weightOf(frame.pixels[y * frame.width + x])
                    if (w > 0f) {
                        mass += w
                        count++
                    }
                }
            }
            if (count >= MIN_FORWARD_PIXELS && mass > bestMass) {
                bestMass = mass
                best = frame
            }
        }
        val frame = best ?: return null

        val columns = FloatArray(frame.width)
        val rows = FloatArray(frame.height)
        for (y in 0 until frame.height) {
            for (x in firstColumn until frame.width) {
                val w = weightOf(frame.pixels[y * frame.width + x])
                columns[x] += w
                rows[y] += w
            }
        }
        return ImpactOffset(
            forward = (median(columns, bestMass) - originX) * worldPerPixel,
            vertical = (median(rows, bestMass) - originY) * worldPerPixel,
            timeMs = frame.timeMs,
        )
    }

    private fun median(histogram: FloatArray, total: Float): Float {
        var acc = 0f
        for (i in histogram.indices) {
            acc += histogram[i]
            if (acc >= total * 0.5f) return i + 0.5f
        }
        return histogram.size / 2f
    }

    /**
     * Momentos da animação em que vale procurar a explosão.
     * Com `impactMs` marcado pelo Studio, mede só no instante do golpe: é ali que o Studio
     * calcula o alcance (impactReachPx). Quadros depois do golpe mostram a explosão já crescida
     * e deslocada, e o ninja pararia longe demais do alvo.
     */
    fun sampleTimesMs(durationMs: Int, impactMs: List<Int>?): List<Int> {
        val duration = max(1, durationMs)
        val marked = impactMs.orEmpty().filter { it in 0 until duration }
        if (marked.isNotEmpty()) {
            return marked.map { it.coerceAtMost(duration - 1) }.distinct()
        }
        return (0 until 24).map { (duration * (0.15f + 0.75f * it / 23f)).toInt() }.distinct()
    }
}
