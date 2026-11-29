package com.example.engine

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Vento ao estilo GunBound: sopra em qualquer direção.
 *
 * [angleDeg] segue as coordenadas da tela: 0° para a direita, 90° para baixo,
 * 180° para a esquerda e 270° para cima.
 */
data class Wind(val strength: Float, val angleDeg: Int) {

    /** Aceleração horizontal aplicada ao projétil (positiva = para a direita). */
    val accelX: Float = cos(angleDeg * PI / 180.0).toFloat() * strength * FORCE

    /** Aceleração vertical somada à gravidade (positiva = para baixo). */
    val accelY: Float = sin(angleDeg * PI / 180.0).toFloat() * strength * FORCE

    companion object {
        const val MAX_STRENGTH = 8f
        /** Aceleração por ponto de intensidade. No máximo (112) fica bem abaixo da gravidade (720). */
        const val FORCE = 14f

        val CALM = Wind(0f, 0)

        fun random(random: Random = Random): Wind = Wind(
            strength = (random.nextFloat() * MAX_STRENGTH * 10f).roundToInt() / 10f,
            angleDeg = random.nextInt(360),
        )
    }
}
