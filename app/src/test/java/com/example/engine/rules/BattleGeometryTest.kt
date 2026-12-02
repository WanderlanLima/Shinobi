package com.example.engine.rules

import com.example.engine.BattleEngine
import com.example.engine.BattleGeometry
import com.example.engine.BattleGeometry.Body
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Alcance dos golpes que atravessam e de área nas posições reais do 3 contra 3.
 * (A etapa 3 passou nos testes de regra, mas com alcance curto demais o efeito quase nunca
 * acontecia no mapa. Estes testes usam as distâncias do jogo.)
 */
class BattleGeometryTest {
    private val worldW = BattleEngine.WORLD_W.toFloat()
    private val margin = BattleEngine.SPAWN_MARGIN
    private val bodyH = 90f
    private val ground = 600f

    /** Vizinhos de faixa, da esquerda para a direita, em [layouts] partidas 3v3 sorteadas. */
    private fun neighbourPairs(layouts: Int): List<Pair<Float, Float>> {
        val random = Random(7)
        return (0 until layouts).flatMap {
            val xs = BattleGeometry.spawnPositions(6, worldW, margin, random).sorted()
            xs.zipWithNext()
        }
    }

    @Test
    fun `area pega o vizinho de faixa na maioria das partidas`() {
        val pairs = neighbourPairs(2000)
        val reached = pairs.count { (a, b) ->
            // tiro no peito do primeiro; vizinho no mesmo nível de chão
            BattleGeometry.inArea(a, ground - bodyH * 0.5f, Body(b, ground, bodyH))
        }
        val share = reached.toFloat() / pairs.size
        assertTrue("área alcançou o vizinho em ${(share * 100).toInt()}%", share >= 0.65f)
    }

    @Test
    fun `atravessa pega o proximo da faixa no sentido do tiro`() {
        val pairs = neighbourPairs(2000)
        val reached = pairs.count { (a, b) ->
            BattleGeometry.inLine(a, ground - bodyH * 0.5f, 1, Body(b, ground, bodyH))
        }
        val share = reached.toFloat() / pairs.size
        assertTrue("linha alcançou o vizinho em ${(share * 100).toInt()}%", share >= 0.99f)
    }

    @Test
    fun `atravessa so vai para frente e ate o alcance`() {
        val y = ground - bodyH * 0.5f
        assertFalse(BattleGeometry.inLine(500f, y, 1, Body(400f, ground, bodyH))) // atrás
        assertTrue(BattleGeometry.inLine(500f, y, -1, Body(400f, ground, bodyH))) // tiro para a esquerda
        assertFalse(BattleGeometry.inLine(500f, y, 1, Body(500f + BattleGeometry.LINE_RANGE + 1f, ground, bodyH)))
    }

    @Test
    fun `atravessa tolera desnivel de terreno mas nao alturas muito diferentes`() {
        val y = ground - bodyH * 0.5f
        assertTrue(BattleGeometry.inLine(500f, y, 1, Body(800f, ground - 100f, bodyH)))
        assertFalse(BattleGeometry.inLine(500f, y, 1, Body(800f, ground - 300f, bodyH)))
    }

    @Test
    fun `um contra um nasce nas pontas`() {
        val xs = BattleGeometry.spawnPositions(2, worldW, margin)
        assertTrue(xs[1] - xs[0] > BattleGeometry.LINE_RANGE)
    }
}
