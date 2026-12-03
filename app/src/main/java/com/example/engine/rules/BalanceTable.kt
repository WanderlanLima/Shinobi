package com.example.engine.rules

import com.squareup.moshi.Moshi

/**
 * Tabela de equilíbrio do jogo (arquivo `balance/equilibrio.json` do repositório).
 *
 * O app DEV lê a versão da branch `dev` e o app principal, a da `main`. Ela tem regras
 * gerais (chakra, multiplicadores, dano dos efeitos) e uma linha por ninja. Um ninja sem
 * linha entra pelos padrões da seção "padroes" (função e elemento do pacote). Este arquivo não depende do Android,
 * para ser testado direto no computador e no GitHub.
 */
data class BalanceRules(
    val chakraPerTurn: Float = 15f,
    val chakraOnHit: Float = 20f,
    val chakraOnMiss: Float = 10f,
    val skillCost: Int = 40,
    val skillMultiplier: Float = 1.38f,
    val ultimateMultiplier: Float = 2.05f,
    val critMultiplier: Float = 1.3f,
    val splashFactor: Float = 0.38f,
    val chaseFactor: Float = 0.55f,
    val burnDamage: Int = 5,
    val poisonDamage: Int = 4,
    val elements: ElementRules = ElementRules(),
    /** Turno (contando todos os ninjas) em que a lava começa a subir. */
    val lavaStartRound: Int = 15,
    /** Quanto a lava sobe a cada turno, em pixels do mapa (o mapa tem 760 de altura). */
    val lavaRisePerTurn: Float = 30f,
    /** Dano em quem começa o turno com os pés na lava. */
    val lavaDamage: Int = 25,
    val statuses: StatusRules = StatusRules(),
    val passives: PassiveRules = PassiveRules(),
    /** Toque no momento certo: dano extra (0,15 = +15% do golpe). */
    val comboTapBonus: Float = 0.15f,
    /** Toque no momento certo: tempo do anel fechando, em segundos. */
    val comboTapDuration: Float = 0.8f,
    /** Toque no momento certo: parte final do tempo em que o toque vale (0,3 = últimos 30%). */
    val comboTapWindow: Float = 0.3f,
)

data class NinjaBalance(
    val id: String,
    val name: String? = null,
    /** "fogo", "agua", "terra", "vento" ou "relampago". */
    val nature: String? = null,
    val maxHp: Int? = null,
    val baseDmg: Int? = null,
    /** Formato do tiro de cada golpe. Golpe sem formato na tabela: tiro normal. */
    val shapes: ShotShapes = ShotShapes(),
    /** Efeitos negativos de cada golpe (sempre aplicados quando o golpe acerta). */
    val statuses: StatusLoadout = StatusLoadout(),
    val passive: PassiveKey? = null,
    /** Ajuste automático: o GitHub corrige vida e dano pelo simulador até ficar no padrão. */
    val autoTune: Boolean = false,
    /** Texto próprio de cada golpe ("ataque", "habilidade", "ogi"). Sem texto: descrição automática. */
    val descriptions: Map<String, String> = emptyMap(),
)

/** Vida, dano e passiva padrão de uma função (dano, tanque, suporte). */
data class RoleDefault(val maxHp: Int, val baseDmg: Int, val passive: PassiveKey?)

/** Efeito de assinatura de um elemento: em qual golpe ([move]: ataque, habilidade, ogi) e qual. */
data class ElementSignature(val move: String, val status: StatusKey)

/**
 * Padrões para ninja sem linha na tabela (seção "padroes"). O ninja novo já entra com
 * vida, dano e passiva da função dele, formatos padrão e o efeito do elemento dele.
 */
