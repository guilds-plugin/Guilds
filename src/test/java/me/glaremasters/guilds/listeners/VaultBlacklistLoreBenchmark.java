package me.glaremasters.guilds.listeners;

import co.aikar.commands.ACFBukkitUtil;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A repeatable, same-JVM benchmark of the prior stream implementation and the current loop.
 * Run with {@code ./gradlew testJava11 --tests '*VaultBlacklistLoreBenchmark'}.
 */
class VaultBlacklistLoreBenchmark {

    private static final int WARMUP_ITERATIONS = 20_000;
    private static final int MEASURE_ITERATIONS = 20_000;
    private static final int SAMPLES = 15;
    private static volatile int blackhole;

    private final List<String> lore = Arrays.asList(
            "&7A durable item with a long description", "&bGuild vault storage item",
            "&7This lore line has no blocked phrase", "&eAnother description line",
            "&7A durable item with a long description", "&bGuild vault storage item",
            "&7This lore line has no blocked phrase", "&eAnother description line",
            "&7A durable item with a long description", "&bGuild vault storage item",
            "&7This lore line has no blocked phrase", "&eAnother description line",
            "&7A durable item with a long description", "&bGuild vault storage item",
            "&7This lore line has no blocked phrase", "&eAnother description line");
    private final List<String> blacklist = Arrays.asList(
            "banned-one", "banned-two", "banned-three", "banned-four", "banned-five", "banned-six",
            "banned-seven", "banned-eight", "banned-nine", "banned-ten", "banned-eleven", "banned-twelve");

    @Test
    void reportsLegacyAndCurrentLoreCheckCost() {
        assertEquals(legacyContainsBlacklistedLore(lore, blacklist),
                VaultBlacklistListener.containsBlacklistedLore(lore, blacklist));

        final com.sun.management.ThreadMXBean allocationBean = allocationBean();
        for (int i = 0; i < 5; i++) {
            run(false, WARMUP_ITERATIONS);
            run(true, WARMUP_ITERATIONS);
        }

        final long[] legacyNanos = new long[SAMPLES];
        final long[] currentNanos = new long[SAMPLES];
        final long[] legacyBytes = new long[SAMPLES];
        final long[] currentBytes = new long[SAMPLES];
        for (int sample = 0; sample < SAMPLES; sample++) {
            if ((sample & 1) == 0) {
                legacyNanos[sample] = time(false, allocationBean, legacyBytes, sample);
                currentNanos[sample] = time(true, allocationBean, currentBytes, sample);
            } else {
                currentNanos[sample] = time(true, allocationBean, currentBytes, sample);
                legacyNanos[sample] = time(false, allocationBean, legacyBytes, sample);
            }
        }

        System.out.printf("java.version=%s,vm=%s,os=%s/%s%n",
                System.getProperty("java.version"), System.getProperty("java.vm.name"),
                System.getProperty("os.name"), System.getProperty("os.arch"));
        System.out.println("sample,legacy-elapsed-ns,legacy-allocated-bytes,current-elapsed-ns,current-allocated-bytes");
        for (int sample = 0; sample < SAMPLES; sample++) {
            System.out.printf("%d,%d,%d,%d,%d%n", sample + 1, legacyNanos[sample], legacyBytes[sample],
                    currentNanos[sample], currentBytes[sample]);
        }

        final long legacyMedian = median(legacyNanos);
        final long currentMedian = median(currentNanos);
        final long legacyAllocationMedian = median(legacyBytes);
        final long currentAllocationMedian = median(currentBytes);
        System.out.printf(
                "vault-lore benchmark,iterations=%d,samples=%d,lore-lines=%d,blacklist-terms=%d,"
                        + "legacy-ns/op=%d,current-ns/op=%d,legacy-bytes/op=%d,current-bytes/op=%d%n",
                MEASURE_ITERATIONS, SAMPLES, lore.size(), blacklist.size(),
                legacyMedian / MEASURE_ITERATIONS, currentMedian / MEASURE_ITERATIONS,
                legacyAllocationMedian / MEASURE_ITERATIONS, currentAllocationMedian / MEASURE_ITERATIONS);

        assertTrue(blackhole >= 0);
    }

    private long time(final boolean current, final com.sun.management.ThreadMXBean bean,
                      final long[] bytes, final int sample) {
        final long threadId = Thread.currentThread().getId();
        final long allocatedBefore = bean.getThreadAllocatedBytes(threadId);
        final long started = System.nanoTime();
        blackhole += run(current, MEASURE_ITERATIONS);
        final long elapsed = System.nanoTime() - started;
        bytes[sample] = bean.getThreadAllocatedBytes(threadId) - allocatedBefore;
        return elapsed;
    }

    private int run(final boolean current, final int iterations) {
        int matches = 0;
        for (int i = 0; i < iterations; i++) {
            if (current
                    ? VaultBlacklistListener.containsBlacklistedLore(lore, blacklist)
                    : legacyContainsBlacklistedLore(lore, blacklist)) {
                matches++;
            }
        }
        return matches;
    }

    private static boolean legacyContainsBlacklistedLore(final List<String> lines, final List<String> checks) {
        final List<String> cleaned = lines.stream().map(ACFBukkitUtil::removeColors).collect(Collectors.toList());
        for (String check : checks) {
            if (!check.equalsIgnoreCase("") && cleaned.stream().anyMatch(line -> line.contains(check))) {
                return true;
            }
        }
        return false;
    }

    private static com.sun.management.ThreadMXBean allocationBean() {
        final java.lang.management.ThreadMXBean bean = ManagementFactory.getThreadMXBean();
        assertTrue(bean instanceof com.sun.management.ThreadMXBean,
                "This benchmark requires HotSpot thread allocation counters");
        final com.sun.management.ThreadMXBean allocationBean = (com.sun.management.ThreadMXBean) bean;
        assertTrue(allocationBean.isThreadAllocatedMemorySupported());
        allocationBean.setThreadAllocatedMemoryEnabled(true);
        return allocationBean;
    }

    private static long median(final long[] values) {
        final long[] sorted = values.clone();
        Arrays.sort(sorted);
        return sorted[sorted.length / 2];
    }
}
