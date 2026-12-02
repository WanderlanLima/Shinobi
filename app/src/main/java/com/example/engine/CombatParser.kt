package com.example.engine

import android.graphics.Color
import com.example.BuildConfig
import com.example.model.*
import java.text.Normalizer

object CombatParser {
    val NATURE_COLORS_INT: Map<NatureKey, Int> = mapOf(
        NatureKey.WIND to Color.parseColor("#34D399"),
        NatureKey.THUNDER to Color.parseColor("#A78BFA"),
        NatureKey.WATER to Color.parseColor("#38BDF8"),
        NatureKey.FIRE to Color.parseColor("#FB923C"),
        NatureKey.EARTH to Color.parseColor("#D6A15C"),
    )

    val NATURE_LABELS: Map<NatureKey, String> = mapOf(
        NatureKey.WIND to "Vento",
        NatureKey.THUNDER to "Relâmpago",
        NatureKey.WATER to "Água",
        NatureKey.FIRE to "Fogo",
        NatureKey.EARTH to "Terra",
    )

    val CHASE_STATE_LABELS: Map<ChaseState, String> = mapOf(
        ChaseState.POPUP to "Flutuação baixa",
        ChaseState.LAUNCHER to "Flutuação alta",
        ChaseState.BACK to "Empurrão",
        ChaseState.FALL to "Queda",
    )

    val CHASE_BANNER_LABELS: Map<ChaseState, String> = mapOf(
        ChaseState.POPUP to "FLUTUAÇÃO",
        ChaseState.LAUNCHER to "FLUTUAÇÃO ALTA",
        ChaseState.BACK to "REPELIDO",
        ChaseState.FALL to "CAÍDO",
    )

    val CHASE_LAUNCH_VY: Map<ChaseState, Float> = mapOf(
        ChaseState.POPUP to -380f,
        ChaseState.LAUNCHER to -630f,
        ChaseState.BACK to -180f,
        ChaseState.FALL to 0f,
    )

    private fun stripAccents(raw: String): String {
        val norm = Normalizer.normalize(raw, Normalizer.Form.NFD)
        return norm.replace(Regex("[\\u0300-\\u036f]"), "")
    }

    fun toGameSlug(raw: String?, fallback: String = "item"): String {
        val cleaned = stripAccents(raw ?: "")
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
        return cleaned.ifEmpty { fallback }
    }

    fun normalizeNature(raw: String?): NatureKey {
        val s = stripAccents(raw ?: "").lowercase().trim()
        return when {
            s.contains("wind") || s.contains("vento") -> NatureKey.WIND
            s.contains("thunder") || s.contains("relampago") || s.contains("trovao") || s.contains("raio") -> NatureKey.THUNDER
            s.contains("water") || s.contains("agua") -> NatureKey.WATER
            s.contains("fire") || s.contains("fogo") || s.contains("chama") -> NatureKey.FIRE
            s.contains("earth") || s.contains("terra") -> NatureKey.EARTH
            else -> NatureKey.FIRE
        }
    }

    fun normalizeChaseState(raw: String?): ChaseState? {
        val s = stripAccents(raw ?: "").lowercase().trim()
        if (s.isEmpty()) return null
        return when {
            s == "popup" || s.contains("flutuacao baixa") || s.contains("pequena flutuacao") -> ChaseState.POPUP
            s == "launcher" || s.contains("flutuacao alta") || s.contains("grande flutuacao") -> ChaseState.LAUNCHER
            s == "back" || s.contains("empurr") || s.contains("repel") -> ChaseState.BACK
            s == "fall" || s.contains("queda") || s.contains("caid") -> ChaseState.FALL
            s.contains("flutuacao") -> ChaseState.POPUP
            else -> null
        }
    }