data class BalanceDefaults(
    val roles: Map<String, RoleDefault> = mapOf(
        "dano" to RoleDefault(96, 24, PassiveKey.SHARP_EYE),
        "tanque" to RoleDefault(110, 21, PassiveKey.IRON_WILL),
        "suporte" to RoleDefault(100, 22, PassiveKey.CHAKRA_FOCUS),
    ),
    val shapes: ShotShapes = ShotShapes(ShotShape.SINGLE, ShotShape.SINGLE, ShotShape.AREA),
    val elementEffects: Map<String, ElementSignature> = mapOf(
        "fogo" to ElementSignature("habilidade", StatusKey.BURN),
        "agua" to ElementSignature("habilidade", StatusKey.SLOW),
        "relampago" to ElementSignature("ogi", StatusKey.PARALYSIS),
        "vento" to ElementSignature("ogi", StatusKey.SUPPRESS),
        "terra" to ElementSignature("ogi", StatusKey.SEAL),
    ),
) {
    /** Linha montada pelos padrões. [nature] no formato da tabela ("fogo"...); [role] livre. */
    fun rowFor(id: String, name: String?, nature: String?, role: String?): NinjaBalance {
        val r = roles[roleKey(role)] ?: roles["dano"] ?: RoleDefault(96, 24, null)
        val sig = nature?.let { elementEffects[it] }
        fun on(move: String) = if (sig != null && sig.move == move) listOf(sig.status) else emptyList()
        return NinjaBalance(
            id = id,
            name = name,
            nature = nature,
            maxHp = r.maxHp,
            baseDmg = r.baseDmg,
            shapes = shapes,
            statuses = StatusLoadout(on("ataque"), on("habilidade"), on("ogi")),
            passive = r.passive,
            autoTune = true,
        )
    }

    companion object {
        val MOVES = listOf("ataque", "habilidade", "ogi")

        /** "dps"/"dano" → dano; "tank"/"tanque" → tanque; "support"/"suporte" → suporte. */
        fun roleKey(raw: String?): String {
            val s = raw?.trim()?.lowercase().orEmpty()
            return when {
                s.startsWith("tan") -> "tanque"
                s.startsWith("sup") -> "suporte"
                else -> "dano"
            }
        }
    }
}

data class BalanceTable(
    val rules: BalanceRules = BalanceRules(),
    val ninjas: Map<String, NinjaBalance> = emptyMap(),
    val defaults: BalanceDefaults = BalanceDefaults(),
) {
    companion object {
        /** Usada até a primeira tabela válida chegar (ou sem internet na primeira abertura). */
        val DEFAULT = BalanceTable()
        const val FORMAT_VERSION = 1
        val NATURES = setOf("fogo", "agua", "terra", "vento", "relampago")
    }
}

/** A tabela não pôde ser usada. [problems] explica cada campo, em português. */
class BalanceTableException(val problems: List<String>) :
    Exception("Tabela de equilíbrio inválida: ${problems.joinToString("; ")}")

/** Tabela em uso no app. Trocada só por uma tabela já validada. */
object BalanceStore {
    @Volatile
    var current: BalanceTable = BalanceTable.DEFAULT
}

object BalanceTableParser {
    private val adapter = Moshi.Builder().build().adapter(Any::class.java)

    /** Limites aceitos. Fora deles, a tabela inteira é recusada e o app segue com a anterior. */
    private val HP_RANGE = 50..300
    private val DMG_RANGE = 5..80
    private val CHAKRA_RANGE = 0f..100f
    private val MULT_RANGE = 0.5f..5f
    private val FACTOR_RANGE = 0f..2f
    private val DOT_RANGE = 0..50

