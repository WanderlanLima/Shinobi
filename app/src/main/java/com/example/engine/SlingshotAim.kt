package com.example.engine

import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Estilingue relativo: o ponto onde o polegar encosta é a âncora e o disparo vai no sentido
 * oposto ao puxão. Nada depende de onde o ninja está na tela. Coordenadas em dp.
 */
object SlingshotAim {
    /** Fração da largura da tela (a partir da esquerda) em que o toque puxa o estilingue. */
    const val ZONE_WIDTH_RATIO = 0.5f

    /** Movimento mínimo para um toque virar puxão (evita mira por toque acidental). */
    const val TOUCH_SLOP_DP = 8f

    /** Puxões mais fracos que isto não disparam: voltar o dedo à âncora cancela. */
    const val MIN_FIRE_POWER = 0.12f

    data class Pull(val angle: Float, val power: Float)

    fun isInZone(x: Float, viewWidth: Float): Boolean = x >= 0f && x <= viewWidth * ZONE_WIDTH_RATIO

    /** Distância de puxão para força total, proporcional à altura da tela. */
    fun maxPullDp(viewHeight: Float): Float = max(80f, min(130f, viewHeight * 0.3f))

    fun pull(anchorX: Float, anchorY: Float, x: Float, y: Float, maxPull: Float): Pull {
        val dx = anchorX - x
        val dy = anchorY - y
        return Pull(angle = atan2(dy, dx), power = min(1f, hypot(dx, dy) / max(1f, maxPull)))
    }
}