    fun parseStatusEffects(appliedEffects: List<String>?, desc: String?): List<StatusEffectSpec> {
        val found = LinkedHashMap<String, StatusEffectSpec>()
        val combined = buildList {
            if (appliedEffects != null) addAll(appliedEffects)
            if (!desc.isNullOrBlank()) add(desc)
        }.joinToString(" | ")
        val low = stripAccents(combined).lowercase()

        if (Regex("\\b(chamas|queimadura|incendiar|ignitar|burn|fogo continuo)\\b").containsMatchIn(low)) {
            found["burn"] = StatusEffectSpec(StatusEffectKind.BURN, "Chamas", 2, 1f, 5)
        }
        if (Regex("\\b(paralisia|paralisar|paralisa|imobilidade|imobiliza|atordoar|stun|paralysis|caos)\\b").containsMatchIn(low)) {
            val isGuarantee = Regex("causa\\s+(paralisia|imobilidade|atordoamento)").containsMatchIn(low)
            found["paralysis"] = StatusEffectSpec(
                StatusEffectKind.PARALYSIS,
                "Paralisia",
                1,
                if (isGuarantee) 0.55f else 0.35f,
                1,
            )
        }
        if (Regex("\\b(veneno|envenenamento|poison|toxina)\\b").containsMatchIn(low)) {
            found["poison"] = StatusEffectSpec(StatusEffectKind.POISON, "Veneno", 3, 1f, 4)
        }
        if (Regex("\\b(selamento|sela|acupuntura|interrupcao|seal)\\b").containsMatchIn(low)) {
            found["seal"] = StatusEffectSpec(StatusEffectKind.SEAL, "Selamento", 1, 0.75f, 1)
        }
        if (Regex("\\b(lentidao|desacelerar|slow)\\b").containsMatchIn(low)) {
            found["slow"] = StatusEffectSpec(StatusEffectKind.SLOW, "Lentidão", 2, 0.85f, 1)
        }
        if (Regex("\\b(cura|curar|recupera vida|regenera|heal)\\b").containsMatchIn(low)) {
            found["heal"] = StatusEffectSpec(StatusEffectKind.HEAL, "Cura", 1, 1f, 14)
        }
        if (Regex("\\b(escudo|barreira|shield)\\b").containsMatchIn(low)) {
            found["shield"] = StatusEffectSpec(StatusEffectKind.SHIELD, "Escudo", 2, 1f, 16)
        }
        return found.values.toList()
    }

    fun inferRolesFromAnimList(animNames: List<String>): GameCharacterRoles {
        val byLower = animNames.associateBy { it.lowercase() }
        val used = mutableSetOf<String>()

        fun take(patterns: List<Regex>): String? {
            for (pat in patterns) {
                for (name in animNames) {
                    if (name in used) continue
                    if (pat.containsMatchIn(name.lowercase())) {
                        used.add(name)
                        return name
                    }
                }
            }
            return null
        }

        val idle = take(listOf(Regex("^idle$"), Regex("^stand$"), Regex("^wait$"), Regex("^idle_?\\d*$"), Regex("idle")))
        val move = take(listOf(Regex("^move$"), Regex("^run$"), Regex("^walk$"), Regex("^dash$"), Regex("run|move")))
        val jump = take(listOf(Regex("^jump$"), Regex("^fly$"), Regex("^air$"), Regex("jump")))
        val fly = byLower["fly"] ?: byLower["air"]
        val fall = take(listOf(Regex("^fall$"), Regex("^down$"), Regex("^knockdown$"), Regex("fall")))
        val attack = take(listOf(Regex("^attack$"), Regex("^atk$"), Regex("^pugong$"), Regex("^attack_?1$"), Regex("^normal_?attack$")))
        val ultimate = take(listOf(Regex("^ultimate$"), Regex("^uniqueskill$"), Regex("^superuniqueskill$"), Regex("^aoyi$"), Regex("^ogi$"), Regex("unique|ultimate|aoyi|super")))
        val chase = take(listOf(Regex("^chase$"), Regex("^chase_?1$"), Regex("^chase_?1action$"), Regex("^zhuida$"), Regex("chase|zhuida|perseg|gatilho")))
        val hurt = take(listOf(Regex("^hurt$"), Regex("^hurt_?1$"), Regex("^hit$"), Regex("^behit$"), Regex("hurt|behit")))
        val die = take(listOf(Regex("^die$"), Regex("^dead$"), Regex("^death$"), Regex("die|dead")))
        val win = take(listOf(Regex("^win$"), Regex("^victory$"), Regex("^pose$"), Regex("win|victory")))

        val skills = mutableListOf<String>()
        for (name in animNames) {
            if (name in used) continue
            val low = name.lowercase()
            if (Regex("^(skill|chase|gatilho|jutsu|atk|attack|combo|aoyi|unique|special)").containsMatchIn(low)) {
                skills.add(name)
                used.add(name)
            }
        }
        return GameCharacterRoles(
            idle = idle ?: animNames.firstOrNull(),
            move = move,
            jump = jump,
            fall = fall,
            attack = attack,
            skills = skills,
            ultimate = ultimate,
            chase = chase,
            hurt = hurt,
            fly = fly,
            die = die,
            win = win,
        )
    }

