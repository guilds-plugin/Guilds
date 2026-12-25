package me.glaremasters.guilds.placeholders

import me.glaremasters.guilds.guild.Guild
import me.glaremasters.guilds.guild.GuildScore
import me.glaremasters.guilds.guild.GuildRankingCache
import org.junit.jupiter.api.Test
import java.util.UUID

/** Run directly with `./gradlew test --tests '*LeaderboardRankingBenchmarkTest'`. */
class LeaderboardRankingBenchmarkTest {
    @Test
    fun baselineRankingCost() {
        for (count in listOf(1_000, 10_000, 50_000)) {
            val guilds = HashMap<UUID, Guild>(count)
            repeat(count) { index ->
                val score = GuildScore().apply {
                    wins = (index * 37) % 10_003
                    loses = (index * 71) % 4_099
                }
                val guild = Guild.builder().id(UUID(index.toLong(), index.toLong() * 17)).name("guild-$index").guildScore(score).build()
                guilds[guild.id] = guild
            }
            val values = guilds.values
            val cache = GuildRankingCache { guilds.values }
            repeat(5) {
                values.sortedBy { it.guildScore.wins }.reversed()
                values.sortedBy { it.guildScore.loses }.reversed()
                values.filter { it.guildScore.wins > 0 && it.guildScore.loses > 0 }
                    .sortedBy { it.guildScore.wins.toDouble() / it.guildScore.loses.toDouble() }.reversed()
            }
            val iterations = if (count >= 50_000) 8 else if (count >= 10_000) 20 else 100
            var checksum = 0
            val start = System.nanoTime()
            repeat(iterations) {
                checksum += values.sortedBy { it.guildScore.wins }.reversed().firstOrNull()?.name?.length ?: 0
                checksum += values.sortedBy { it.guildScore.loses }.reversed().firstOrNull()?.name?.length ?: 0
                checksum += values.filter { it.guildScore.wins > 0 && it.guildScore.loses > 0 }
                    .sortedBy { it.guildScore.wins.toDouble() / it.guildScore.loses.toDouble() }.reversed()
                    .firstOrNull()?.name?.length ?: 0
            }
            val baselineNs = (System.nanoTime() - start) / iterations
            val cachedStart = System.nanoTime()
            repeat(iterations) {
                checksum += cache.topWins().firstOrNull()?.name?.length ?: 0
                checksum += cache.topLosses().firstOrNull()?.name?.length ?: 0
                checksum += cache.topWlr().firstOrNull()?.name?.length ?: 0
            }
            val cachedNs = (System.nanoTime() - cachedStart) / iterations
            println("count=$count boardsPerOp=3 baselineNs/op=$baselineNs cachedNs/op=$cachedNs checksum=$checksum")
        }
    }
}
