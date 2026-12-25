package me.glaremasters.guilds.guild

import java.util.Collections
import java.util.ConcurrentModificationException

/** Caches the three PlaceholderAPI boards while detecting every observable ranking input. */
class GuildRankingCache(private val guilds: () -> Collection<Guild>) {
    private data class Entry(val guild: Guild, val wins: Int, val losses: Int)

    private var snapshot: List<Entry> = emptyList()
    private var wins: List<Guild> = emptyList()
    private var losses: List<Guild> = emptyList()
    private var wlr: List<Guild> = emptyList()
    private var initialized = false

    @Synchronized
    fun topWins(): List<Guild> {
        refreshIfNeeded()
        return wins
    }

    @Synchronized
    fun topLosses(): List<Guild> {
        refreshIfNeeded()
        return losses
    }

    @Synchronized
    fun topWlr(): List<Guild> {
        refreshIfNeeded()
        return wlr
    }

    private fun refreshIfNeeded() {
        if (initialized && !needsRebuild()) return
        rebuild()
    }

    private fun needsRebuild(): Boolean = try {
        !matches(guilds(), snapshot)
    } catch (_: ConcurrentModificationException) {
        true
    }

    private fun rebuild() {
        var rebuildRetries = 0
        while (true) {
            val currentGuilds = guilds()
            try {
                if (initialized && matches(currentGuilds, snapshot)) return

                val current = currentGuilds.map { guild ->
                    val score = guild.guildScore
                    Entry(guild, score.wins, score.loses)
                }

                // Sort the captured values so all three boards describe the same score snapshot.
                // sortedBy is stable and reversing it reverses equal-score guilds too.
                val currentWins = Collections.unmodifiableList(current.sortedBy { it.wins }.reversed().map { it.guild })
                val currentLosses = Collections.unmodifiableList(current.sortedBy { it.losses }.reversed().map { it.guild })
                val currentWlr = Collections.unmodifiableList(
                    current.filter { it.wins > 0 && it.losses > 0 }
                        .sortedBy { it.wins.toDouble() / it.losses.toDouble() }.reversed().map { it.guild }
                )

                // Direct score setters do not take the cache lock. Retry when one overlaps the
                // rebuild, and publish only after the copied membership and scores still match.
                if (!matches(currentGuilds, current)) {
                    rebuildRetries++
                    if (rebuildRetries < 3) continue
                }

                wins = currentWins
                losses = currentLosses
                wlr = currentWlr
                snapshot = current
                initialized = true
                return
            } catch (exception: ConcurrentModificationException) {
                rebuildRetries++
                // A caller may mutate an exposed map view without taking its monitor. Keep the
                // last complete result instead of passing a fail-fast exception to PlaceholderAPI.
                if (rebuildRetries >= 3) return
            }
        }
    }

    private fun matches(currentGuilds: Collection<Guild>, expected: List<Entry>): Boolean {
        if (currentGuilds.size != expected.size) return false
        val iterator = currentGuilds.iterator()
        for (entry in expected) {
            if (!iterator.hasNext()) return false
            val guild = iterator.next()
            if (guild !== entry.guild || guild.guildScore.wins != entry.wins || guild.guildScore.loses != entry.losses) {
                return false
            }
        }
        return !iterator.hasNext()
    }
}
