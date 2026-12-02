package com.example.engine.rules

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Regras de combate em números: ganho de chakra e cálculo de dano.
 *
 * O motor de batalha chama estas funções em vez de ter os números escritos nele, e os
 * valores vêm da tabela de equilíbrio. Sem dependência do Android: os testes e o
 * simulador de partidas usam exatamente as mesmas regras que o jogo.
 */
class CombatRules(val rules: BalanceRules) {

    /** Chakra no início do turno. Selado não ganha chakra. */
    fun chakraAtTurnStart(current: Float, sealed: Boolean): Float =
        if (sealed) current else gain(current, rules.chakraPerTurn)

    /** Chakra depois de um ataque normal que acertou. */
    fun chakraAfterAttackHit(current: Float, sealed: Boolean): Float =
        if (sealed) current else gain(current, rules.chakraOnHit)

    /** Chakra depois de um tiro que errou. */
    fun chakraAfterMiss(current: Float, sealed: Boolean): Float =
        if (sealed) current else gain(current, rules.chakraOnMiss)

    /** Chakra depois de usar a habilidade (o Ôgi zera o chakra). */
    fun chakraAfterSkill(current: Float, cost: Int): Float = max(0f, current - cost)

    /** Dano do golpe corpo a corpo depois do acerto (ataque, habilidade ou Ôgi). */
    fun strikeDamage(
        baseDmg: Int,
        multiplier: Float,
        isCrit: Boolean,
        advantage: Float = 1f,
        critBonus: Float = 0f,
    ): Int = (baseDmg * multiplier * (if (isCrit) rules.critMultiplier + critBonus else 1f) * advantage).roundToInt()

    /** Dano de cada golpe de perseguição do combo. */
    fun chaseDamage(baseDmg: Int, isCrit: Boolean, advantage: Float = 1f): Int =
        (baseDmg * rules.chaseFactor * critFactor(isCrit) * advantage).roundToInt()

    /**
     * Dano em quem foi pego no caminho de um tiro que atravessa ou na área de uma explosão,
     * além do alvo principal: uma fração do golpe (sem crítico), a mesma da explosão.
     */
    fun secondaryDamage(primaryDamage: Int, advantage: Float = 1f): Int =
        (primaryDamage * rules.splashFactor * advantage).roundToInt()

    /** Dano da explosão em quem estava perto de um tiro que caiu no chão. */
    fun splashDamage(baseDmg: Int, advantage: Float = 1f): Int =
        (baseDmg * rules.splashFactor * advantage).roundToInt()

    /**
     * Altura da lava (y da superfície; a tela cresce para baixo) no começo do turno [round].
     * Antes de [BalanceRules.lavaStartRound] ela fica abaixo do mapa ([worldH]).
     */
    fun lavaLevel(round: Int, worldH: Float): Float {
        val turns = round - rules.lavaStartRound + 1
        if (turns <= 0) return worldH
        return worldH - turns * rules.lavaRisePerTurn
    }

    val lavaDamagePerTurn: Int get() = rules.lavaDamage

    /** O toque aconteceu [elapsed] segundos depois de o anel começar a fechar: vale? */
    fun isComboTapOnTime(elapsed: Float): Boolean {
        val end = rules.comboTapDuration
        return elapsed <= end && elapsed >= end * (1f - rules.comboTapWindow)
    }

    /** Dano extra do toque no momento certo. */
    fun comboTapBonusDamage(strikeDamage: Int): Int = max(1, (strikeDamage * rules.comboTapBonus).roundToInt())

    val burnDamagePerTurn: Int get() = rules.burnDamage
    val poisonDamagePerTurn: Int get() = rules.poisonDamage

    private fun critFactor(isCrit: Boolean): Float = if (isCrit) rules.critMultiplier else 1f

    private fun gain(current: Float, amount: Float): Float = min(CHAKRA_MAX, current + amount)

    companion object {
        /** O Ôgi exige o chakra cheio. */
        const val CHAKRA_MAX = 100f

        /** Crítico: o tiro acerta a parte de cima do corpo (o terço superior). */
        const val HEAD_ZONE = 1f / 3f

        /** Acertou a parte de cima? [hitY] e [bodyTop] em coordenadas da tela (y cresce para baixo). */
        fun isHeadHit(hitY: Float, bodyTop: Float, bodyHeight: Float): Boolean =
            hitY < bodyTop + bodyHeight * HEAD_ZONE
    }
}
