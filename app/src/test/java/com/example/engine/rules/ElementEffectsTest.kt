package com.example.engine.rules

import com.example.engine.ProjectilePhysics
import com.example.engine.ProjectilePhysics.Contact
import com.example.engine.Wind
import com.example.model.NatureKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs

class ElementEffectsTest {
    private val rules = ElementRules()
    private val angle = (-PI / 4).toFloat()

    @Test
    fun `ciclo de vantagens`() {
        val cycle = listOf(NatureKey.FIRE, NatureKey.WIND, NatureKey.THUNDER, NatureKey.EARTH, NatureKey.WATER)
        for (i in cycle.indices) {
            val a = cycle[i]
            val b = cycle[(i + 1) % cycle.size]
            assertEquals("$a vence $b", 1.1f, ElementEffects.advantage(a, b, rules), 1e-4f)
            assertEquals("$b perde para $a", 0.9f, ElementEffects.advantage(b, a, rules), 1e-4f)
        }
        assertEquals(1f, ElementEffects.advantage(NatureKey.FIRE, NatureKey.FIRE, rules))
        assertEquals(1f, ElementEffects.advantage(NatureKey.FIRE, NatureKey.EARTH, rules))
    }

    @Test
    fun `vantagem entra no dano`() {
        val combat = CombatRules(BalanceRules())
        assertEquals(26, combat.strikeDamage(24, 1f, isCrit = false, advantage = 1.1f))
        assertEquals(22, combat.strikeDamage(24, 1f, isCrit = false, advantage = 0.9f))
    }

    /** Onde o tiro volta à altura de saída (chão plano em y = 0). */
    private fun landingX(nature: NatureKey, wind: Wind, power: Float = 0.6f): Float {
        val motion = ElementEffects.motionFor(nature, rules)
        val s = ProjectilePhysics.launch(0f, -1f, angle, power, motion)
        repeat(ProjectilePhysics.stepsFor(10f)) {
            if (ProjectilePhysics.advance(s, wind, motion) { _, y -> y >= 0f } == Contact.LANDED) return s.x
        }
        error("não pousou")
    }

    @Test
    fun `vento sofre menos com o vento`() {
        val strong = Wind(8f, 180)
        val driftFire = abs(landingX(NatureKey.FIRE, strong) - landingX(NatureKey.FIRE, Wind.CALM))
        val driftWind = abs(landingX(NatureKey.WIND, strong) - landingX(NatureKey.WIND, Wind.CALM))
        assertTrue("desvio do Vento $driftWind < Fogo $driftFire", driftWind < driftFire * 0.7f)
    }

    @Test
    fun `relampago vai mais longe com a mesma forca`() {
        assertTrue(landingX(NatureKey.THUNDER, Wind.CALM) > landingX(NatureKey.FIRE, Wind.CALM) * 1.4f)
    }

    @Test
    fun `agua quica uma vez e depois pousa`() {
        val motion = ElementEffects.motionFor(NatureKey.WATER, rules)
        val s = ProjectilePhysics.launch(0f, -1f, angle, 0.6f, motion)
        val contacts = mutableListOf<Contact>()
        for (i in 0 until ProjectilePhysics.stepsFor(10f)) {
            val c = ProjectilePhysics.advance(s, Wind.CALM, motion) { _, y -> y >= 0f }
            if (c != Contact.NONE) contacts.add(c)
            if (c == Contact.LANDED) break
            if (c == Contact.BOUNCED) assertTrue("depois do quique sobe", s.vy < 0f)
        }
        assertEquals(Contact.BOUNCED, contacts.first())
        assertEquals(listOf(Contact.BOUNCED, Contact.LANDED), contacts)
        // o quique leva o tiro mais longe do que o primeiro toque no chão
        assertTrue(s.x > landingX(NatureKey.FIRE, Wind.CALM))
    }

    @Test
    fun `fogo e terra nao mudam a trajetoria`() {
        assertEquals(ProjectilePhysics.Motion.NEUTRAL, ElementEffects.motionFor(NatureKey.FIRE, rules))
        assertEquals(ProjectilePhysics.Motion.NEUTRAL, ElementEffects.motionFor(NatureKey.EARTH, rules))
    }

    @Test
    fun `tabela le e confere a secao de elementos`() {
        val table = BalanceTableParser.parse(
            """{"versaoFormato": 1, "elementos": {"vantagem": 0.2, "aguaQuiques": 2, "fogoDano": 9}}"""
        )
        assertEquals(0.2f, table.rules.elements.advantage)
        assertEquals(2, table.rules.elements.waterBounces)
        assertEquals(9, table.rules.elements.fireDamage)
        assertEquals(1.12f, table.rules.elements.thunderSpeed) // padrão

        val problems = try {
            BalanceTableParser.parse("""{"versaoFormato": 1, "elementos": {"vantagem": 2, "aguaQuiques": 1.5}}""")
            emptyList()
        } catch (e: BalanceTableException) {
            e.problems
        }
        assertTrue(problems.toString(), problems.any { it.startsWith("elementos.vantagem") })
        assertTrue(problems.toString(), problems.any { it.startsWith("elementos.aguaQuiques") })
    }
}
