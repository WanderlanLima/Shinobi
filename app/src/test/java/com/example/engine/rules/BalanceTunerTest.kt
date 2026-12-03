package com.example.engine.rules

import com.squareup.moshi.Moshi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class BalanceTunerTest {

    private fun row(id: String, hp: Int, dmg: Int, auto: Boolean) =
        NinjaBalance(id = id, name = id, maxHp = hp, baseDmg = dmg, autoTune = auto)

    @Test
    fun `padrao monta a linha pela funcao e pelo elemento`() {
        val d = BalanceDefaults()
        val tank = d.rowFor("x", "X", "fogo", "tank")
        assertEquals(110, tank.maxHp)
        assertEquals(PassiveKey.IRON_WILL, tank.passive)
        assertEquals(listOf(StatusKey.BURN), tank.statuses.skill)
        assertEquals(ShotShape.AREA, tank.shapes.ultimate)
        assertTrue(tank.autoTune)
        val dps = d.rowFor("y", null, "relampago", "dps")
        assertEquals(96, dps.maxHp)
        assertEquals(listOf(StatusKey.PARALYSIS), dps.statuses.ultimate)
        assertEquals("suporte", BalanceDefaults.roleKey("Suporte"))
    }

    @Test
    fun `tabela aceita padroes e recusa paralisia fora do ogi`() {
        val ok = BalanceTableParser.parse(
            """{"versaoFormato":1,"padroes":{"funcoes":{"dano":{"vida":100,"dano":25,"passiva":"barreira"}},
               "efeitoPorElemento":{"agua":{"golpe":"ataque","efeito":"veneno"}}},
               "ninjas":{"a":{"vida":100,"dano":24,"ajusteAutomatico":true}}}"""
        )
        assertEquals(100, ok.defaults.roles.getValue("dano").maxHp)
        assertEquals(StatusKey.POISON, ok.defaults.elementEffects.getValue("agua").status)
        assertTrue(ok.ninjas.getValue("a").autoTune)
        try {
            BalanceTableParser.parse("""{"versaoFormato":1,"padroes":{"efeitoPorElemento":{"agua":{"golpe":"ataque","efeito":"paralisia"}}}}""")
            throw AssertionError("deveria recusar")
        } catch (_: BalanceTableException) {
        }
    }

    @Test
    fun `ajuste traz o ninja forte para a faixa e nao mexe nos outros`() {
        val rows = (1..5).associate { "n$it" to row("n$it", 100, 24, false) } +
            mapOf("forte" to row("forte", 135, 30, true))
        val table = BalanceTable(ninjas = rows)
        val tuner = BalanceTuner()
        val result = tuner.tune(table)
        val forte = result.report.results.first { it.fighter.id == "forte" }
        assertTrue("venceu ${forte.winRate}", forte.winRate in tuner.low..tuner.high)
        for (i in 1..5) assertEquals(100, result.table.ninjas.getValue("n$i").maxHp)
        assertEquals(1, result.changes.size)
    }

    /**
     * Roda só no workflow "Equilíbrio automático" (variável AJUSTE_AUTOMATICO=1): cria as
     * linhas dos ninjas novos pelos padrões, ajusta os marcados e grava em build/ajuste.
     */
    @Test
    fun `ajuste automatico da tabela do repositorio`() {
        assumeTrue(System.getenv("AJUSTE_AUTOMATICO") == "1")
        var dir: File? = File("").absoluteFile
        var file: File? = null
        while (dir != null && file == null) {
            file = File(dir, "balance/equilibrio.json").takeIf { it.exists() }
            dir = dir.parentFile
        }
        val root = requireNotNull(file).parentFile.parentFile
        val moshi = Moshi.Builder().build().adapter(Any::class.java).indent("  ")
        val table0 = BalanceTableParser.parse(file.readText())

        // Ninjas publicados sem linha (lista feita pelo script do workflow).
        val novosFile = File(root, "build/ajuste/novos.json")
        val novos = if (novosFile.exists()) (moshi.fromJson(novosFile.readText()) as List<*>) else emptyList<Any>()
        val rows = LinkedHashMap(table0.ninjas)
        val created = mutableListOf<String>()
        for (n in novos) {
            val m = n as Map<*, *>
            val id = m["id"].toString()
            if (id in rows) continue
            rows[id] = table0.defaults.rowFor(id, m["nome"] as? String, m["elemento"] as? String, m["funcao"] as? String)
            created.add(id)
        }
        val tuner = BalanceTuner()
        val result = tuner.tune(table0.copy(ninjas = rows))

        val touched = (created + result.changes.map { it.id }).distinct()
        val out = File(root, "build/ajuste").apply { mkdirs() }
        File(out, "linhas.json").writeText(
            moshi.toJson(touched.associateWith { BalanceTuner.rowToJson(result.table.ninjas.getValue(it)) })
        )
        File(out, "relatorio.json").writeText(
            moshi.toJson(BalanceTuner.reportToJson(result.report, result.table, tuner.low, tuner.high))
        )
        println("Novos: $created; ajustados: ${result.changes}")
    }

    /**
     * Roda só no workflow "Simular rascunho" (SIMULAR=1): simula a tabela em rascunho enviada
     * pelo Studio (build/simulacao/rascunho.json), sem ajustar nem gravar nada na tabela.
     */
    @Test
    fun `simulacao do rascunho`() {
        assumeTrue(System.getenv("SIMULAR") == "1")
        var dir: File? = File("").absoluteFile
        var root: File? = null
        while (dir != null && root == null) {
            root = dir.takeIf { File(it, "balance/equilibrio.json").exists() }
            dir = dir.parentFile
        }
        val out = File(requireNotNull(root), "build/simulacao").apply { mkdirs() }
        val moshi = Moshi.Builder().build().adapter(Any::class.java).indent("  ")
        val result: Map<String, Any?> = try {
            val table = BalanceTableParser.parse(File(out, "rascunho.json").readText())
            val tuner = BalanceTuner()
            BalanceTuner.reportToJson(BattleSimulator(table).run(), table, tuner.low, tuner.high)
        } catch (e: BalanceTableException) {
            mapOf("erros" to e.problems)
        }
        File(out, "resultado.json").writeText(moshi.toJson(result))
        println(moshi.toJson(result))
    }
}
