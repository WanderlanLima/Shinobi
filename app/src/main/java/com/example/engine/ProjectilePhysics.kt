package com.example.engine

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Física do tiro, a mesma para o tiro de verdade, a linha de mira na tela e a mira do
 * computador.
 *
 * Todos avançam em passos fixos de [STEP], então a trajetória prevista e a real são idênticas
 * para o mesmo vento. O elemento do ninja muda o movimento por [Motion] (resistência ao vento,
 * velocidade, gravidade e quiques), e essa mudança vale para os três.
 *
 * Sem dependência do Android, para ser testada direto no computador.
 */
object ProjectilePhysics {
    const val GRAVITY = 720f

    /** Passo fixo da simulação, em segundos (240 passos por segundo). */
    const val STEP = 1f / 240f

    private const val MIN_SPEED = 260f
    private const val SPEED_RANGE = 760f

    /** Raio usado para descobrir a inclinação do terreno no ponto do quique. */
    private const val NORMAL_PROBE = 8f
    private const val NORMAL_SAMPLES = 12

    /**
     * Como o elemento muda o tiro. [windFactor]: quanto do vento o tiro sente (1 = todo);
     * [speedFactor]: velocidade de saída; [gravityFactor]: gravidade (menos = mais reto);
     * [bounces]: quiques no terreno antes de explodir; [restitution]: velocidade que sobra
     * em cada quique.
     */
    data class Motion(
        val windFactor: Float = 1f,
        val speedFactor: Float = 1f,
        val gravityFactor: Float = 1f,
        val bounces: Int = 0,
        val restitution: Float = 0.55f,
    ) {
        companion object {
            val NEUTRAL = Motion()
        }
    }

    class State(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        var bouncesLeft: Int = 0,
    )

    enum class Contact { NONE, BOUNCED, LANDED }

    /** Velocidade de saída para uma força de 0 a 1 (sem o efeito do elemento). */
    fun launchSpeed(power: Float): Float = MIN_SPEED + SPEED_RANGE * power

    fun launch(x: Float, y: Float, angle: Float, power: Float, motion: Motion = Motion.NEUTRAL): State {
        val speed = launchSpeed(power) * motion.speedFactor
        return State(x, y, cos(angle) * speed, sin(angle) * speed, motion.bounces)
    }

    /** Avança um passo fixo: o vento e a gravidade mudam a velocidade, e ela move o tiro. */
    fun step(s: State, wind: Wind, motion: Motion = Motion.NEUTRAL) {
        s.vx += wind.accelX * motion.windFactor * STEP
        s.vy += (GRAVITY * motion.gravityFactor + wind.accelY * motion.windFactor) * STEP
        s.x += s.vx * STEP
        s.y += s.vy * STEP
    }

    /**
     * Um passo com o terreno: se o tiro entrou no chão e ainda tem quique, ele volta para o
     * ponto anterior e é refletido pela inclinação do terreno, perdendo velocidade; sem
     * quique, ele pousou (é aí que explode).
     */
    fun advance(s: State, wind: Wind, motion: Motion, isSolid: (Float, Float) -> Boolean): Contact {
        val prevX = s.x
        val prevY = s.y
        step(s, wind, motion)
        if (!isSolid(s.x, s.y)) return Contact.NONE
        if (s.bouncesLeft <= 0) return Contact.LANDED

        // Normal do terreno: aponta para longe das amostras sólidas em volta do contato.
        var nx = 0f
        var ny = 0f
        for (k in 0 until NORMAL_SAMPLES) {
            val a = (k * 2.0 * PI / NORMAL_SAMPLES).toFloat()
            val ox = cos(a) * NORMAL_PROBE
            val oy = sin(a) * NORMAL_PROBE
            if (isSolid(s.x + ox, s.y + oy)) {
                nx -= ox
                ny -= oy
            }
        }
        val len = hypot(nx, ny)
        if (len < 1e-3f) {
            nx = 0f
            ny = -1f
        } else {
            nx /= len
            ny /= len
        }
        val dot = s.vx * nx + s.vy * ny
        if (dot < 0f) {
            s.vx -= 2f * dot * nx
            s.vy -= 2f * dot * ny
        }
        s.vx *= motion.restitution
        s.vy *= motion.restitution
        s.x = prevX
        s.y = prevY
        s.bouncesLeft--
        return Contact.BOUNCED
    }

    /** Quantos passos fixos cabem em [seconds] (arredondado para o mais próximo). */
    fun stepsFor(seconds: Float): Int = Math.round(seconds / STEP)
}
