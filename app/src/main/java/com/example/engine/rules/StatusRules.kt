package com.example.engine.rules

/**
 * Efeitos negativos e passivas (etapa 6). Os efeitos são garantidos: o golpe que tem o efeito
 * na tabela sempre o aplica quando acerta. Os valores ficam na seção "efeitos" da tabela.
 */
enum class StatusKey(val key: String, val label: String) {
    /** Só nos golpes mais fortes (Ôgi). 1 contra 1: não anda nem usa técnica, mas atira. Em equipe: perde a vez. */
    PARALYSIS("paralisia", "Paralisia"),
    /** Não usa habilidade nem Ôgi. */
    SEAL("selamento", "Selamento"),
    /** Anda metade da distância. */
    SLOW("lentidao", "Lentidão"),
    /** Dano no começo de cada turno. */
    BURN("chamas", "Chamas"),
    POISON("veneno", "Veneno"),
    /** Recebe mais dano. */
    SUPPRESS("suprimido", "Suprimido");

    companion object {
        fun fromKey(key: String?): StatusKey? = entries.firstOrNull { it.key == key }
    }
}

/** Duração (em turnos de quem recebe) e força de cada efeito. */
data class StatusRules(
    val paralysisTurns: Int = 1,
    /** Turnos sem poder ser paralisado de novo depois de uma paralisia. */
    val paralysisImmunityTurns: Int = 2,
    val sealTurns: Int = 1,
    val slowTurns: Int = 2,
    val burnTurns: Int = 2,
    val poisonTurns: Int = 3,
    val suppressTurns: Int = 2,
    /** Dano extra que o suprimido recebe (0,15 = +15%). */
    val suppressExtraDamage: Float = 0.15f,
) {
    fun turnsOf(status: StatusKey): Int = when (status) {
        StatusKey.PARALYSIS -> paralysisTurns
        StatusKey.SEAL -> sealTurns
        StatusKey.SLOW -> slowTurns
        StatusKey.BURN -> burnTurns
        StatusKey.POISON -> poisonTurns
        StatusKey.SUPPRESS -> suppressTurns
    }
}

/** Uma passiva por ninja, de uma lista própria do jogo de artilharia. */
enum class PassiveKey(val key: String, val label: String, val description: String) {
    IRON_WILL("vontade_de_ferro", "Vontade de Ferro", "Ignora o primeiro efeito negativo da partida."),
    SHARP_EYE("olho_certeiro", "Olho Certeiro", "Crítico mais forte (acerto na parte de cima do corpo)."),
    SWIFT("passos_rapidos", "Passos Rápidos", "Anda mais longe a cada turno."),
    CHAKRA_FOCUS("foco_de_chakra", "Foco de Chakra", "Ganha chakra extra quando erra o tiro."),
    BARRIER("barreira", "Barreira", "Começa a partida com um escudo que absorve dano.");

    companion object {
        fun fromKey(key: String?): PassiveKey? = entries.firstOrNull { it.key == key }
    }
}

/** Força das passivas (seção "passivas" da tabela). */
data class PassiveRules(
    /** Olho Certeiro: soma ao multiplicador do crítico (1,3 + 0,2 = 1,5). */
    val sharpEyeCritBonus: Float = 0.2f,
    /** Passos Rápidos: movimento extra (0,3 = +30%). */
    val swiftMoveBonus: Float = 0.3f,
    /** Foco de Chakra: chakra a mais quando erra. */
    val chakraFocusOnMiss: Float = 10f,
    /** Barreira: escudo no começo da partida. */
    val barrierShield: Int = 15,
)

/** Efeitos de cada golpe de um ninja. */
data class StatusLoadout(
    val attack: List<StatusKey> = emptyList(),
    val skill: List<StatusKey> = emptyList(),
    val ultimate: List<StatusKey> = emptyList(),
)
