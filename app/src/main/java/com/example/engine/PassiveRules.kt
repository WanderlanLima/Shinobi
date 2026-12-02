package com.example.engine

import com.example.model.RawSkillEntry

/**
 * Bônus de passivas já resolvidos por atributo.
 * hpRate e attackRate são frações (0.08 = +8%); critAdd é somado à chance de crítico.
 */
data class PassiveBonuses(
    val hpRate: Double = 0.0,
    val attackRate: Double = 0.0,
    val critAdd: Double = 0.0,
) {
    companion object {
        val NONE = PassiveBonuses()
    }
}

/**
 * Regras da fase 1 de passivas (ver PLANO_PASSIVAS.txt e simulacao_balanceamento/RELATORIO.txt).
 *
 * - Só atributos que o motor usa: attack_rate_up, hp_rate_up e crit_up.
 * - Só passivas com modifiersComplete = true. Passiva com efeito fora da fase 1 é ignorada por inteiro.
 * - Regra do MAIOR bônus por atributo: o ninja usa, para cada atributo, só o maior valor entre
 *   as suas passivas completas (em vez de somar). Escolhida pelo teste de balanceamento.
 * - O bônus de ataque é reduzido pela metade (ATTACK_SCALE). Também veio do teste de balanceamento.
 * - Com enabled = false, nada é aplicado: o comportamento fica igual ao atual.
 */
object PassiveRules {
    /** Fração do bônus de ataque que é aplicada (0.5 = metade). */
    const val ATTACK_SCALE = 0.5

    /**
     * Texto de marcação para a build de desenvolvimento, ex.: "Bônus (DEV): ATQ +4% aplicado".
     * Compara a passiva com o bônus realmente aplicado ao ninja (maior por atributo, já reduzido).
     * Se esta passiva tem valor menor que o maior do ninja, indica "não aplicado".
     * Devolve null quando a passiva não entra na fase 1.
     *
     * @param todas todas as passivas do ninja (usadas para descobrir o bônus aplicado)
     */
    fun devNoteFor(passive: RawSkillEntry, todas: List<RawSkillEntry>): String? {
        if (!passive.modifiersComplete || passive.modifiers.isEmpty()) return null
        val aplicado = bonusesFor(todas, enabled = true)
        val partes = passive.modifiers.mapNotNull { mod ->
            val (rotulo, valor, maior) = when (mod.attr) {
                "attack_rate_up" -> Triple("ATQ", mod.valor * ATTACK_SCALE, aplicado.attackRate)
                "hp_rate_up" -> Triple("HP", mod.valor, aplicado.hpRate)
                "crit_up" -> Triple("Crítico", mod.valor, aplicado.critAdd)
                else -> return@mapNotNull null
            }
            val texto = "$rotulo +${formatarPercentual(valor)}%"
            if (valor + 1e-9 >= maior) {
                "$texto aplicado"
            } else {
                "$texto não aplicado (maior do ninja: +${formatarPercentual(maior)}%)"
            }
        }
        if (partes.isEmpty()) return null
        return "Bônus (DEV): " + partes.joinToString(", ")
    }

    /** 0.05 -> "5", 0.075 -> "7.5". Arredonda para uma casa decimal. */
    internal fun formatarPercentual(valor: Double): String {
        val pct = kotlin.math.round(valor * 1000.0) / 10.0
        return if (pct % 1.0 == 0.0) pct.toInt().toString() else pct.toString()
    }

    fun bonusesFor(passives: List<RawSkillEntry>, enabled: Boolean): PassiveBonuses {
        if (!enabled) return PassiveBonuses.NONE
        var hp = 0.0
        var attack = 0.0
        var crit = 0.0
        for (passive in passives) {
            if (!passive.modifiersComplete) continue
            for (mod in passive.modifiers) {
                when (mod.attr) {
                    "hp_rate_up" -> hp = maxOf(hp, mod.valor)
                    "attack_rate_up" -> attack = maxOf(attack, mod.valor * ATTACK_SCALE)
                    "crit_up" -> crit = maxOf(crit, mod.valor)
                }
            }
        }
        return PassiveBonuses(hpRate = hp, attackRate = attack, critAdd = crit)
    }
}
