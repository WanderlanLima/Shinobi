package com.example.engine.rules

import com.example.model.ActionChoice
import com.example.model.ActionSkillSpec
import com.example.model.ChaseState
import com.example.model.DynamicCombatKit
import com.example.model.NatureKey
import com.example.model.StatusEffectKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class BalanceTableTest {

    private fun problemsOf(json: String): List<String> = try {
        BalanceTableParser.parse(json)
        fail("a tabela deveria ter sido recusada")
        emptyList()
    } catch (e: BalanceTableException) {
        e.problems
    }

    /** O arquivo de verdade do repositório (balance/equilibrio.json) precisa ser aceito pelo app. */
    @Test
    fun `tabela do repositorio e valida`() {
        var dir: File? = File("").absoluteFile
        var file: File? = null
        while (dir != null && file == null) {
            file = File(dir, "balance/equilibrio.json").takeIf { it.exists() }
            dir = dir.parentFile
        }
        val table = BalanceTableParser.parse(requireNotNull(file) { "balance/equilibrio.json não encontrado" }.readText())
        assertTrue("a tabela precisa ter ninjas", table.ninjas.isNotEmpty())
    }

    @Test
    fun `le regras e ninjas`() {
        val table = BalanceTableParser.parse(
            """
            {"versaoFormato": 1,
             "regras": {"chakraPorTurno": 12, "custoHabilidade": 30, "multOgi": 2.5},
             "ninjas": {"vdfno_1": {"nome": "Shino", "elemento": "Terra", "vida": 110, "dano": 28, "critico": 0.08,
                                    "formatos": {"ataque": "unico", "habilidade": "Linha", "ogi": "area"}}}}
            """.trimIndent()
        )
        assertEquals(12f, table.rules.chakraPerTurn)
        assertEquals(30, table.rules.skillCost)
        assertEquals(2.5f, table.rules.ultimateMultiplier)
        assertEquals(20f, table.rules.chakraOnHit) // ausente: valor padrão
        val shino = table.ninjas.getValue("vdfno_1")
        assertEquals("terra", shino.nature)
        assertEquals(110, shino.maxHp)
        assertEquals(28, shino.baseDmg)
        assertEquals(ShotShapes(ShotShape.SINGLE, ShotShape.LINE, ShotShape.AREA), shino.shapes)
    }

    @Test
    fun `recusa JSON quebrado`() {
        assertTrue(problemsOf("{ ninjas: ").first().contains("JSON"))
    }

    @Test
    fun `recusa formato desconhecido`() {
        assertTrue(problemsOf("""{"versaoFormato": 2}""").first().contains("versaoFormato"))
    }

    @Test
    fun `recusa valores fora dos limites e explica cada um`() {
        val problems = problemsOf(
            """
            {"versaoFormato": 1,
             "regras": {"chakraPorTurno": 500, "custoHabilidade": "quarenta"},
             "ninjas": {"x": {"vida": 9999, "dano": 10.5, "formatos": {"ogi": "cone"}, "elemento": "gelo"}}}
            """.trimIndent()
        )
        assertEquals(problems.toString(), 6, problems.size)
        assertTrue(problems.any { it.startsWith("regras.chakraPorTurno") })
        assertTrue(problems.any { it.startsWith("regras.custoHabilidade") })
        assertTrue(problems.any { it.startsWith("ninjas.x.vida") })
        assertTrue(problems.any { it.startsWith("ninjas.x.dano") })
        assertTrue(problems.any { it.startsWith("ninjas.x.formatos.ogi") })
        assertTrue(problems.any { it.startsWith("ninjas.x.elemento") })
    }

    private fun kit() = BalanceTableTestKit.kit()

    @Test
    fun `ninja sem linha na tabela entra pelos padroes`() {
        val base = kit() // Fogo, função dps
        val result = BalanceApplier.apply(base, "sem_linha", BalanceTable.DEFAULT)
        assertEquals(96, result.maxHp)
        assertEquals(24, result.baseDmg)
        assertSame(base.nature, result.nature)
        assertEquals(ShotShape.AREA, result.ultimate.shape)
        assertEquals(PassiveKey.SHARP_EYE, result.passive)
        assertEquals(listOf(StatusEffectKind.BURN), result.skill.statusEffects.map { it.kind })
    }

    @Test
    fun `linha da tabela substitui so o que define`() {
        val table = BalanceTable(
            rules = BalanceRules(skillCost = 30, skillMultiplier = 1.5f, ultimateMultiplier = 2.4f),
            ninjas = mapOf(
                "n1" to NinjaBalance(
                    id = "n1",
                    nature = "agua",
                    maxHp = 130,
                    shapes = ShotShapes(attack = ShotShape.LINE, ultimate = ShotShape.AREA),
                )
            ),
        )
        val result = BalanceApplier.apply(kit(), "n1", table)
        assertEquals(130, result.maxHp)
        assertEquals(24, result.baseDmg) // não definido na linha
        assertEquals(NatureKey.WATER, result.nature)
        assertEquals("Água", result.natureLabel)
        assertEquals(30, result.skill.chakraCost)
        assertEquals(1.5f, result.skill.damageMultiplier)
        assertEquals(2.4f, result.ultimate.damageMultiplier)
        assertEquals(1f, result.attack.damageMultiplier)
        assertEquals(ShotShape.LINE, result.attack.shape)
        assertEquals(ShotShape.SINGLE, result.skill.shape)
        assertEquals(ShotShape.AREA, result.ultimate.shape)
    }

    @Test
    fun `aplicar duas vezes da o mesmo resultado`() {
        val table = BalanceTable(ninjas = mapOf("n1" to NinjaBalance(id = "n1", maxHp = 130)))
        val once = BalanceApplier.apply(kit(), "n1", table)
        assertEquals(once, BalanceApplier.apply(once, "n1", table))
    }
}

/** Kit de combate de exemplo, compartilhado pelos testes. */
object BalanceTableTestKit {
    fun kit() = DynamicCombatKit(
        nature = NatureKey.FIRE,
        natureLabel = "Fogo",
        role = "dps",
        roleLabel = "Dano",
        displayHp = 2000,
        displayAtk = 500,
        displayDef = 100,
        maxHp = 96,
        baseDmg = 24,
        critChance = 0.08f,
        attack = spec(ActionChoice.ATTACK, 1f, 0),
        skill = spec(ActionChoice.SKILL, 1.38f, 40),
        ultimate = spec(ActionChoice.ULTIMATE, 2.05f, 100),
        chasers = emptyList(),
        skillDisplayList = emptyList(),
        chaseDisplayList = emptyList(),
        hasDistinctSkill = true,
    )

    private fun spec(slot: ActionChoice, mult: Float, cost: Int) = ActionSkillSpec(
        slot = slot,
        name = slot.name,
        slotLabel = slot.name,
        description = "",
        causesState = ChaseState.POPUP,
        statusEffects = emptyList(),
        damageMultiplier = mult,
        chakraCost = cost,
    )
}
