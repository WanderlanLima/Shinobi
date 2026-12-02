package com.example.engine

import com.example.model.RawPassiveModifier
import com.example.model.RawSkillEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class PassiveRulesTest {

    private fun passiva(completa: Boolean, vararg mods: Pair<String, Double>) = RawSkillEntry(
        name = "teste",
        modifiers = mods.map { RawPassiveModifier(it.first, it.second) },
        modifiersComplete = completa,
    )

    @Test
    fun desligadoNaoAplicaNada() {
        val r = PassiveRules.bonusesFor(listOf(passiva(true, "attack_rate_up" to 0.08)), enabled = false)
        assertEquals(PassiveBonuses.NONE, r)
    }

    @Test
    fun somaPassivasCompletasPorAtributo() {
        val r = PassiveRules.bonusesFor(
            listOf(
                passiva(true, "attack_rate_up" to 0.08),
                passiva(true, "attack_rate_up" to 0.05, "hp_rate_up" to 0.07),
                passiva(true, "crit_up" to 0.04),
            ),
            enabled = true,
        )
        assertEquals(0.07, r.hpRate, 1e-9)
        assertEquals(0.13, r.attackRate, 1e-9)
        assertEquals(0.04, r.critAdd, 1e-9)
    }

    @Test
    fun ignoraPassivaIncompleta() {
        val r = PassiveRules.bonusesFor(
            listOf(passiva(false, "attack_rate_up" to 0.08)),
            enabled = true,
        )
        assertEquals(PassiveBonuses.NONE, r)
    }

    @Test
    fun ignoraAtributoForaDaFaseUm() {
        val r = PassiveRules.bonusesFor(
            listOf(passiva(true, "defense_rate_up" to 0.08)),
            enabled = true,
        )
        assertEquals(PassiveBonuses.NONE, r)
    }

    @Test
    fun rotuloDevMostraBonusDaPassivaCompleta() {
        val nota = PassiveRules.devNoteFor(passiva(true, "attack_rate_up" to 0.05))
        assertEquals("Aplicada (DEV): ATQ +5%", nota)
    }

    @Test
    fun rotuloDevSemNotaParaPassivaIncompleta() {
        assertEquals(null, PassiveRules.devNoteFor(passiva(false, "attack_rate_up" to 0.05)))
    }

    @Test
    fun rotuloDevFormataDecimal() {
        assertEquals("7.5", PassiveRules.formatarPercentual(0.075))
        assertEquals("8", PassiveRules.formatarPercentual(0.08))
    }
}
