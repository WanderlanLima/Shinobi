package com.example.engine.rules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CombatRulesTest {
    private val rules = CombatRules(BalanceRules())

    /** Primeiro turno (1, 2, 3...) em que o Ôgi está disponível no início do turno. */
    private fun firstUltimateTurn(hitsEveryTurn: Boolean): Int {
        var chakra = 0f
        for (turn in 1..20) {
            chakra = rules.chakraAtTurnStart(chakra, sealed = false)
            if (chakra >= CombatRules.CHAKRA_MAX) return turn
            chakra = if (hitsEveryTurn) {
                rules.chakraAfterAttackHit(chakra, sealed = false)
            } else {
                rules.chakraAfterMiss(chakra, sealed = false)
            }
        }
        error("o Ôgi nunca ficou disponível")
    }

    @Test
    fun `quem acerta todo turno tem o Ogi no quarto turno`() {
        assertEquals(4, firstUltimateTurn(hitsEveryTurn = true))
    }

    @Test
    fun `quem erra todo turno tem o Ogi no quinto turno`() {
        assertEquals(5, firstUltimateTurn(hitsEveryTurn = false))
    }

    @Test
    fun `selado nao ganha chakra`() {
        assertEquals(30f, rules.chakraAtTurnStart(30f, sealed = true))
        assertEquals(30f, rules.chakraAfterAttackHit(30f, sealed = true))
        assertEquals(30f, rules.chakraAfterMiss(30f, sealed = true))
    }

    @Test
    fun `chakra nunca passa de 100 nem fica negativo`() {
        assertEquals(100f, rules.chakraAfterAttackHit(95f, sealed = false))
        assertEquals(0f, rules.chakraAfterSkill(30f, 40))
        assertEquals(20f, rules.chakraAfterSkill(60f, 40))
    }

    @Test
    fun `dano segue os multiplicadores da tabela`() {
        assertEquals(24, rules.strikeDamage(24, 1f, isCrit = false))
        assertEquals(33, rules.strikeDamage(24, 1.38f, isCrit = false))
        assertEquals(43, rules.strikeDamage(24, 1.38f, isCrit = true))
        assertEquals(49, rules.strikeDamage(24, 2.05f, isCrit = false))
        assertEquals(13, rules.chaseDamage(24, isCrit = false))
        assertEquals(9, rules.splashDamage(24))
    }

    @Test
    fun `critico so no terco de cima do corpo`() {
        // corpo de 90 px com o topo em y = 100 (a tela cresce para baixo)
        assertTrue(CombatRules.isHeadHit(hitY = 110f, bodyTop = 100f, bodyHeight = 90f))
        assertTrue(CombatRules.isHeadHit(hitY = 129f, bodyTop = 100f, bodyHeight = 90f))
        assertFalse(CombatRules.isHeadHit(hitY = 131f, bodyTop = 100f, bodyHeight = 90f))
        assertFalse(CombatRules.isHeadHit(hitY = 185f, bodyTop = 100f, bodyHeight = 90f))
    }

    @Test
    fun `lava comeca no turno da tabela e sobe a cada turno`() {
        val lava = CombatRules(BalanceRules(lavaStartRound = 15, lavaRisePerTurn = 30f))
        assertEquals(760f, lava.lavaLevel(1, 760f))
        assertEquals(760f, lava.lavaLevel(14, 760f))
        assertEquals(730f, lava.lavaLevel(15, 760f))
        assertEquals(460f, lava.lavaLevel(24, 760f))
    }

    @Test
    fun `toque no momento certo so vale no fim do anel`() {
        val tap = CombatRules(BalanceRules(comboTapDuration = 0.8f, comboTapWindow = 0.3f, comboTapBonus = 0.15f))
        // janela: de 0,56 s a 0,80 s
        assertFalse(tap.isComboTapOnTime(0.2f))
        assertFalse(tap.isComboTapOnTime(0.55f))
        assertTrue(tap.isComboTapOnTime(0.6f))
        assertTrue(tap.isComboTapOnTime(0.8f))
        assertFalse(tap.isComboTapOnTime(0.85f))
        assertEquals(5, tap.comboTapBonusDamage(33)) // 33 × 0,15 = 4,95
        assertEquals(1, tap.comboTapBonusDamage(2))
    }

    @Test
    fun `niveis do computador ficam mais precisos do facil ao dificil`() {
        val levels = com.example.model.AiDifficulty.entries
        assertEquals(listOf("Fácil", "Médio", "Difícil"), levels.map { it.label })
        assertTrue(levels.zipWithNext().all { (a, b) -> a.aimJitter > b.aimJitter && a.solverTries < b.solverTries })
        assertFalse(levels.first().readsWind)
        assertTrue(levels.last().aimsHead)
    }

    @Test
    fun `dano secundario e uma fracao do golpe`() {
        assertEquals(13, rules.secondaryDamage(33)) // 33 × 0,38 = 12,5
        assertEquals(0, rules.secondaryDamage(0))
    }

    @Test
    fun `regras vindas da tabela mudam o resultado`() {
        val custom = CombatRules(BalanceRules(chakraPerTurn = 50f, critMultiplier = 2f))
        assertEquals(50f, custom.chakraAtTurnStart(0f, sealed = false))
        assertEquals(48, custom.strikeDamage(24, 1f, isCrit = true))
    }
}
