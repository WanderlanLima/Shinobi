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
    fun strikeDamage(baseDmg: Int, multiplier: Float, isCrit: Boolean): Int =
        (baseDmg * multiplier * critFactor(isCrit)).roundToInt()

    /** Dano de cada golpe de perseguição do combo. */
    fun chaseDamage(baseDmg: Int, isCrit: Boolean): Int =
        (baseDmg * rules.chaseFactor * critFactor(isCrit)).roundToInt()

    /** Dano da explosão em quem estava perto de um tiro que caiu no chão. */
    fun splashDamage(baseDmg: Int): Int = (baseDmg * rules.splashFactor).roundToInt()

    val burnDamagePerTurn: Int get() = rules.burnDamage
    val poisonDamagePerTurn: Int get() = rules.poisonDamage

    private fun critFactor(isCrit: Boolean): Float = if (isCrit) rules.critMultiplier else 1f

    private fun gain(current: Float, amount: Float): Float = min(CHAKRA_MAX, current + amount)

    companion object {
        /** O Ôgi exige o chakra cheio. */
        const val CHAKRA_MAX = 100f
    }
}
