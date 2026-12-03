package com.example.engine.rules

import java.util.Locale

/**
 * Descrição de cada golpe, feita a partir da tabela de equilíbrio (formato do tiro, força e
 * efeitos), no lugar do texto do jogo de origem, que descreve regras que não valem aqui.
 * Um texto escrito na tabela ("descricoes") tem prioridade sobre o automático.
 */
object MoveDescriptions {

    private val ptBr = Locale.forLanguageTag("pt-BR")

    private fun mult(v: Float): String =
        String.format(ptBr, "%.2f", v).trimEnd('0').trimEnd(',')

    private fun turns(n: Int) = if (n == 1) "1 turno" else "$n turnos"

    /** [move]: "ataque", "habilidade" ou "ogi". */
    fun describe(
        move: String,
        shape: ShotShape,
        multiplier: Float,
        statuses: List<StatusKey>,
        statusRules: StatusRules,
    ): String = buildString {
        append(
            when (shape) {
                ShotShape.SINGLE -> "Tiro normal."
                ShotShape.LINE -> "Tiro que atravessa: acerta em cheio o primeiro inimigo e de raspão quem estiver no caminho."
                ShotShape.AREA -> "Explosão grande: acerta em cheio o alvo e de raspão quem estiver perto."
            }
        )
        append(' ')
        append(
            when (move) {
                "habilidade" -> "Dano ×${mult(multiplier)}."
                "ogi" -> "Golpe supremo: dano ×${mult(multiplier)}."
                else -> "Dano normal; acertar enche mais chakra."
            }
        )
        if (statuses.isNotEmpty()) {
            val list = statuses.map { "${it.label} (${turns(statusRules.turnsOf(it))})" }
            append(" Aplica ")
            append(
                if (list.size == 1) list[0]
                else list.dropLast(1).joinToString(", ") + " e " + list.last()
            )
            append('.')
        }
    }
}
