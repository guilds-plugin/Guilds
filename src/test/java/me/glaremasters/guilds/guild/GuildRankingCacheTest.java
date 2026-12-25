package me.glaremasters.guilds.guild;

import ch.jalu.configme.SettingsManager;
import org.junit.jupiter.api.Test;

import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    @Test
    void rebuildRanksFromTheSameCapturedScoresAsItsValidationSnapshot() {
        Guild first = guild(1, 1, 1);
        Guild second = guild(2, 2, 1);
        AtomicInteger iterations = new AtomicInteger();
        AbstractCollection<Guild> values = new AbstractCollection<>() {
            @Override
            public Iterator<Guild> iterator() {
                int iteration = iterations.incrementAndGet();
                Iterator<Guild> delegate = List.of(first, second).iterator();
                return new Iterator<>() {
                    @Override
                    public boolean hasNext() {
                        return delegate.hasNext();
                    }

                    @Override
                    public Guild next() {
                        Guild guild = delegate.next();
                        if (iteration == 3) first.getGuildScore().setWins(10);
                        return guild;
                    }
                };
            }

            @Override
            public int size() {
                return 2;
            }
        };
        GuildRankingCache cache = new GuildRankingCache(() -> values);

        assertEquals(second, cache.topWlr().get(0));
        assertEquals(first, cache.topWlr().get(0));
    }

    @Test
    void concurrentScoreWritesDoNotLeaveRankingsStaleAfterWritesStop() throws InterruptedException {
        Guild first = guild(1, 1, 1);
        Guild second = guild(2, 2, 1);
        List<Guild> guilds = new ArrayList<>(List.of(first, second));
        GuildRankingCache cache = new GuildRankingCache(() -> guilds);
        AtomicBoolean start = new AtomicBoolean();
        Thread updater = new Thread(() -> {
            while (!start.get()) Thread.yield();
            for (int wins = 3; wins < 20_000; wins++) first.getGuildScore().setWins(wins);
        });

        updater.start();
        start.set(true);
        for (int lookup = 0; lookup < 1_000; lookup++) assertEquals(2, cache.topWins().size());
        updater.join();

        List<Guild> expected = new ArrayList<>(guilds);
        expected.sort(Comparator.comparingInt(guild -> guild.getGuildScore().getWins()));
        Collections.reverse(expected);
        assertEquals(expected, cache.topWins());
    }

    @Test
    void handlerSerializesRankingReadsWithDirectGuildMapPutAndRemove() throws InterruptedException {
        GuildHandler handler = new GuildHandler((SettingsManager) null);
        Guild first = guild(1, 1, 1);
        Guild second = guild(2, 2, 1);
        handler.getGuilds().put(first.getId(), first);
        Thread writer = new Thread(() -> {
            for (int iteration = 0; iteration < 2_000; iteration++) {
                handler.getGuilds().put(second.getId(), second);
                handler.getGuilds().remove(second.getId());
            }
        });

        writer.start();
        for (int lookup = 0; lookup < 500; lookup++) {
            assertTrue(handler.getTopWins().contains(first));
        }
        writer.join();
        assertEquals(List.of(first), handler.getTopWins());
    }

    @Test
    void handlerGuildSnapshotSupportsAllyCleanupAfterMapChanges() {
        GuildHandler handler = new GuildHandler((SettingsManager) null);
        Guild deleted = guild(9, 1, 1);
        Guild ally = guild(1, 1, 1);
        ally.setAllies(new ArrayList<>(List.of(deleted.getId())));
        ally.setPendingAllies(new ArrayList<>(List.of(deleted.getId())));
        handler.getGuilds().put(ally.getId(), ally);

        List<Guild> snapshot = handler.snapshotGuilds();
        handler.getGuilds().remove(ally.getId());
        assertEquals(List.of(ally), snapshot);

        handler.getGuilds().put(ally.getId(), ally);
        handler.removeAlliesOnDelete(deleted);
        assertEquals(List.of(), ally.getAllies());
        assertEquals(List.of(), ally.getPendingAllies());
    }

    private static Guild guild(long id, int wins, int losses) {
        GuildScore score = new GuildScore();
        score.setWins(wins);
        score.setLoses(losses);
        return Guild.builder().id(new UUID(id, id)).name("guild-" + id).guildScore(score).build();
    }
}
