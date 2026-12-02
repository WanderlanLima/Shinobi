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
    fun usaOMaiorBonusPorAtributoEReduzAtaque() {
        // Ataque: maior entre 0.08 e 0.05 = 0.08, depois metade = 0.04.
        // HP e crítico não têm redução.
        val r = PassiveRules.bonusesFor(
            listOf(
                passiva(true, "attack_rate_up" to 0.08),
                passiva(true, "attack_rate_up" to 0.05, "hp_rate_up" to 0.07),
                passiva(true, "crit_up" to 0.04),
            ),
            enabled = true,
        )
        assertEquals(0.07, r.hpRate, 1e-9)
        assertEquals(0.04, r.attackRate, 1e-9)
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
    fun rotuloDevMostraAtaqueJaReduzido() {
        val p = passiva(true, "attack_rate_up" to 0.05)
        val nota = PassiveRules.devNoteFor(p, listOf(p))
        assertEquals("Bônus (DEV): ATQ +2.5% aplicado", nota)
    }

    @Test
    fun rotuloDevMostraHpSemReducao() {
        val p = passiva(true, "hp_rate_up" to 0.07)
        val nota = PassiveRules.devNoteFor(p, listOf(p))
        assertEquals("Bônus (DEV): HP +7% aplicado", nota)
    }

    @Test
    fun rotuloDevIndicaPassivaNaoAplicadaQuandoHaMaiorNoNinja() {
        // Duas passivas de ATQ: só a de 0.08 (ATQ +4% após a metade) conta.
        val maior = passiva(true, "attack_rate_up" to 0.08)
        val menor = passiva(true, "attack_rate_up" to 0.05)
        val todas = listOf(maior, menor)
        assertEquals("Bônus (DEV): ATQ +4% aplicado", PassiveRules.devNoteFor(maior, todas))
        assertEquals(
            "Bônus (DEV): ATQ +2.5% não aplicado (maior do ninja: +4%)",
            PassiveRules.devNoteFor(menor, todas),
        )
    }

    @Test
    fun rotuloDevSemNotaParaPassivaIncompleta() {
        val p = passiva(false, "attack_rate_up" to 0.05)
        assertEquals(null, PassiveRules.devNoteFor(p, listOf(p)))
    }

    @Test
    fun rotuloDevFormataDecimal() {
        assertEquals("7.5", PassiveRules.formatarPercentual(0.075))
        assertEquals("8", PassiveRules.formatarPercentual(0.08))
    }
}
