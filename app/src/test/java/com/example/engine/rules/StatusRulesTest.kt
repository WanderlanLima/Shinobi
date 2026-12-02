package com.example.engine.rules

import com.example.model.StatusEffectKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class StatusRulesTest {

    private fun problemsOf(json: String): List<String> = try {
        BalanceTableParser.parse(json)
        emptyList()
    } catch (e: BalanceTableException) {
        e.problems
    }

    @Test
    fun `le efeitos e passiva de cada ninja`() {
        val table = BalanceTableParser.parse(
            """
            {"versaoFormato": 1,
             "efeitos": {"suprimidoDanoExtra": 0.2, "lentidaoTurnos": 3},
             "passivas": {"barreiraEscudo": 20},
             "ninjas": {"n1": {"efeitos": {"ataque": ["chamas"], "ogi": ["paralisia", "Suprimido"]},
                               "passiva": "barreira"}}}
            """.trimIndent()
        )
        val n1 = table.ninjas.getValue("n1")
        assertEquals(listOf(StatusKey.BURN), n1.statuses.attack)
        assertEquals(listOf(StatusKey.PARALYSIS, StatusKey.SUPPRESS), n1.statuses.ultimate)
        assertEquals(PassiveKey.BARRIER, n1.passive)
        assertEquals(0.2f, table.rules.statuses.suppressExtraDamage)
        assertEquals(3, table.rules.statuses.slowTurns)
        assertEquals(20, table.rules.passives.barrierShield)
    }

    @Test
    fun `paralisia so no ogi`() {
        val problems = problemsOf(
            """{"versaoFormato": 1, "ninjas": {"n1": {"efeitos": {"habilidade": ["paralisia"]}}}}"""
        )
        assertTrue(problems.toString(), problems.any { it.contains("paralisia só pode estar no ogi") })
    }

    @Test
    fun `recusa efeito e passiva desconhecidos`() {
        val problems = problemsOf(
            """{"versaoFormato": 1, "ninjas": {"n1": {"efeitos": {"ogi": ["congelar"]}, "passiva": "voar"}}}"""
        )
        assertTrue(problems.toString(), problems.any { it.startsWith("ninjas.n1.efeitos.ogi") })
        assertTrue(problems.toString(), problems.any { it.startsWith("ninjas.n1.passiva") })
    }

    @Test
    fun `efeitos da tabela sao garantidos e com a duracao das regras`() {
        val table = BalanceTable(
            rules = BalanceRules(statuses = StatusRules(sealTurns = 2)),
            ninjas = mapOf(
                "n1" to NinjaBalance(id = "n1", statuses = StatusLoadout(ultimate = listOf(StatusKey.SEAL))),
            ),
        )
        val kit = BalanceApplier.apply(BalanceTableTestKit.kit(), "n1", table)
        val seal = kit.ultimate.statusEffects.single()
        assertEquals(StatusEffectKind.SEAL, seal.kind)
        assertEquals(2, seal.turns)
        assertEquals(1f, seal.chance)
        assertTrue(kit.attack.statusEffects.isEmpty())
    }

    @Test
    fun `olho certeiro deixa o critico mais forte`() {
        val combat = CombatRules(BalanceRules())
        assertEquals(31, combat.strikeDamage(24, 1f, isCrit = true))
        assertEquals(36, combat.strikeDamage(24, 1f, isCrit = true, critBonus = 0.2f))
        assertEquals(24, combat.strikeDamage(24, 1f, isCrit = false, critBonus = 0.2f))
    }

    @Test
    fun `selamento no simulador impede o Ogi e enfraquece quem sofre`() {
        // Mesmo ninja; um deles sela no ataque normal. Selar todo acerto precisa ajudar.
        val plain = BattleSimulator.Fighter("a", "a", 100, 24)
        val sealer = plain.copy(id = "b", name = "b", statuses = StatusLoadout(attack = listOf(StatusKey.SEAL)))
        // Vantagem pequena (~52-53%), mas consistente: 6000 duelos separam do acaso.
        val sim = BattleSimulator(BalanceTable.DEFAULT, BattleSimulator.Settings(duelsPerPair = 6000))
        val report = sim.run(listOf(plain, sealer))
        val b = report.results.first { it.fighter.id == "b" }
        assertTrue("selador venceu ${b.winRate}", b.winRate > 0.51f)
    }

    @Test
    fun `vontade de ferro ignora o primeiro efeito`() {
        val sealer = BattleSimulator.Fighter("s", "s", 100, 24, statuses = StatusLoadout(attack = listOf(StatusKey.SEAL)))
        val plain = BattleSimulator.Fighter("p", "p", 100, 24)
        val iron = plain.copy(id = "i", passive = PassiveKey.IRON_WILL)
        val sim = BattleSimulator(BalanceTable.DEFAULT, BattleSimulator.Settings(duelsPerPair = 3000))
        val vsPlain = sim.run(listOf(sealer, plain)).results.first { it.fighter.id == "s" }.winRate
        val vsIron = sim.run(listOf(sealer, iron)).results.first { it.fighter.id == "s" }.winRate
        assertTrue("contra Vontade de Ferro ($vsIron) o selador vence menos que contra o comum ($vsPlain)", vsIron <= vsPlain)
    }
}
