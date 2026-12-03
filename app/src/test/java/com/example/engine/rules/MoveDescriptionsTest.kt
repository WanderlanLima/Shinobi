package com.example.engine.rules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MoveDescriptionsTest {
    private val rules = StatusRules()

    @Test
    fun `ogi em area com paralisia`() {
        val text = MoveDescriptions.describe("ogi", ShotShape.AREA, 2.05f, listOf(StatusKey.PARALYSIS), rules)
        assertEquals(
            "Explosão grande: acerta em cheio o alvo e de raspão quem estiver perto. Golpe supremo: dano ×2,05. Aplica Paralisia (1 turno).",
            text,
        )
    }

    @Test
    fun `dois efeitos e multiplicador redondo`() {
        val text = MoveDescriptions.describe("habilidade", ShotShape.SINGLE, 1.5f, listOf(StatusKey.BURN, StatusKey.POISON), rules)
        assertTrue(text, text.contains("Dano ×1,5."))
        assertTrue(text, text.endsWith("Aplica Chamas (2 turnos) e Veneno (3 turnos)."))
    }

    @Test
    fun `texto da tabela tem prioridade`() {
        val table = BalanceTableParser.parse(
            """{"versaoFormato":1,"ninjas":{"a":{"vida":100,"dano":24,"descricoes":{"ogi":"Meu texto"}}}}"""
        )
        assertEquals(mapOf("ogi" to "Meu texto"), table.ninjas.getValue("a").descriptions)
        val result = BalanceApplier.apply(BalanceTableTestKit.kit(), "a", table)
        assertEquals("Meu texto", result.ultimate.description)
        assertTrue(result.attack.description.startsWith("Tiro normal."))
    }
}
