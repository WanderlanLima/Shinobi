package com.example.engine

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

/**
 * Distâncias do campo de batalha: onde os ninjas nascem e quem um tiro que atravessa ou um
 * tiro de área alcança. Separado do motor (sem Android) para os testes usarem as mesmas
 * posições e alcances do jogo.
 */
object BattleGeometry {
    /** Largura do mundo da batalha. */
    const val WORLD_W = 1800

    /** Distância das bordas onde ninguém nasce. */
    const val SPAWN_MARGIN = 110f

    /** Golpe de área: pega quem tem o centro do corpo a até esta distância do impacto. */
    const val AREA_RADIUS = 300f

    /** Golpe que atravessa: segue em linha reta, na direção do tiro, por esta distância. */
    const val LINE_RANGE = 600f

    /** Folga vertical da linha, além da altura do corpo (o terreno não é plano). */
    const val LINE_HALF_HEIGHT = 90f

    /** Corpo de um lutador: [x] do centro, [feetY] dos pés e altura (a tela cresce para baixo). */
    data class Body(val x: Float, val feetY: Float, val height: Float) {
        val centerY: Float get() = feetY - height * 0.5f
    }

    fun inArea(impactX: Float, impactY: Float, body: Body): Boolean =
        hypot(impactX - body.x, impactY - body.centerY) < AREA_RADIUS

    /** [dir] = 1 para a direita, -1 para a esquerda (o sentido do tiro). */
    fun inLine(impactX: Float, impactY: Float, dir: Int, body: Body): Boolean {
        val ahead = (body.x - impactX) * dir
        return ahead > 0f && ahead <= LINE_RANGE &&
            abs(body.centerY - impactY) <= body.height * 0.5f + LINE_HALF_HEIGHT
    }

    /**
     * Posições de nascimento: 1 contra 1 nas pontas; em equipe, uma faixa por ninja, com um
     * pouco de variação, em ordem embaralhada (os times ficam misturados).
     */
    fun spawnPositions(count: Int, worldW: Float, margin: Float, random: Random = Random): List<Float> {
        if (count <= 2) return listOf(320f, worldW - 320f)
        val laneW = (worldW - margin * 2f) / count
        return (0 until count).map { i ->
            margin + laneW * (i + 0.5f) + (random.nextFloat() - 0.5f) * laneW * 0.5f
        }.shuffled(random)
    }
}