    fun parse(json: String): BalanceTable {
        val parsed: Any? = try {
            adapter.fromJson(json)
        } catch (e: Exception) {
            throw BalanceTableException(listOf("o arquivo não é um JSON válido (${e.message})"))
        }
        val root = parsed as? Map<*, *>
            ?: throw BalanceTableException(listOf("o arquivo precisa ser um objeto JSON"))

        val problems = mutableListOf<String>()

        val format = (root["versaoFormato"] as? Number)?.toInt()
        if (format != BalanceTable.FORMAT_VERSION) {
            problems.add("versaoFormato precisa ser ${BalanceTable.FORMAT_VERSION} (veio $format)")
        }

        val defaults = BalanceRules()
        val r = root["regras"] as? Map<*, *> ?: emptyMap<String, Any?>()
        fun num(key: String): Number? = r[key].let { v ->
            when {
                v == null -> null
                v is Number -> v
                else -> { problems.add("regras.$key precisa ser um número"); null }
            }
        }
        fun f(key: String, def: Float, range: ClosedFloatingPointRange<Float>): Float {
            val v = num(key)?.toFloat() ?: return def
            if (v !in range) problems.add("regras.$key = $v está fora de ${range.start}..${range.endInclusive}")
            return v
        }
        fun i(key: String, def: Int, range: IntRange): Int {
            val v = num(key)?.toDouble() ?: return def
            if (v % 1.0 != 0.0) problems.add("regras.$key precisa ser um número inteiro")
            if (v.toInt() !in range) problems.add("regras.$key = ${v.toInt()} está fora de ${range.first}..${range.last}")
            return v.toInt()
        }
        val rules = BalanceRules(
            chakraPerTurn = f("chakraPorTurno", defaults.chakraPerTurn, CHAKRA_RANGE),
            chakraOnHit = f("chakraAoAcertar", defaults.chakraOnHit, CHAKRA_RANGE),
            chakraOnMiss = f("chakraAoErrar", defaults.chakraOnMiss, CHAKRA_RANGE),
            skillCost = i("custoHabilidade", defaults.skillCost, 1..100),
            skillMultiplier = f("multHabilidade", defaults.skillMultiplier, MULT_RANGE),
            ultimateMultiplier = f("multOgi", defaults.ultimateMultiplier, MULT_RANGE),
            critMultiplier = f("multCritico", defaults.critMultiplier, 1f..3f),
            splashFactor = f("fatorExplosao", defaults.splashFactor, FACTOR_RANGE),
            chaseFactor = f("fatorPerseguicao", defaults.chaseFactor, FACTOR_RANGE),
            burnDamage = i("danoChamas", defaults.burnDamage, DOT_RANGE),
            poisonDamage = i("danoVeneno", defaults.poisonDamage, DOT_RANGE),
            elements = parseElements(root["elementos"], problems),
            lavaStartRound = i("lavaRodadaInicio", defaults.lavaStartRound, 1..200),
            lavaRisePerTurn = f("lavaSubidaPorTurno", defaults.lavaRisePerTurn, 0f..200f),
            lavaDamage = i("lavaDano", defaults.lavaDamage, 0..200),
            comboTapBonus = f("toqueBonus", defaults.comboTapBonus, 0f..1f),
            comboTapDuration = f("toqueDuracao", defaults.comboTapDuration, 0.3f..3f),
            comboTapWindow = f("toqueJanela", defaults.comboTapWindow, 0.05f..1f),
            statuses = parseStatusRules(root["efeitos"], problems),
            passives = parsePassiveRules(root["passivas"], problems),
        )

        val ninjas = linkedMapOf<String, NinjaBalance>()
        val rawNinjas = root["ninjas"]
        if (rawNinjas != null && rawNinjas !is Map<*, *>) problems.add("ninjas precisa ser um objeto")
        val ninjaRows: Map<*, *> = rawNinjas as? Map<*, *> ?: emptyMap<String, Any?>()
        for ((key, value) in ninjaRows) {
            val id = key.toString()
            val row = value as? Map<*, *>
            if (row == null) {
                problems.add("ninjas.$id precisa ser um objeto")
                continue
            }
            fun n(field: String): Number? = row[field].let { v ->
                when {
                    v == null -> null
                    v is Number -> v
                    else -> { problems.add("ninjas.$id.$field precisa ser um número"); null }
                }
            }
            val hp = n("vida")?.toDouble()
            val dmg = n("dano")?.toDouble()
            // "critico" de tabelas antigas é ignorado: desde a etapa 3 o crítico vem da precisão.
            val nature = (row["elemento"] as? String)?.trim()?.lowercase()
            if (hp != null && (hp % 1.0 != 0.0 || hp.toInt() !in HP_RANGE)) {
                problems.add("ninjas.$id.vida = $hp precisa ser inteiro de ${HP_RANGE.first} a ${HP_RANGE.last}")
            }
            if (dmg != null && (dmg % 1.0 != 0.0 || dmg.toInt() !in DMG_RANGE)) {
                problems.add("ninjas.$id.dano = $dmg precisa ser inteiro de ${DMG_RANGE.first} a ${DMG_RANGE.last}")
            }
            val rawShapes = row["formatos"]
            if (rawShapes != null && rawShapes !is Map<*, *>) problems.add("ninjas.$id.formatos precisa ser um objeto")
            val shapeMap: Map<*, *> = rawShapes as? Map<*, *> ?: emptyMap<String, Any?>()
            fun shape(field: String): ShotShape {
                val raw = shapeMap[field] ?: return ShotShape.SINGLE
                return ShotShape.fromKey((raw as? String)?.trim()?.lowercase()) ?: run {
                    problems.add(
                        "ninjas.$id.formatos.$field = \"$raw\" precisa ser um de " +
                            ShotShape.entries.joinToString { it.key }
                    )
                    ShotShape.SINGLE
                }
            }
            val shapes = ShotShapes(attack = shape("ataque"), skill = shape("habilidade"), ultimate = shape("ogi"))

            val rawEffects = row["efeitos"]
            if (rawEffects != null && rawEffects !is Map<*, *>) problems.add("ninjas.$id.efeitos precisa ser um objeto")
            val effectMap: Map<*, *> = rawEffects as? Map<*, *> ?: emptyMap<String, Any?>()
            fun effects(field: String): List<StatusKey> {
                val raw = effectMap[field] ?: return emptyList()
                val list = raw as? List<*> ?: run {
                    problems.add("ninjas.$id.efeitos.$field precisa ser uma lista")
                    return emptyList()
                }
                return list.mapNotNull { item ->
                    StatusKey.fromKey((item as? String)?.trim()?.lowercase()) ?: run {
                        problems.add(
                            "ninjas.$id.efeitos.$field: \"$item\" precisa ser um de " +
                                StatusKey.entries.joinToString { it.key }
                        )
                        null
                    }
                }.distinct()
            }
            val statuses = StatusLoadout(effects("ataque"), effects("habilidade"), effects("ogi"))
            // Paralisia só nos golpes mais fortes (regra do planejamento).
            for ((field, list) in listOf("ataque" to statuses.attack, "habilidade" to statuses.skill)) {
                if (StatusKey.PARALYSIS in list) {
                    problems.add("ninjas.$id.efeitos.$field: paralisia só pode estar no ogi")
                }
            }
            val rawPassive = row["passiva"]
            val passive = when (rawPassive) {
                null -> null
                else -> PassiveKey.fromKey((rawPassive as? String)?.trim()?.lowercase()) ?: run {
                    problems.add(
                        "ninjas.$id.passiva = \"$rawPassive\" precisa ser uma de " +
                            PassiveKey.entries.joinToString { it.key }
                    )
                    null
                }
            }
            if (nature != null && nature !in BalanceTable.NATURES) {
                problems.add("ninjas.$id.elemento = \"$nature\" precisa ser um de ${BalanceTable.NATURES.joinToString()}")
            }
            ninjas[id] = NinjaBalance(
                id = id,
                name = row["nome"] as? String,
                nature = nature,
                maxHp = hp?.toInt(),
                baseDmg = dmg?.toInt(),
                shapes = shapes,
                statuses = statuses,
                passive = passive,
                autoTune = row["ajusteAutomatico"] == true,
                descriptions = parseDescriptions(id, row["descricoes"], problems),
            )
        }
        val defaultsParsed = parseDefaults(root["padroes"], problems)

        if (problems.isNotEmpty()) throw BalanceTableException(problems)
        return BalanceTable(rules = rules, ninjas = ninjas, defaults = defaultsParsed)
    }

