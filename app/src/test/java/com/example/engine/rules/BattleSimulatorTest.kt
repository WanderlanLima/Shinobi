package com.example.engine.rules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BattleSimulatorTest {
    private fun fighter(id: String, hp: Int = 100, dmg: Int = 24, shape: ShotShape = ShotShape.SINGLE) =
        BattleSimulator.Fighter(id, id, hp, dmg, shape)

    @Test
    fun `ninjas iguais vencem metade das vezes`() {
        val sim = BattleSimulator(BalanceTable.DEFAULT, BattleSimulator.Settings(duelsPerPair = 4000))
        val report = sim.run(listOf(fighter("a"), fighter("b")))
        for (r in report.results) assertEquals(0.5f, r.winRate, 0.04f)
    }

    @Test
    fun `mais vida e mais dano vencem mais`() {
        val sim = BattleSimulator(BalanceTable.DEFAULT, BattleSimulator.Settings(duelsPerPair = 2000))
        val report = sim.run(listOf(fighter("forte", hp = 140, dmg = 32), fighter("fraco", hp = 90, dmg = 20)))
        val forte = report.results.first { it.fighter.id == "forte" }
        assertTrue("forte venceu ${forte.winRate}", forte.winRate > 0.8f)
        assertEquals(listOf("forte"), report.outliers.filter { it.winRate > 0.6f }.map { it.fighter.id })
    }

    @Test
    fun `mesma semente da o mesmo relatorio`() {
        val fighters = listOf(fighter("a", shape = ShotShape.AREA), fighter("b", hp = 110), fighter("c", dmg = 27))
        val one = BattleSimulator(BalanceTable.DEFAULT).run(fighters)
        val two = BattleSimulator(BalanceTable.DEFAULT).run(fighters)
        assertEquals(one, two)
    }

    /**
     * Relatório da tabela de verdade (balance/equilibrio.json). Não falha por desequilíbrio:
     * o resultado vai para o resumo do workflow no GitHub, como aviso.
     */
    @Test
    fun `relatorio da tabela do repositorio`() {
        var dir: File? = File("").absoluteFile
        var file: File? = null
        while (dir != null && file == null) {
            file = File(dir, "balance/equilibrio.json").takeIf { it.exists() }
            dir = dir.parentFile
        }
        val table = BalanceTableParser.parse(requireNotNull(file).readText())
        val report = BattleSimulator(table).run()
        assertEquals(table.ninjas.size, report.results.size)

        val markdown = BattleSimulator.toMarkdown(report)
        File("build/simulador").mkdirs()
        File("build/simulador/relatorio.md").writeText(markdown)
        println(markdown)
    }
}
