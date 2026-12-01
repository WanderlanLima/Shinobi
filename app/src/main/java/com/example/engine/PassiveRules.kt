package com.example.engine

import com.example.model.RawSkillEntry

/**
 * Bônus de passivas já somados por atributo.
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
 * Regras da fase 1 de passivas (ver ETAPA0_SEMANTICA_EFEITOS.txt no projeto).
 *
 * - Só atributos que o motor usa: attack_rate_up, hp_rate_up e crit_up.
 * - Só passivas com modifiersComplete = true. Passiva com efeito fora da fase 1 é ignorada por inteiro.
 * - Os valores de várias passivas somam-se (empilhamento aditivo). Essa é uma premissa a validar no jogo.
 * - Com enabled = false, nada é aplicado: o comportamento fica igual ao atual.
 */
object PassiveRules {
    fun bonusesFor(passives: List<RawSkillEntry>, enabled: Boolean): PassiveBonuses {
        if (!enabled) return PassiveBonuses.NONE
        var hp = 0.0
        var attack = 0.0
        var crit = 0.0
        for (passive in passives) {
            if (!passive.modifiersComplete) continue
            for (mod in passive.modifiers) {
                when (mod.attr) {
                    "hp_rate_up" -> hp += mod.valor
                    "attack_rate_up" -> attack += mod.valor
                    "crit_up" -> crit += mod.valor
                }
            }
        }
        return PassiveBonuses(hpRate = hp, attackRate = attack, critAdd = crit)
    }
}