    private fun parseDescriptions(id: String, raw: Any?, problems: MutableList<String>): Map<String, String> {
        if (raw == null) return emptyMap()
        val m = raw as? Map<*, *> ?: run { problems.add("ninjas.$id.descricoes precisa ser um objeto"); return emptyMap() }
        val out = linkedMapOf<String, String>()
        for ((k, v) in m) {
            val move = k.toString()
            if (move !in BalanceDefaults.MOVES) { problems.add("ninjas.$id.descricoes.$move: use ataque, habilidade ou ogi"); continue }
            val text = (v as? String)?.trim() ?: run { problems.add("ninjas.$id.descricoes.$move precisa ser um texto"); continue }
            if (text.length > 240) problems.add("ninjas.$id.descricoes.$move tem mais de 240 letras")
            if (text.isNotEmpty()) out[move] = text
        }
        return out
    }

    /** Seção "padroes". Parte ausente: padrão do jogo. */
    private fun parseDefaults(raw: Any?, problems: MutableList<String>): BalanceDefaults {
        val d = BalanceDefaults()
        if (raw == null) return d
        val m = raw as? Map<*, *> ?: run { problems.add("padroes precisa ser um objeto"); return d }

        val roles = LinkedHashMap(d.roles)
        (m["funcoes"] as? Map<*, *>)?.forEach { (k, v) ->
            val key = k.toString()
            if (key !in d.roles) { problems.add("padroes.funcoes.$key: use dano, tanque ou suporte"); return@forEach }
            val row = v as? Map<*, *> ?: run { problems.add("padroes.funcoes.$key precisa ser um objeto"); return@forEach }
            val base = d.roles.getValue(key)
            val hp = (row["vida"] as? Number)?.toInt() ?: base.maxHp
            val dmg = (row["dano"] as? Number)?.toInt() ?: base.baseDmg
            if (hp !in HP_RANGE) problems.add("padroes.funcoes.$key.vida = $hp fora de ${HP_RANGE.first}..${HP_RANGE.last}")
            if (dmg !in DMG_RANGE) problems.add("padroes.funcoes.$key.dano = $dmg fora de ${DMG_RANGE.first}..${DMG_RANGE.last}")
            val passive = when (val p = row["passiva"]) {
                null -> base.passive
                else -> PassiveKey.fromKey(p.toString()) ?: run {
                    problems.add("padroes.funcoes.$key.passiva = \"$p\" não existe"); base.passive
                }
            }
            roles[key] = RoleDefault(hp, dmg, passive)
        }

        val rawShapes = m["formatos"] as? Map<*, *>
        fun shape(field: String, def: ShotShape): ShotShape {
            val v = rawShapes?.get(field) ?: return def
            return ShotShape.fromKey(v.toString()) ?: run { problems.add("padroes.formatos.$field = \"$v\" não existe"); def }
        }
        val shapes = ShotShapes(shape("ataque", d.shapes.attack), shape("habilidade", d.shapes.skill), shape("ogi", d.shapes.ultimate))

        val effects = LinkedHashMap(d.elementEffects)
        (m["efeitoPorElemento"] as? Map<*, *>)?.forEach { (k, v) ->
            val nature = k.toString()
            if (nature !in BalanceTable.NATURES) { problems.add("padroes.efeitoPorElemento.$nature não é elemento"); return@forEach }
            if (v == null) { effects.remove(nature); return@forEach }
            val row = v as? Map<*, *> ?: run { problems.add("padroes.efeitoPorElemento.$nature precisa ser um objeto"); return@forEach }
            val move = row["golpe"]?.toString()
            val status = StatusKey.fromKey(row["efeito"]?.toString())
            when {
                move !in BalanceDefaults.MOVES -> problems.add("padroes.efeitoPorElemento.$nature.golpe precisa ser ataque, habilidade ou ogi")
                status == null -> problems.add("padroes.efeitoPorElemento.$nature.efeito não existe")
                status == StatusKey.PARALYSIS && move != "ogi" -> problems.add("padroes.efeitoPorElemento.$nature: paralisia só pode estar no ogi")
                else -> effects[nature] = ElementSignature(move!!, status)
            }
        }
        return BalanceDefaults(roles, shapes, effects)
    }

