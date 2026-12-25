package me.glaremasters.guilds.guild

import java.util.Collections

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
        val currentGuilds = guilds()
        if (!initialized || !matches(currentGuilds)) {
            val current = currentGuilds.map { guild ->
                Entry(guild, guild.guildScore.wins, guild.guildScore.loses)
            }

            // Keep these expressions aligned with the original PlaceholderAPI expressions. In
            // particular, sortedBy is stable and reversing it reverses equal-score guilds too.
            wins = Collections.unmodifiableList(currentGuilds.sortedBy { it.guildScore.wins }.reversed())
            losses = Collections.unmodifiableList(currentGuilds.sortedBy { it.guildScore.loses }.reversed())
            wlr = Collections.unmodifiableList(
                currentGuilds.filter { it.guildScore.wins > 0 && it.guildScore.loses > 0 }
                    .sortedBy { it.guildScore.wins.toDouble() / it.guildScore.loses.toDouble() }.reversed()
            )
            snapshot = current
            initialized = true
        }
    }

    private fun matches(currentGuilds: Collection<Guild>): Boolean {
        if (currentGuilds.size != snapshot.size) return false
        val iterator = currentGuilds.iterator()
        for (entry in snapshot) {
            if (!iterator.hasNext()) return false
            val guild = iterator.next()
            if (guild !== entry.guild || guild.guildScore.wins != entry.wins || guild.guildScore.loses != entry.losses) {
                return false
            }
        }
        return !iterator.hasNext()
    }
}
