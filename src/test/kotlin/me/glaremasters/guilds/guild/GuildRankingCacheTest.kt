package me.glaremasters.guilds.guild

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.UUID

class GuildRankingCacheTest {
    @Test
    fun preservesStableSortThenReverseTieOrderAndWlrEligibility() {
        val first = guild(1, 5, 5)
        val second = guild(2, 5, 5)
        val ineligible = guild(3, 0, 1)
        val map = linkedMapOf(first.id to first, second.id to second, ineligible.id to ineligible)
        val cache = GuildRankingCache { map.values }

        assertEquals(listOf(second, first, ineligible), cache.topWins())
        assertEquals(listOf(second, first, ineligible), cache.topLosses())
        assertEquals(listOf(second, first), cache.topWlr())
    }

    @Test
    fun detectsDirectScoreSettersScoreReplacementAndGuildMapChanges() {
        val first = guild(1, 1, 1)
        val second = guild(2, 2, 1)
        val map = hashMapOf(first.id to first, second.id to second)
        val cache = GuildRankingCache { map.values }
        assertEquals(listOf(second, first), cache.topWins())

        first.guildScore.wins = 8
        assertEquals(listOf(first, second), cache.topWins())
        first.guildScore = GuildScore().apply { wins = 0; loses = 9 }
        assertEquals(listOf(first, second), cache.topLosses())

        val added = guild(3, 99, 2)
        map[added.id] = added
        assertEquals(added, cache.topWins().first())
        map.remove(added.id)
        assertEquals(listOf(first, second), cache.topLosses())
    }

    private fun guild(id: Long, wins: Int, losses: Int): Guild = Guild.builder()
        .id(UUID(id, id))
        .name("guild-$id")
        .guildScore(GuildScore().apply { this.wins = wins; this.loses = losses })
        .build()
}
