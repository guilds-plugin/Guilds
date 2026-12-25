package me.glaremasters.guilds.guild;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GuildRankingCacheTest {

    @Test
    void preservesStableSortThenReverseTieOrderAndWlrEligibility() {
        Guild first = guild(1, 5, 5);
        Guild second = guild(2, 5, 5);
        Guild ineligible = guild(3, 0, 1);
        Guild withoutLosses = guild(4, 4, 0);
        Map<UUID, Guild> guilds = new LinkedHashMap<>();
        guilds.put(first.getId(), first);
        guilds.put(second.getId(), second);
        guilds.put(ineligible.getId(), ineligible);
        guilds.put(withoutLosses.getId(), withoutLosses);
        GuildRankingCache cache = new GuildRankingCache(() -> guilds.values());

        assertEquals(List.of(second, first, withoutLosses, ineligible), cache.topWins());
        assertEquals(List.of(second, first, ineligible, withoutLosses), cache.topLosses());
        assertEquals(List.of(second, first), cache.topWlr());
    }

    @Test
    void detectsDirectScoreSettersScoreReplacementAndGuildMapChanges() {
        Guild first = guild(1, 1, 1);
        Guild second = guild(2, 2, 1);
        Map<UUID, Guild> guilds = new LinkedHashMap<>();
        guilds.put(first.getId(), first);
        guilds.put(second.getId(), second);
        GuildRankingCache cache = new GuildRankingCache(() -> guilds.values());
        assertEquals(List.of(second, first), cache.topWins());

        first.getGuildScore().setWins(8);
        assertEquals(List.of(first, second), cache.topWins());
        first.getGuildScore().addWin();
        assertEquals(List.of(first, second), cache.topWins());
        first.getGuildScore().addLoss();
        assertEquals(List.of(first, second), cache.topLosses());
        first.setGuildScore(new GuildScore());
        first.getGuildScore().setLoses(9);
        assertEquals(List.of(first, second), cache.topLosses());
        first.getGuildScore().reset();
        assertEquals(List.of(second, first), cache.topLosses());

        Guild added = guild(3, 99, 2);
        guilds.put(added.getId(), added);
        assertEquals(added, cache.topWins().get(0));
        guilds.remove(added.getId());
        assertEquals(List.of(second, first), cache.topLosses());
    }

    @Test
    void returnedRankingsCannotBeMutatedByCallers() {
        Guild first = guild(1, 1, 1);
        GuildRankingCache cache = new GuildRankingCache(() -> List.of(first));

        assertThrows(UnsupportedOperationException.class, () -> cache.topWins().clear());
        assertEquals(List.of(first), cache.topWins());
    }

    private static Guild guild(long id, int wins, int losses) {
        GuildScore score = new GuildScore();
        score.setWins(wins);
        score.setLoses(losses);
        return Guild.builder().id(new UUID(id, id)).name("guild-" + id).guildScore(score).build();
    }
}
