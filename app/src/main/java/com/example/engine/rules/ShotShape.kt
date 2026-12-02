package com.example.engine.rules

/**
 * Formato do tiro de cada golpe (vem da tabela de equilíbrio, por golpe de cada ninja).
 *
 * - [SINGLE]: tiro normal.
 * - [LINE]: o tiro atravessa. O primeiro inimigo atingido recebe o golpe e o combo; os
 *   outros no caminho recebem o dano secundário.
 * - [AREA]: explosão maior. O inimigo atingido em cheio recebe o golpe e o combo; os outros
 *   dentro da área recebem o dano secundário.
 */
enum class ShotShape(val key: String, val label: String) {
    SINGLE("unico", "Um alvo"),
    LINE("linha", "Atravessa"),
    AREA("area", "Área");

    companion object {
        fun fromKey(key: String?): ShotShape? = entries.firstOrNull { it.key == key }
    }
}

/** Formato de cada golpe de um ninja. */
data class ShotShapes(
    val attack: ShotShape = ShotShape.SINGLE,
    val skill: ShotShape = ShotShape.SINGLE,
    val ultimate: ShotShape = ShotShape.SINGLE,
)