    fun normalizeCharacterRoles(
        rawRoles: GameCharacterRoles?,
        animNames: List<String>,
    ): GameCharacterRoles {
        val inferred = inferRolesFromAnimList(animNames)
        val mergedSkills = (rawRoles?.skills.orEmpty() + inferred.skills).distinct()
        val chaseFromSkills = mergedSkills.firstOrNull {
            Regex("chase|zhuida|perseg|gatilho", RegexOption.IGNORE_CASE).containsMatchIn(it)
        }
        return GameCharacterRoles(
            idle = rawRoles?.idle?.takeIf { it.isNotBlank() } ?: inferred.idle,
            move = rawRoles?.move?.takeIf { it.isNotBlank() } ?: inferred.move,
            jump = rawRoles?.jump?.takeIf { it.isNotBlank() } ?: inferred.jump,
            fly = rawRoles?.fly?.takeIf { it.isNotBlank() } ?: inferred.fly,
            fall = rawRoles?.fall?.takeIf { it.isNotBlank() } ?: inferred.fall,
            attack = rawRoles?.attack?.takeIf { it.isNotBlank() } ?: inferred.attack,
            skills = mergedSkills,
            ultimate = rawRoles?.ultimate?.takeIf { it.isNotBlank() } ?: inferred.ultimate,
            chase = rawRoles?.chase?.takeIf { it.isNotBlank() } ?: chaseFromSkills ?: inferred.chase,
            hurt = rawRoles?.hurt?.takeIf { it.isNotBlank() } ?: inferred.hurt,
            die = rawRoles?.die?.takeIf { it.isNotBlank() } ?: inferred.die,
            win = rawRoles?.win?.takeIf { it.isNotBlank() } ?: inferred.win,
        )
    }

