package com.example.engine.rules

import com.example.engine.ProjectilePhysics
import com.example.model.NatureKey

/**
 * Valores dos elementos, na seção "elementos" da tabela de equilíbrio.
 *
 * - Vento: sente só [windResistWind] do vento do mapa.
 * - Relâmpago: tiro [thunderSpeed] vezes mais rápido e com [thunderGravity] da gravidade
 *   (mais reto); mais forte, mas pede mais precisão.
 * - Água: quica [waterBounces] vez(es) no chão antes de explodir, guardando [waterBounceKeep]
 *   da velocidade.
 * - Fogo: onde o tiro cai ou acerta, o chão fica em chamas por [fireTurns] turnos de cada
 *   ninja, num raio de [fireRadius] px, tirando [fireDamage] de quem começa o turno nele.
 * - Terra: crateras [earthCrater] vezes maiores.
 * - Vantagem: dano [advantage] maior contra o elemento que vence (e menor contra o que perde),
 *   no ciclo Fogo > Vento > Relâmpago > Terra > Água > Fogo.
 */
data class ElementRules(
    val advantage: Float = 0.10f,
    val windResistWind: Float = 0.5f,
    val thunderSpeed: Float = 1.12f,
    val thunderGravity: Float = 0.85f,
    val waterBounces: Int = 1,
    val waterBounceKeep: Float = 0.55f,
    val fireTurns: Int = 2,
    val fireDamage: Int = 4,
    val fireRadius: Float = 80f,
    val earthCrater: Float = 1.5f,
)

object ElementEffects {

    /** Quem cada elemento vence. */
    private val BEATS = mapOf(
        NatureKey.FIRE to NatureKey.WIND,
        NatureKey.WIND to NatureKey.THUNDER,
        NatureKey.THUNDER to NatureKey.EARTH,
        NatureKey.EARTH to NatureKey.WATER,
        NatureKey.WATER to NatureKey.FIRE,
    )

    fun beats(attacker: NatureKey, defender: NatureKey): Boolean = BEATS[attacker] == defender

    /** Multiplicador de dano do [attacker] contra o [defender]. */
    fun advantage(attacker: NatureKey, defender: NatureKey, rules: ElementRules): Float = when {
        beats(attacker, defender) -> 1f + rules.advantage
        beats(defender, attacker) -> 1f - rules.advantage
        else -> 1f
    }

    /** Como o tiro do elemento se move. */
    fun motionFor(nature: NatureKey, rules: ElementRules): ProjectilePhysics.Motion = when (nature) {
        NatureKey.WIND -> ProjectilePhysics.Motion(windFactor = rules.windResistWind)
        NatureKey.THUNDER -> ProjectilePhysics.Motion(
            speedFactor = rules.thunderSpeed,
            gravityFactor = rules.thunderGravity,
        )
        NatureKey.WATER -> ProjectilePhysics.Motion(
            bounces = rules.waterBounces,
            restitution = rules.waterBounceKeep,
        )
        else -> ProjectilePhysics.Motion.NEUTRAL
    }

    /** Frase curta para a tela de escolha. */
    fun shortDescription(nature: NatureKey): String = when (nature) {
        NatureKey.WIND -> "sofre menos com o vento"
        NatureKey.THUNDER -> "tiro rápido e reto"
        NatureKey.WATER -> "o tiro quica 1 vez"
        NatureKey.FIRE -> "deixa o chão em chamas"
        NatureKey.EARTH -> "crateras maiores"
    }
}
