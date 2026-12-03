package com.example.engine.rules

import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * Ajuste automático: corrige vida e dano dos ninjas marcados com "ajusteAutomatico" até
 * o simulador mostrar cada um vencendo entre [low] e [high] das partidas. Os outros ninjas
 * não mudam. Roda no GitHub (workflow "Equilíbrio automático") e grava o resultado na dev.
 */
class BalanceTuner(
    private val settings: BattleSimulator.Settings = BattleSimulator.Settings(duelsPerPair = 300),
    val low: Float = 0.44f,
    val high: Float = 0.57f,
    private val maxIterations: Int = 12,
) {
    data class Change(val id: String, val hpBefore: Int, val hpAfter: Int, val dmgBefore: Int, val dmgAfter: Int)

    data class Result(val table: BalanceTable, val changes: List<Change>, val report: BattleSimulator.Report)

    fun tune(start: BalanceTable): Result {
        var table = start
        val auto = start.ninjas.values.filter { it.autoTune }.map { it.id }.toSet()
        var report = BattleSimulator(table, settings).run()
        if (auto.isNotEmpty()) {
            repeat(maxIterations) {
                var moved = false
                val rows = LinkedHashMap(table.ninjas)
                for (res in report.results) {
                    val id = res.fighter.id
                    if (id !in auto) continue
                    val wr = res.winRate
                    if (wr in low..high) continue
                    val row = rows.getValue(id)
                    val hp = row.maxHp ?: res.fighter.maxHp
                    val dmg = row.baseDmg ?: res.fighter.baseDmg
                    val delta = 0.5f - wr
                    // Vida primeiro (ajuste fino); no limite da vida, mexe 1 no dano.
                    val step = (delta * 70f).roundToInt().let { if (it == 0) sign(delta).toInt() else it }.coerceIn(-8, 8)
                    val newHp = (hp + step).coerceIn(HP_MIN, HP_MAX)
                    val newDmg = if (newHp == hp) (dmg + sign(delta).toInt()).coerceIn(DMG_MIN, DMG_MAX) else dmg
                    if (newHp != hp || newDmg != dmg) {
                        rows[id] = row.copy(maxHp = newHp, baseDmg = newDmg)
                        moved = true
                    }
                }
                if (!moved) return@repeat
                table = table.copy(ninjas = rows)
                report = BattleSimulator(table, settings).run()
            }
        }
        val changes = auto.mapNotNull { id ->
            val a = start.ninjas.getValue(id)
            val b = table.ninjas.getValue(id)
            val ha = a.maxHp ?: 0
            val hb = b.maxHp ?: 0
            val da = a.baseDmg ?: 0
            val db = b.baseDmg ?: 0
            if (ha == hb && da == db) null else Change(id, ha, hb, da, db)
        }
        return Result(table, changes, report)
    }

    companion object {
        const val HP_MIN = 80
        const val HP_MAX = 140
        const val DMG_MIN = 17
        const val DMG_MAX = 32

        /** Linha da tabela no formato do arquivo (chaves em português). */
        fun rowToJson(row: NinjaBalance): Map<String, Any?> = buildMap {
            row.name?.let { put("nome", it) }
            row.nature?.let { put("elemento", it) }
            row.maxHp?.let { put("vida", it) }
            row.baseDmg?.let { put("dano", it) }
            put(
                "formatos",
                mapOf("ataque" to row.shapes.attack.key, "habilidade" to row.shapes.skill.key, "ogi" to row.shapes.ultimate.key),
            )
            val effects = buildMap {
                if (row.statuses.attack.isNotEmpty()) put("ataque", row.statuses.attack.map { it.key })
                if (row.statuses.skill.isNotEmpty()) put("habilidade", row.statuses.skill.map { it.key })
                if (row.statuses.ultimate.isNotEmpty()) put("ogi", row.statuses.ultimate.map { it.key })
            }
            put("efeitos", effects)
            row.passive?.let { put("passiva", it.key) }
            put("ajusteAutomatico", row.autoTune)
            if (row.descriptions.isNotEmpty()) put("descricoes", row.descriptions)
        }

        /** Relatório para o Studio: porcentagem de vitórias de cada ninja. */
        fun reportToJson(report: BattleSimulator.Report, table: BalanceTable, low: Float, high: Float): Map<String, Any?> = mapOf(
            "faixa" to mapOf("min" to low, "max" to high),
            "ninjas" to report.results.sortedByDescending { it.winRate }.map {
                val row = table.ninjas[it.fighter.id]
                mapOf(
                    "id" to it.fighter.id,
                    "nome" to it.fighter.name,
                    "vitorias" to (it.winRate * 1000).roundToInt() / 10.0,
                    "vida" to it.fighter.maxHp,
                    "dano" to it.fighter.baseDmg,
                    "ajusteAutomatico" to (row?.autoTune == true),
                    "situacao" to when {
                        it.winRate > high -> "forte"
                        it.winRate < low -> "fraco"
                        else -> "ok"
                    },
                )
            },
        )
    }
}