    fun resolveRoleAnimationSlug(
        roles: GameCharacterRoles,
        availableAnims: Set<String>,
        requestedRole: AnimRoleKey,
        preferredSlug: String? = null,
    ): String? {
        fun has(s: String?): Boolean = !s.isNullOrBlank() && availableAnims.contains(s)
        fun pick(s: String?): String? = if (has(s)) s else null

        if (has(preferredSlug)) return preferredSlug

        fun findSkillMatching(regex: Regex): String? {
            for (s in roles.skills) {
                if (has(s) && regex.containsMatchIn(s.lowercase())) return s
            }
            for (s in availableAnims) {
                if (regex.containsMatchIn(s.lowercase())) return s
            }
            return null
        }

        return when (requestedRole) {
            AnimRoleKey.IDLE ->
                pick(roles.idle) ?: findSkillMatching(Regex("idle|stand")) ?: availableAnims.firstOrNull()
            AnimRoleKey.MOVE ->
                pick(roles.move) ?: findSkillMatching(Regex("^(run|move|walk)")) ?: pick(roles.idle) ?: availableAnims.firstOrNull()
            AnimRoleKey.JUMP ->
                pick(roles.jump) ?: pick(roles.fly) ?: findSkillMatching(Regex("jump|fly")) ?: pick(roles.move) ?: pick(roles.idle)
            AnimRoleKey.FLY ->
                pick(roles.fly) ?: pick(roles.jump) ?: findSkillMatching(Regex("fly|air|jump|hurt")) ?: pick(roles.hurt) ?: pick(roles.fall) ?: pick(roles.idle)
            AnimRoleKey.FALL ->
                pick(roles.fall) ?: findSkillMatching(Regex("fall|down")) ?: pick(roles.hurt) ?: pick(roles.idle)
            AnimRoleKey.ATTACK ->
                pick(roles.attack) ?: findSkillMatching(Regex("^(attack|atk|pugong)")) ?: roles.skills.firstOrNull { has(it) } ?: pick(roles.idle)
            AnimRoleKey.SKILL -> {
                val nonChaseSkill = roles.skills.firstOrNull {
                    has(it) && !Regex("chase|zhuida|ultimate|unique").containsMatchIn(it.lowercase())
                }
                nonChaseSkill ?: findSkillMatching(Regex("^skill")) ?: roles.skills.firstOrNull { has(it) } ?: pick(roles.attack) ?: pick(roles.idle)
            }
            AnimRoleKey.ULTIMATE ->
                pick(roles.ultimate)
                    ?: findSkillMatching(Regex("ultimate|unique|aoyi|ogi|super"))
                    ?: roles.skills.lastOrNull()?.let { pick(it) }
                    ?: pick(roles.attack)
                    ?: pick(roles.idle)
            AnimRoleKey.CHASE -> {
                val chaseSkill = pick(roles.chase)
                    ?: roles.skills.firstOrNull { has(it) && Regex("chase|zhuida|perseg").containsMatchIn(it.lowercase()) }
                    ?: findSkillMatching(Regex("chase|zhuida"))
                chaseSkill ?: roles.skills.firstOrNull { has(it) } ?: pick(roles.attack) ?: pick(roles.idle)
            }
            AnimRoleKey.HURT ->
                pick(roles.hurt) ?: findSkillMatching(Regex("hurt|hit|behit")) ?: pick(roles.fall) ?: pick(roles.idle)
            AnimRoleKey.DIE ->
                pick(roles.die) ?: findSkillMatching(Regex("die|dead")) ?: pick(roles.fall) ?: pick(roles.hurt) ?: pick(roles.idle)
            AnimRoleKey.WIN ->
                pick(roles.win) ?: findSkillMatching(Regex("win|victory")) ?: pick(roles.idle)
        }
    }

    private fun pickSkillEntry(skills: Map<String, RawSkillEntry>, keys: List<String>): RawSkillEntry? {
        for (k in keys) {
            skills[k]?.let { return it }
        }
        for (k in keys) {
            val low = k.lowercase()
            val match = skills.entries.firstOrNull { (ek, ev) ->
                ek.lowercase() == low || (ev.slotLabel?.lowercase()?.contains(low) == true)
            }
            if (match != null) return match.value
        }
        return null
    }