    /** Lê números de uma seção da tabela, anotando cada problema com o nome da seção. */
    private class Section(private val name: String, raw: Any?, private val problems: MutableList<String>) {
        val map: Map<*, *> = when {
            raw == null -> emptyMap<String, Any?>()
            raw is Map<*, *> -> raw
            else -> { problems.add("$name precisa ser um objeto"); emptyMap<String, Any?>() }
        }

        private fun num(key: String): Double? = map[key].let { v ->
            when {
                v == null -> null
                v is Number -> v.toDouble()
                else -> { problems.add("$name.$key precisa ser um número"); null }
            }
        }

        fun f(key: String, def: Float, range: ClosedFloatingPointRange<Float>): Float {
            val v = num(key)?.toFloat() ?: return def
            if (v !in range) problems.add("$name.$key = $v está fora de ${range.start}..${range.endInclusive}")
            return v
        }

        fun i(key: String, def: Int, range: IntRange): Int {
            val v = num(key) ?: return def
            if (v % 1.0 != 0.0) problems.add("$name.$key precisa ser um número inteiro")
            if (v.toInt() !in range) problems.add("$name.$key = ${v.toInt()} está fora de ${range.first}..${range.last}")
            return v.toInt()
        }
    }

    private fun parseStatusRules(raw: Any?, problems: MutableList<String>): StatusRules {
        val d = StatusRules()
        val s = Section("efeitos", raw, problems)
        return StatusRules(
            paralysisTurns = s.i("paralisiaTurnos", d.paralysisTurns, 1..3),
            paralysisImmunityTurns = s.i("imunidadeParalisiaTurnos", d.paralysisImmunityTurns, 0..5),
            sealTurns = s.i("selamentoTurnos", d.sealTurns, 1..5),
            slowTurns = s.i("lentidaoTurnos", d.slowTurns, 1..5),
            burnTurns = s.i("chamasTurnos", d.burnTurns, 1..5),
            poisonTurns = s.i("venenoTurnos", d.poisonTurns, 1..5),
            suppressTurns = s.i("suprimidoTurnos", d.suppressTurns, 1..5),
            suppressExtraDamage = s.f("suprimidoDanoExtra", d.suppressExtraDamage, 0f..1f),
        )
    }

