package com.example.engine

import com.example.model.DynamicCombatKit
import java.text.Normalizer

/**
 * Liga cada técnica ao seu próprio ícone dentro do pacote do ninja.
 *
 * O Shinobi Sprite Studio informa o arquivo em `iconFile` (combate_e_habilidades.json), mas o
 * pacote do jogo guarda os ícones em `icons/` e o pacote completo em `icones_skills/`.
 */
object SkillIconResolver {

    const val ATTACK = "attack"
    const val SKILL = "skill"
    const val ULTIMATE = "ultimate"
    fun chaseKey(index: Int) = "chase:$index"
    fun passiveKey(index: Int) = "passive:$index"

    private val imageFile = Regex("\\.(png|webp|jpe?g)$", RegexOption.IGNORE_CASE)
    private val iconDir = Regex("(^|/)(icons|icones_skills)/", RegexOption.IGNORE_CASE)

    /** @return chave da técnica → caminho do ícone, exatamente como aparece em [files]. */
    fun resolve(kit: DynamicCombatKit, files: Collection<String>): Map<String, String> {
        val images = files.map { it.replace('\\', '/') }.filter { imageFile.containsMatchIn(it) }.sorted()
        val icons = images.filter { iconDir.containsMatchIn(it) }

        fun declared(path: String?): String? {
            if (path.isNullOrBlank()) return null
            val wanted = path.replace('\\', '/').removePrefix("./").trimStart('/')
            return images.firstOrNull { it.equals(wanted, ignoreCase = true) }
                // mesmo arquivo em outra pasta (icones_skills/ exportado como icons/)
                ?: icons.firstOrNull { stem(it).equals(stem(wanted), ignoreCase = true) }
        }

        fun byPrefix(prefix: Regex): String? = icons.firstOrNull { prefix.containsMatchIn(stem(it).lowercase()) }

        fun byName(name: String, group: String): String? {
            val slug = slug(name)
            if (slug.isEmpty()) return null
            val group1 = Regex(group)
            return icons.firstOrNull {
                val s = stem(it).lowercase()
                group1.containsMatchIn(s) && slug(s).endsWith("_$slug")
            }
        }

        val result = LinkedHashMap<String, String>()
        fun put(key: String, value: String?) {
            if (value != null) result[key] = value
        }

        put(ATTACK, declared(kit.attack.iconFile) ?: byPrefix(Regex("^01_")))
        if (kit.hasDistinctSkill) {
            put(SKILL, declared(kit.skill.iconFile) ?: byPrefix(Regex("^02_")))
        }
        put(ULTIMATE, declared(kit.ultimate.iconFile) ?: byPrefix(Regex("^03_")))
        kit.chasers.forEachIndexed { i, chase ->
            // perseguições e passivas: o nome é mais confiável que a numeração do arquivo
            put(
                chaseKey(i),
                declared(chase.iconFile)
                    ?: byName(chase.name, "perseguicao|passiva")
                    ?: byPrefix(Regex("^\\d+_perseguicao_${i + 1}_")),
            )
        }
        kit.passiveDisplayList.forEachIndexed { i, passive ->
            put(
                passiveKey(i),
                declared(passive.iconFile)
                    ?: byName(passive.name, "passiva")
                    ?: byPrefix(Regex("^passiva_0*${i + 1}_")),
            )
        }
        return result
    }

    private fun stem(path: String) = path.substringAfterLast('/').substringBeforeLast('.')

    private fun slug(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
}