    fun buildDynamicCombatKit(
        combatJson: RawCombatJson?,
        roles: GameCharacterRoles,
        fallbackName: String,
        overrideMaxHp: Int? = null,
        overrideBaseDmg: Int? = null,
        overrideNature: String? = null,
        overrideRoleLabel: String? = null,
        availableAnims: Collection<String> = emptyList(),
    ): DynamicCombatKit {
        val bs = combatJson?.baseStats
        val skillsMap = combatJson?.skills.orEmpty()
        val passives = combatJson?.passives.orEmpty()

        val nature = normalizeNature(combatJson?.nature ?: combatJson?.natureLabel ?: overrideNature)
        val natureLabel = combatJson?.natureLabel ?: NATURE_LABELS[nature] ?: "Fogo"
        val roleCode = (combatJson?.combatRole ?: "dps").lowercase()
        val roleLabel = combatJson?.combatRoleLabel
            ?: overrideRoleLabel
            ?: when (roleCode) {
                "tank" -> "Tanque"
                "support" -> "Suporte"
                else -> "Dano"
            }

        val displayHp = kotlin.math.round(bs?.hp ?: 2100.0).toInt()
        val displayAtk = kotlin.math.round(bs?.attack ?: 560.0).toInt()
        val displayDef = kotlin.math.round(bs?.defense ?: 115.0).toInt()

        val isTank = roleCode == "tank" || roleLabel.lowercase().contains("tanq")
        val computedMaxHp = kotlin.math.round(
            minOf(145.0, maxOf(90.0, (if (isTank) 114.0 else 96.0) + ((displayHp - 2000.0) / 140.0)))
        ).toInt()
        val computedBaseDmg = kotlin.math.round(
            minOf(34.0, maxOf(20.0, 24.0 + ((displayAtk - 500.0) / 85.0)))
        ).toInt()
        // Passivas da fase 1 (só na build de desenvolvimento até validar no jogo).
        // Overrides explícitos (ex.: modos especiais) continuam tendo prioridade e não recebem bônus.
        val bonus = PassiveRules.bonusesFor(passives, enabled = BuildConfig.IS_DEV)
        val maxHp = overrideMaxHp
            ?: kotlin.math.round(computedMaxHp * (1.0 + bonus.hpRate)).toInt()
        val baseDmg = overrideBaseDmg
            ?: kotlin.math.round(computedBaseDmg * (1.0 + bonus.attackRate)).toInt()
        val critChance = minOf(0.35f, maxOf(0.08f, ((bs?.crit ?: 100.0) / 1000.0).toFloat())) +
            bonus.critAdd.toFloat()

        val rawAttack = pickSkillEntry(skillsMap, listOf("attack", "atk", "ataque normal"))
        val rawSkill = pickSkillEntry(skillsMap, listOf("skill", "habilidade", "skill1"))
        val rawUlt = pickSkillEntry(skillsMap, listOf("UniqueSkill", "superUniqueSkill", "ultimate", "esotérica", "ôgi", "ogi"))

        val initiators = combatJson?.initiators.orEmpty()
        val initAttack = initiators.firstOrNull { it.slot == "attack" }
        val initSkill = initiators.firstOrNull { it.slot == "skill" }
        val initUlt = initiators.firstOrNull { it.slot == "UniqueSkill" || it.slot == "ultimate" }

        fun extractState(
            skill: RawSkillEntry?,
            init: RawChaseComboLink?,
            fallback: ChaseState,
        ): ChaseState {
            val rawList = (skill?.causesChaseStates.orEmpty() + init?.causesStates.orEmpty())
            for (st in rawList) {
                normalizeChaseState(st)?.let { return it }
            }
            val descLow = skill?.descPlain?.lowercase().orEmpty()
            if (descLow.isNotEmpty()) {
                if (descLow.contains("empurr") || descLow.contains("repel")) return ChaseState.BACK
                if (descLow.contains("flutuação alta") || descLow.contains("grande flutuação")) return ChaseState.LAUNCHER
                if (descLow.contains("queda") || descLow.contains("derruba")) return ChaseState.FALL
                if (descLow.contains("flutuação")) return ChaseState.POPUP
            }
            return fallback
        }

        val attackState = extractState(rawAttack, initAttack, ChaseState.POPUP)
        val skillState = extractState(rawSkill, initSkill, attackState)
        val ultState = extractState(rawUlt, initUlt, ChaseState.LAUNCHER)

        val attackEffects = parseStatusEffects(
            rawAttack?.appliedEffects.orEmpty() + initAttack?.appliedEffects.orEmpty(),
            rawAttack?.descPlain,
        )
        val skillEffects = parseStatusEffects(
            rawSkill?.appliedEffects.orEmpty() + initSkill?.appliedEffects.orEmpty(),
            rawSkill?.descPlain,
        )
        val ultEffects = parseStatusEffects(
            rawUlt?.appliedEffects.orEmpty() + initUlt?.appliedEffects.orEmpty(),
            rawUlt?.descPlain,
        )

        val allKnownAnims = buildSet {
            addAll(availableAnims)
            listOfNotNull(
                roles.idle, roles.move, roles.jump, roles.fly, roles.fall,
                roles.attack, roles.ultimate, roles.chase, roles.hurt, roles.die, roles.win,
            ).forEach { add(it) }
            addAll(roles.skills)
        }

        fun matchAnimHint(hint: String?): String? {
            if (hint.isNullOrBlank()) return null
            if (allKnownAnims.contains(hint)) return hint
            val low = hint.lowercase()
            val slug = toGameSlug(hint, "")
            return allKnownAnims.firstOrNull { candidate ->
                candidate.lowercase() == low || (slug.isNotEmpty() && toGameSlug(candidate, "") == slug)
            }
        }

        val distinctSkillSlug = matchAnimHint(rawSkill?.animKey)
            ?: roles.skills.firstOrNull {
                !Regex("chase|zhuida|ultimate|unique").containsMatchIn(it.lowercase()) && it != roles.attack
            }
        val attackAnimSlug = matchAnimHint(rawAttack?.animKey) ?: roles.attack
        val ultAnimSlug = matchAnimHint(rawUlt?.animKey) ?: roles.ultimate ?: distinctSkillSlug ?: roles.attack

        val firstName = fallbackName.split(" ").firstOrNull().orEmpty().ifEmpty { fallbackName }
        val attackSpec = ActionSkillSpec(
            slot = ActionChoice.ATTACK,
            slotLabel = rawAttack?.slotLabel ?: "Ataque Normal",
            name = rawAttack?.name ?: "Golpe de $firstName",
            description = rawAttack?.descShort ?: rawAttack?.descPlain ?: "Ataque básico com ganho de chakra.",
            causesState = attackState,
            statusEffects = attackEffects,
            damageMultiplier = 1.0f,
            chakraCost = 0,
            animSlug = attackAnimSlug,
            iconFile = rawAttack?.iconFile,
        )
        val skillSpec = ActionSkillSpec(
            slot = ActionChoice.SKILL,
            slotLabel = rawSkill?.slotLabel ?: "Habilidade",
            name = rawSkill?.name ?: rawAttack?.name ?: "Jutsu Especial",
            description = rawSkill?.descShort ?: rawSkill?.descPlain ?: "Técnica shinobi com dano ampliado.",
            causesState = skillState,
            statusEffects = if (skillEffects.isNotEmpty()) skillEffects else attackEffects,
            damageMultiplier = 1.38f,
            chakraCost = 40,
            animSlug = distinctSkillSlug ?: attackAnimSlug,
            iconFile = rawSkill?.iconFile,
        )
        val ultSpec = ActionSkillSpec(
            slot = ActionChoice.ULTIMATE,
            slotLabel = rawUlt?.slotLabel ?: "Ôgi (Ultimate)",
            name = rawUlt?.name ?: "Técnica Suprema",
            description = rawUlt?.descShort ?: rawUlt?.descPlain ?: "Técnica definitiva com impacto massivo.",
            causesState = ultState,
            statusEffects = if (ultEffects.isNotEmpty()) ultEffects else skillEffects,
            damageMultiplier = 2.05f,
            chakraCost = 100,
            animSlug = ultAnimSlug,
            iconFile = rawUlt?.iconFile,
        )

        val chasers = mutableListOf<ChaseSkillSpec>()
        val seenChaseKeys = mutableSetOf<String>()
        val chaseRegex = Regex("chase|zhuida|perseg|gatilho", RegexOption.IGNORE_CASE)
        val chaseAnimSlugs = buildList {
            roles.chase?.let { add(it) }
            addAll(roles.skills.filter { chaseRegex.containsMatchIn(it) })
            addAll(allKnownAnims.filter { chaseRegex.containsMatchIn(it) })
        }.distinct()

        fun addChaser(
            slot: String,
            name: String,
            reqRaw: List<String>,
            causesRaw: List<String>,
            applied: List<String>,
            desc: String?,
            animKey: String?,
            iconFile: String?,
        ) {
            val reqs = reqRaw.mapNotNull { normalizeChaseState(it) }
            if (reqs.isEmpty()) return
            val dedupe = "${name.lowercase()}::${reqs.joinToString(",")}"
            if (!seenChaseKeys.add(dedupe)) return
            val causes = causesRaw.firstNotNullOfOrNull { normalizeChaseState(it) } ?: ChaseState.FALL
            val idx = chasers.size
            val slotSlug = toGameSlug(slot, "")
            val slotMatchedAnim = matchAnimHint(animKey)
                ?: matchAnimHint(skillsMap[slot]?.animKey)
                ?: chaseAnimSlugs.firstOrNull { slotSlug.isNotEmpty() && toGameSlug(it, "").contains(slotSlug) }
            chasers.add(
                ChaseSkillSpec(
                    slot = slot,
                    name = name,
                    requiresStates = reqs,
                    causesState = causes,
                    statusEffects = parseStatusEffects(applied, desc),
                    iconFile = iconFile,
                    animSlug = slotMatchedAnim ?: chaseAnimSlugs.getOrNull(idx) ?: chaseAnimSlugs.firstOrNull() ?: roles.chase ?: roles.attack,
                )
            )
        }

        for (ch in combatJson?.chasers.orEmpty()) {
            val skRef = ch.slot?.let { skillsMap[it] }
            addChaser(
                slot = ch.slot ?: "chase${chasers.size + 1}",
                name = ch.skillName.ifBlank { "Perseguição" },
                reqRaw = ch.requiresStates,
                causesRaw = ch.causesStates,
                applied = ch.appliedEffects,
                desc = skRef?.descPlain,
                animKey = skRef?.animKey,
                iconFile = skRef?.iconFile,
            )
        }
        for ((slot, sk) in skillsMap) {
            if (sk.chaseTriggers.isNotEmpty()) {
                addChaser(
                    slot = slot,
                    name = sk.name.ifBlank { "Perseguição" },
                    reqRaw = sk.chaseTriggers,
                    causesRaw = sk.causesChaseStates,
                    applied = sk.appliedEffects,
                    desc = sk.descPlain,
                    animKey = sk.animKey,
                    iconFile = sk.iconFile,
                )
            }
        }
        for (p in passives) {
            if (p.chaseTriggers.isNotEmpty()) {
                addChaser(
                    slot = "passive",
                    name = p.name.ifBlank { "Perseguição" },
                    reqRaw = p.chaseTriggers,
                    causesRaw = p.causesChaseStates,
                    applied = p.appliedEffects,
                    desc = p.descPlain,
                    animKey = p.animKey,
                    iconFile = p.iconFile,
                )
            }
        }

        val skillDisplayList = mutableListOf<SkillDisplayItem>()
        for (sk in skillsMap.values) {
            if (sk.name.isBlank()) continue
            skillDisplayList.add(
                SkillDisplayItem(
                    slotLabel = sk.slotLabel ?: "Habilidade",
                    name = sk.name,
                    desc = sk.descShort ?: sk.descPlain,
                )
            )
        }
        if (skillDisplayList.isEmpty()) {
            skillDisplayList.add(SkillDisplayItem(attackSpec.slotLabel, attackSpec.name, attackSpec.description))
            skillDisplayList.add(SkillDisplayItem(ultSpec.slotLabel, ultSpec.name, ultSpec.description))
        }

        val chaseDisplayList = chasers.map { c ->
            ChaseDisplayItem(
                name = c.name,
                requiresLabels = c.requiresStates.mapNotNull { CHASE_STATE_LABELS[it] },
                causesLabel = CHASE_STATE_LABELS[c.causesState] ?: "Queda",
                effects = c.statusEffects.map { it.label },
            )
        }

        val hasDistinctSkill = distinctSkillSlug != null || (rawSkill != null && rawAttack != null && rawSkill.name != rawAttack.name)

        return DynamicCombatKit(
            nature = nature,
            natureLabel = natureLabel,
            role = roleCode,
            roleLabel = roleLabel,
            displayHp = displayHp,
            displayAtk = displayAtk,
            displayDef = displayDef,
            maxHp = maxHp,
            baseDmg = baseDmg,
            critChance = critChance,
            attack = attackSpec,
            skill = skillSpec,
            ultimate = ultSpec,
            chasers = chasers,
            skillDisplayList = skillDisplayList,
            chaseDisplayList = chaseDisplayList,
            hasDistinctSkill = hasDistinctSkill,
            passiveDisplayList = passives.filter { it.name.isNotBlank() }.map {
                SkillDisplayItem(
                    slotLabel = it.slotLabel ?: "Passiva",
                    name = it.name,
                    desc = it.descShort ?: it.descPlain,
                    iconFile = it.iconFile,
                    devNote = if (BuildConfig.IS_DEV) PassiveRules.devNoteFor(it, passives) else null,
                )
            },
        )
    }
}