    private fun parsePassiveRules(raw: Any?, problems: MutableList<String>): PassiveRules {
        val d = PassiveRules()
        val s = Section("passivas", raw, problems)
        return PassiveRules(
            sharpEyeCritBonus = s.f("olhoCerteiroCriticoExtra", d.sharpEyeCritBonus, 0f..1f),
            swiftMoveBonus = s.f("passosRapidosMovimentoExtra", d.swiftMoveBonus, 0f..1f),
            chakraFocusOnMiss = s.f("focoChakraAoErrar", d.chakraFocusOnMiss, 0f..50f),
            barrierShield = s.i("barreiraEscudo", d.barrierShield, 0..100),
        )
    }

    /** Seção "elementos". Campo ausente: valor padrão. */
    private fun parseElements(raw: Any?, problems: MutableList<String>): ElementRules {
        val d = ElementRules()
        if (raw != null && raw !is Map<*, *>) {
            problems.add("elementos precisa ser um objeto")
            return d
        }
        val e: Map<*, *> = raw as? Map<*, *> ?: return d
        fun num(key: String): Double? = e[key].let { v ->
            when {
                v == null -> null
                v is Number -> v.toDouble()
                else -> { problems.add("elementos.$key precisa ser um número"); null }
            }
        }
        fun f(key: String, def: Float, range: ClosedFloatingPointRange<Float>): Float {
            val v = num(key)?.toFloat() ?: return def
            if (v !in range) problems.add("elementos.$key = $v está fora de ${range.start}..${range.endInclusive}")
            return v
        }
        fun i(key: String, def: Int, range: IntRange): Int {
            val v = num(key) ?: return def
            if (v % 1.0 != 0.0) problems.add("elementos.$key precisa ser um número inteiro")
            if (v.toInt() !in range) problems.add("elementos.$key = ${v.toInt()} está fora de ${range.first}..${range.last}")
            return v.toInt()
        }
        return ElementRules(
            advantage = f("vantagem", d.advantage, 0f..0.5f),
            windResistWind = f("ventoSenteVento", d.windResistWind, 0f..1f),
            thunderSpeed = f("relampagoVelocidade", d.thunderSpeed, 0.5f..2f),
            thunderGravity = f("relampagoGravidade", d.thunderGravity, 0.2f..1.5f),
            waterBounces = i("aguaQuiques", d.waterBounces, 0..3),
            waterBounceKeep = f("aguaForcaQuique", d.waterBounceKeep, 0.1f..1f),
            fireTurns = i("fogoTurnos", d.fireTurns, 0..5),
            fireDamage = i("fogoDano", d.fireDamage, 0..50),
            fireRadius = f("fogoRaio", d.fireRadius, 20f..300f),
            earthCrater = f("terraCratera", d.earthCrater, 0.5f..3f),
        )
    }
}
