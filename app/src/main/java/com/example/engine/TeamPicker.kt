package com.example.engine

import com.example.model.NinjaRosterEntry
import kotlin.math.ceil
import kotlin.math.max
import kotlin.random.Random

object TeamPicker {
    const val TEAM_SIZE = 3

    fun maxCopiesPerTeam(rosterSize: Int, teamSize: Int = TEAM_SIZE): Int {
        return max(1, ceil(teamSize.toDouble() / max(1, rosterSize)).toInt())
    }

    fun scoreTeamSynergy(team: List<NinjaRosterEntry>): Int {
        var score = 0
        team.forEachIndexed { i, source ->
            val kit = source.combat
            val caused = buildList {
                add(kit.attack.causesState)
                add(kit.skill.causesState)
                add(kit.ultimate.causesState)
                kit.chasers.forEach { add(it.causesState) }
            }
            team.forEachIndexed { j, follower ->
                for (chaser in follower.combat.chasers) {
                    if (chaser.requiresStates.any { it in caused }) {
                        score += if (i == j) 1 else 2
                    }
                }
            }
        }
        return score
    }

    fun pickAiTeam(roster: List<NinjaRosterEntry>, teamSize: Int = TEAM_SIZE): List<NinjaRosterEntry> {
        if (roster.isEmpty()) return emptyList()
        val maxCopies = maxCopiesPerTeam(roster.size, teamSize)
        var best = emptyList<NinjaRosterEntry>()
        var bestScore = Double.NEGATIVE_INFINITY
        val current = mutableListOf<NinjaRosterEntry>()

        fun build(start: Int) {
            if (current.size == teamSize) {
                val roles = current.map { it.combat.role }.toSet().size
                val natures = current.map { it.combat.nature }.toSet().size
                val score = scoreTeamSynergy(current) + roles * 1.5 + natures + Random.nextDouble() * 8.0
                if (score > bestScore) {
                    bestScore = score
                    best = current.toList()
                }
                return
            }
            for (i in start until roster.size) {
                val candidate = roster[i]
                if (current.count { it.id == candidate.id } >= maxCopies) continue
                current.add(candidate)
                build(i)
                current.removeAt(current.lastIndex)
            }
        }

        build(0)
        return best.shuffled()
    }
}
