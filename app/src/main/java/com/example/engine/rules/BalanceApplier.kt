package com.example.engine.rules

import com.example.model.DynamicCombatKit
import com.example.model.NatureKey
import com.example.model.SkillDisplayItem
import com.example.model.StatusEffectKind
import com.example.model.StatusEffectSpec

/**
 * Aplica a tabela de equilíbrio sobre o kit de combate calculado a partir do pacote do ninja.
 *
 * O kit vem sempre do cálculo automático (CombatParser); a tabela só substitui o que ela
 * define. Um ninja sem linha na tabela entra pelos padrões da tabela (seção "padroes"), e aplicar a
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

    fun kindOf(key: StatusKey): StatusEffectKind = when (key) {
        StatusKey.PARALYSIS -> StatusEffectKind.PARALYSIS
        StatusKey.SEAL -> StatusEffectKind.SEAL
        StatusKey.SLOW -> StatusEffectKind.SLOW
        StatusKey.BURN -> StatusEffectKind.BURN
        StatusKey.POISON -> StatusEffectKind.POISON
        StatusKey.SUPPRESS -> StatusEffectKind.SUPPRESS
    }

    /** Elemento pelo nome usado na tabela ("fogo", "agua"...), ou null. */
    fun natureOf(name: String?): NatureKey? = name?.let { NATURE_BY_NAME[it] }

    fun apply(kit: DynamicCombatKit, ninjaId: String, table: BalanceTable): DynamicCombatKit {
        val rules = table.rules
        // Sem linha na tabela: o ninja entra pelos padrões (função e elemento do pacote).
        val row = table.ninjas[ninjaId] ?: table.defaults.rowFor(
            id = ninjaId,
            name = null,
            nature = NATURE_BY_NAME.entries.firstOrNull { it.value == kit.nature }?.key,
            role = kit.role,
        )
        val nature = row.nature?.let { NATURE_BY_NAME[it] }
        val statusRules = rules.statuses
        fun specs(list: List<StatusKey>?): List<StatusEffectSpec> = list.orEmpty().map { key ->
            StatusEffectSpec(
                kind = kindOf(key),
                label = key.label,
                turns = statusRules.turnsOf(key),
                chance = 1f, // garantido
                potency = 0,
            )
        }
        val passive = row.passive
        return kit.copy(
            nature = nature ?: kit.nature,
            passive = passive,
            // A tela mostra a passiva do jogo; sem passiva na tabela, nenhuma.
            passiveDisplayList = passive?.let { listOf(SkillDisplayItem("Passiva", it.label, it.description)) }
                ?: emptyList(),
            // Efeitos só vêm da tabela; a perseguição não aplica efeitos.
            chasers = kit.chasers.map { it.copy(statusEffects = emptyList()) },
            natureLabel = nature?.let { NATURE_LABELS[it] } ?: kit.natureLabel,
            maxHp = row.maxHp ?: kit.maxHp,
            baseDmg = row.baseDmg ?: kit.baseDmg,
            attack = kit.attack.copy(
                shape = row.shapes.attack,
                statusEffects = specs(row.statuses.attack),
                description = row.descriptions["ataque"] ?: MoveDescriptions.describe(
                    "ataque", row.shapes.attack, kit.attack.damageMultiplier, row.statuses.attack, statusRules,
                ),
            ),
            skill = kit.skill.copy(
                chakraCost = rules.skillCost,
                damageMultiplier = rules.skillMultiplier,
                shape = row.shapes.skill,
                statusEffects = specs(row.statuses.skill),
                description = row.descriptions["habilidade"] ?: MoveDescriptions.describe(
                    "habilidade", row.shapes.skill, rules.skillMultiplier, row.statuses.skill, statusRules,
                ),
            ),
            ultimate = kit.ultimate.copy(
                damageMultiplier = rules.ultimateMultiplier,
                shape = row.shapes.ultimate,
                statusEffects = specs(row.statuses.ultimate),
                description = row.descriptions["ogi"] ?: MoveDescriptions.describe(
                    "ogi", row.shapes.ultimate, rules.ultimateMultiplier, row.statuses.ultimate, statusRules,
                ),
            ),
        )
    }
}
