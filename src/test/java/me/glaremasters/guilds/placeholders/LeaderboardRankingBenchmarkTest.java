package me.glaremasters.guilds.placeholders;

import me.glaremasters.guilds.guild.Guild;
import me.glaremasters.guilds.guild.GuildRankingCache;
import me.glaremasters.guilds.guild.GuildScore;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Run with {@code ./gradlew test --tests '*LeaderboardRankingBenchmarkTest'}. */
class LeaderboardRankingBenchmarkTest {
    private static volatile int blackhole;

    @Test
    void comparesFreshSortsAndCachedLookupsInAlternatingRounds() {
        for (int count : List.of(1_000, 10_000, 50_000)) {
            Map<UUID, Guild> guilds = new HashMap<>(count);
            for (int index = 0; index < count; index++) {
                GuildScore score = new GuildScore();
                score.setWins((index * 37) % 10_003);
                score.setLoses((index * 71) % 4_099);
                Guild guild = Guild.builder().id(new UUID(index, (long) index * 17)).name("guild-" + index)
                    .guildScore(score).build();
                guilds.put(guild.getId(), guild);
            }

            GuildRankingCache cache = new GuildRankingCache(guilds::values);
            int iterations = count >= 50_000 ? 6 : count >= 10_000 ? 20 : 80;
            for (int warmup = 0; warmup < 3; warmup++) {
                runFresh(guilds.values(), iterations);
                runCached(cache, iterations);
            }

            List<Long> freshRounds = new ArrayList<>();
            List<Long> cachedRounds = new ArrayList<>();
            for (int round = 0; round < 9; round++) {
                if (round % 2 == 0) {
                    freshRounds.add(runFresh(guilds.values(), iterations));
                    cachedRounds.add(runCached(cache, iterations));
                } else {
                    cachedRounds.add(runCached(cache, iterations));
                    freshRounds.add(runFresh(guilds.values(), iterations));
                }
            }
            long freshMedian = median(freshRounds);
            long cachedMedian = median(cachedRounds);
            System.out.printf("count=%d boardsPerOp=3 rounds=9 freshMedianNs/op=%d cachedMedianNs/op=%d speedup=%.2fx%n",
                count, freshMedian, cachedMedian, (double) freshMedian / cachedMedian);
        }
    }

    private static long runFresh(Collection<Guild> values, int iterations) {
        long start = System.nanoTime();
        for (int iteration = 0; iteration < iterations; iteration++) {
            List<Guild> wins = new ArrayList<>(values);
            wins.sort(Comparator.comparingInt(guild -> guild.getGuildScore().getWins()));
            Collections.reverse(wins);
            blackhole += wins.get(0).getName().length();
            List<Guild> losses = new ArrayList<>(values);
            losses.sort(Comparator.comparingInt(guild -> guild.getGuildScore().getLoses()));
            Collections.reverse(losses);
            blackhole += losses.get(0).getName().length();
            List<Guild> eligible = new ArrayList<>();
            for (Guild guild : values) {
                if (guild.getGuildScore().getWins() > 0 && guild.getGuildScore().getLoses() > 0) eligible.add(guild);
            }
            List<Guild> wlr = new ArrayList<>(eligible);
            wlr.sort(Comparator.comparingDouble(guild ->
                (double) guild.getGuildScore().getWins() / guild.getGuildScore().getLoses()));
            Collections.reverse(wlr);
            blackhole += wlr.get(0).getName().length();
        }
        return (System.nanoTime() - start) / iterations;
    }

    private static long runCached(GuildRankingCache cache, int iterations) {
        long start = System.nanoTime();
        for (int iteration = 0; iteration < iterations; iteration++) {
            blackhole += cache.topWins().get(0).getName().length();
            blackhole += cache.topLosses().get(0).getName().length();
            blackhole += cache.topWlr().get(0).getName().length();
        }
        return (System.nanoTime() - start) / iterations;
    }

    private static long median(List<Long> values) {
        Collections.sort(values);
        return values.get(values.size() / 2);
    }
}
