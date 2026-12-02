package com.example.engine.rules

import com.example.model.NatureKey
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Simulador de duelos para conferir o equilíbrio da tabela.
 *
 * Usa as mesmas regras do jogo (CombatRules) e os valores da tabela: vida, dano, formato do
 * tiro, custo e multiplicadores das técnicas e ganho de chakra. A mira é representada por
 * chances iguais para todos (acertar o corpo, acertar a parte de cima = crítico), sem física:
 * o simulador mede se os NÚMEROS de um ninja o deixam forte ou fraco demais. Vento, terreno e
 * física são avaliados jogando no app DEV. Dos elementos entram a vantagem (±dano) e o chão
 * em chamas do Fogo (com uma chance de o alvo ficar nele); quique, velocidade e vento são física. Em duelo 1 contra 1 não há segundo inimigo para o
 * tiro que atravessa ou para a área; o efeito da área aparece nos tiros que caem perto.
 *
 * Por enquanto ele não considera combos de perseguição nem efeitos (chamas, veneno...),
 * porque esses ainda não estão na tabela; eles entram aqui quando entrarem nela.
 */
class BattleSimulator(
    private val table: BalanceTable,
    private val settings: Settings = Settings(),
) {
    data class Settings(
        /** Chance de um tiro acertar o corpo do alvo. */
        val hitChance: Float = 0.55f,
        /** Entre os acertos, quantos pegam a parte de cima do corpo (crítico). */
        val headHitShare: Float = CombatRules.HEAD_ZONE,
        /** Entre os tiros que erram, quantos ainda pegam o alvo na explosão. */
        val splashChance: Float = 0.3f,
        /** O mesmo, para o ataque normal de área (explosão maior). */
        val areaSplashChance: Float = 0.5f,
        /** Chance de o alvo ainda estar no chão em chamas no começo do turno dele. */
        val fireStayChance: Float = 0.5f,
        /**
         * Turnos depois do começo da lava até ela alcançar o chão mais baixo do mapa (em média
         * ~210 px abaixo do topo do terreno). Daí em diante, cada ninja começa o turno nela com
         * [lavaTouchChance] (pode ter subido num morro).
         */
        val lavaReachTurns: Int = 7,
        val lavaTouchChance: Float = 0.5f,
        /** Chance de usar a habilidade quando há chakra (igual à do computador do jogo). */
        val skillUseChance: Float = 0.45f,
        val maxRounds: Int = 50,
        /** Duelos por par de ninjas (metade com cada um começando). */
        val duelsPerPair: Int = 400,
        val seed: Int = 20261202,
    )

    data class Fighter(
        val id: String,
        val name: String,
        val maxHp: Int,
        val baseDmg: Int,
        val attackShape: ShotShape = ShotShape.SINGLE,
        val nature: NatureKey? = null,
    )

    data class NinjaResult(
        val fighter: Fighter,
        val wins: Int,
        val losses: Int,
        val draws: Int,
        val avgTurnsToWin: Float,
    ) {
        val duels: Int get() = wins + losses + draws
        val winRate: Float get() = if (duels == 0) 0f else (wins + draws * 0.5f) / duels
    }

    data class Report(val results: List<NinjaResult>, val settings: Settings) {
        /** Ninjas que vencem demais ou de menos (fora de 40% a 60%). */
        val outliers: List<NinjaResult> get() = results.filter { it.winRate > 0.6f || it.winRate < 0.4f }
    }

    private val rules = CombatRules(table.rules)

    /** Ninjas da tabela. Linhas sem vida ou dano usam os valores médios do cálculo automático. */
    fun fightersFromTable(): List<Fighter> = table.ninjas.values.map {
        Fighter(
            id = it.id,
            name = it.name ?: it.id,
            maxHp = it.maxHp ?: DEFAULT_HP,
            baseDmg = it.baseDmg ?: DEFAULT_DMG,
            attackShape = it.shapes.attack,
            nature = BalanceApplier.natureOf(it.nature),
        )
    }

    fun run(fighters: List<Fighter> = fightersFromTable()): Report {
        val random = Random(settings.seed)
        val wins = IntArray(fighters.size)
        val losses = IntArray(fighters.size)
        val draws = IntArray(fighters.size)
        val turnsToWin = LongArray(fighters.size)
        for (a in fighters.indices) for (b in fighters.indices) {
            if (a >= b) continue
            repeat(settings.duelsPerPair) { n ->
                val aStarts = n % 2 == 0
                val (winner, turns) = duel(fighters[a], fighters[b], aStarts, random)
                when (winner) {
                    0 -> { wins[a]++; losses[b]++; turnsToWin[a] += turns.toLong() }
                    1 -> { wins[b]++; losses[a]++; turnsToWin[b] += turns.toLong() }
                    else -> { draws[a]++; draws[b]++ }
                }
            }
        }
        val results = fighters.indices.map { i ->
            NinjaResult(
                fighter = fighters[i],
                wins = wins[i],
                losses = losses[i],
                draws = draws[i],
                avgTurnsToWin = if (wins[i] == 0) 0f else turnsToWin[i].toFloat() / wins[i],
            )
        }.sortedByDescending { it.winRate }
        return Report(results, settings)
    }

    private class State(val f: Fighter) {
        var hp = f.maxHp.toFloat()
        var chakra = 0f
        /** Turnos que ainda pode começar no chão em chamas. */
        var fireTurns = 0
    }

    private fun advantage(att: Fighter, def: Fighter): Float {
        val a = att.nature ?: return 1f
        val d = def.nature ?: return 1f
        return ElementEffects.advantage(a, d, table.rules.elements)
    }

    private fun ignite(att: Fighter, foe: State) {
        if (att.nature == NatureKey.FIRE) foe.fireTurns = table.rules.elements.fireTurns
    }

    /** Devolve o vencedor (0 = a, 1 = b, -1 = empate) e quantos turnos do vencedor foram jogados. */
    fun duel(a: Fighter, b: Fighter, aStarts: Boolean, random: Random): Pair<Int, Int> {
        val players = arrayOf(State(a), State(b))
        var turn = if (aStarts) 0 else 1
        val ownTurns = IntArray(2)
        // No jogo, a "rodada" conta cada turno (o de qualquer ninja), até o limite da partida.
        for (step in 0 until settings.maxRounds) {
            val me = players[turn]
            val foe = players[1 - turn]
            ownTurns[turn]++
            if (me.fireTurns > 0) {
                me.fireTurns--
                if (random.nextFloat() < settings.fireStayChance) me.hp -= table.rules.elements.fireDamage
                if (me.hp <= 0f) return (1 - turn) to ownTurns[1 - turn]
            }
            val round = step + 1
            if (round >= table.rules.lavaStartRound + settings.lavaReachTurns &&
                random.nextFloat() < settings.lavaTouchChance
            ) {
                me.hp -= table.rules.lavaDamage
                if (me.hp <= 0f) return (1 - turn) to ownTurns[1 - turn]
            }
            me.chakra = rules.chakraAtTurnStart(me.chakra, sealed = false)
            val adv = advantage(me.f, foe.f)

            val choice = when {
                me.chakra >= CombatRules.CHAKRA_MAX -> Choice.ULTIMATE
                me.chakra >= table.rules.skillCost && random.nextFloat() < settings.skillUseChance -> Choice.SKILL
                else -> Choice.ATTACK
            }
            if (random.nextFloat() < settings.hitChance) {
                val crit = random.nextFloat() < settings.headHitShare
                val mult = when (choice) {
                    Choice.ULTIMATE -> table.rules.ultimateMultiplier
                    Choice.SKILL -> table.rules.skillMultiplier
                    Choice.ATTACK -> 1f
                }
                foe.hp -= rules.strikeDamage(me.f.baseDmg, mult, crit, adv)
                ignite(me.f, foe)
                me.chakra = when (choice) {
                    Choice.ULTIMATE -> 0f
                    Choice.SKILL -> rules.chakraAfterSkill(me.chakra, table.rules.skillCost)
                    Choice.ATTACK -> rules.chakraAfterAttackHit(me.chakra, sealed = false)
                }
            } else {
                // Errar não gasta chakra (a técnica só é usada quando acerta), como no jogo.
                val splash = if (me.f.attackShape == ShotShape.AREA) settings.areaSplashChance else settings.splashChance
                if (random.nextFloat() < splash) {
                    foe.hp -= rules.splashDamage(me.f.baseDmg, adv)
                    ignite(me.f, foe)
                }
                me.chakra = rules.chakraAfterMiss(me.chakra, sealed = false)
            }
            if (foe.hp <= 0f) return turn to ownTurns[turn]
            turn = 1 - turn
        }
        // Fim das rodadas: vence quem tem mais vida proporcional, como no jogo.
        val ra = players[0].hp / a.maxHp
        val rb = players[1].hp / b.maxHp
        return when {
            ra > rb -> 0 to ownTurns[0]
            rb > ra -> 1 to ownTurns[1]
            else -> -1 to 0
        }
    }

    private enum class Choice { ATTACK, SKILL, ULTIMATE }

    companion object {
        const val DEFAULT_HP = 100
        const val DEFAULT_DMG = 24

        /** Relatório em Markdown para o resumo do GitHub. */
        fun toMarkdown(report: Report): String = buildString {
            val s = report.settings
            appendLine("## Simulador de partidas")
            appendLine()
            appendLine(
                "Duelos 1 contra 1 com as regras e a tabela de equilíbrio. Acerto ${pct(s.hitChance)} " +
                    "para todos, ${pct(s.headHitShare)} dos acertos na parte de cima (crítico), sem física; " +
                    "${s.duelsPerPair} duelos por par. Faixa saudável: 40% a 60% de vitórias."
            )
            appendLine()
            val out = report.outliers
            if (out.isEmpty()) {
                appendLine("**Nenhum ninja fora da faixa.**")
            } else {
                appendLine("**Atenção:** ${out.joinToString { "${it.fighter.name} (${pct(it.winRate)})" }}.")
            }
            appendLine()
            appendLine("| Ninja | Vitórias | Vida | Dano | Tiro do ataque | Turnos até vencer |")
            appendLine("|---|---:|---:|---:|---:|---:|")
            for (r in report.results) {
                val flag = when {
                    r.winRate > 0.6f -> " ⬆"
                    r.winRate < 0.4f -> " ⬇"
                    else -> ""
                }
                appendLine(
                    "| ${r.fighter.name}$flag | ${pct(r.winRate)} | ${r.fighter.maxHp} | ${r.fighter.baseDmg} | " +
                        "${r.fighter.attackShape.label} | ${"%.1f".format(r.avgTurnsToWin)} |"
                )
            }
        }

        private fun pct(v: Float): String = "${(v * 100).roundToInt()}%"
    }
}
