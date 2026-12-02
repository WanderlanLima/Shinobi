package com.example.engine.rules

import com.example.model.DynamicCombatKit
import com.example.model.NatureKey

/**
 * Aplica a tabela de equilíbrio sobre o kit de combate calculado a partir do pacote do ninja.
 *
 * O kit vem sempre do cálculo automático (CombatParser); a tabela só substitui o que ela
 * define. Assim, um ninja sem linha na tabela continua exatamente como era, e aplicar a
 * tabela sobre um kit recém-calculado dá sempre o mesmo resultado.
 */
object BalanceApplier {

    private val NATURE_BY_NAME = mapOf(
        "fogo" to NatureKey.FIRE,
        "agua" to NatureKey.WATER,
        "terra" to NatureKey.EARTH,
        "vento" to NatureKey.WIND,
        "relampago" to NatureKey.THUNDER,
    )

    private val NATURE_LABELS = mapOf(
        NatureKey.FIRE to "Fogo",
        NatureKey.WATER to "Água",
        NatureKey.EARTH to "Terra",
        NatureKey.WIND to "Vento",
        NatureKey.THUNDER to "Relâmpago",
    )

    /** Elemento pelo nome usado na tabela ("fogo", "agua"...), ou null. */
    fun natureOf(name: String?): NatureKey? = name?.let { NATURE_BY_NAME[it] }

    fun apply(kit: DynamicCombatKit, ninjaId: String, table: BalanceTable): DynamicCombatKit {
        val rules = table.rules
        val row = table.ninjas[ninjaId]
        val nature = row?.nature?.let { NATURE_BY_NAME[it] }
        return kit.copy(
            nature = nature ?: kit.nature,
            natureLabel = nature?.let { NATURE_LABELS[it] } ?: kit.natureLabel,
            maxHp = row?.maxHp ?: kit.maxHp,
            baseDmg = row?.baseDmg ?: kit.baseDmg,
            attack = kit.attack.copy(shape = row?.shapes?.attack ?: ShotShape.SINGLE),
            skill = kit.skill.copy(
                chakraCost = rules.skillCost,
                damageMultiplier = rules.skillMultiplier,
                shape = row?.shapes?.skill ?: ShotShape.SINGLE,
            ),
            ultimate = kit.ultimate.copy(
                damageMultiplier = rules.ultimateMultiplier,
                shape = row?.shapes?.ultimate ?: ShotShape.SINGLE,
            ),
        )
    }
}
