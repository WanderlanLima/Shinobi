package com.example.engine

import kotlin.math.cos
import kotlin.math.sin

/**
 * Física do tiro, a mesma para o tiro de verdade, a linha de mira na tela e a mira do
 * computador.
 *
 * Antes eram três contas separadas: o tiro avançava em passos que dependiam da taxa de
 * quadros, e a mira e o computador previam a trajetória em passos de 1/60 s. As previsões
 * não batiam exatamente com o tiro. Agora todos avançam em passos fixos de [STEP], então a
 * trajetória prevista e a real são idênticas para o mesmo vento.
 *
 * Sem dependência do Android, para ser testada direto no computador. É aqui que a etapa
 * "elementos que mudam o tiro" vai entrar (velocidade, quique, efeito do vento por elemento).
 */
object ProjectilePhysics {
    const val GRAVITY = 720f

    /** Passo fixo da simulação, em segundos (240 passos por segundo). */
    const val STEP = 1f / 240f

    private const val MIN_SPEED = 260f
    private const val SPEED_RANGE = 760f

    class State(var x: Float, var y: Float, var vx: Float, var vy: Float)

    /** Velocidade de saída para uma força de 0 a 1. */
    fun launchSpeed(power: Float): Float = MIN_SPEED + SPEED_RANGE * power

    fun launch(x: Float, y: Float, angle: Float, power: Float): State {
        val speed = launchSpeed(power)
        return State(x, y, cos(angle) * speed, sin(angle) * speed)
    }

    /** Avança um passo fixo: o vento e a gravidade mudam a velocidade, e ela move o tiro. */
    fun step(s: State, wind: Wind) {
        s.vx += wind.accelX * STEP
        s.vy += (GRAVITY + wind.accelY) * STEP
        s.x += s.vx * STEP
        s.y += s.vy * STEP
    }

    /** Quantos passos fixos cabem em [seconds] (arredondado para o mais próximo). */
    fun stepsFor(seconds: Float): Int = Math.round(seconds / STEP)
}
