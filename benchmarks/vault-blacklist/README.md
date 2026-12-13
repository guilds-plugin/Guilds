# Vault blacklist lore benchmark

Run the isolated same-process benchmark with:

```sh
./gradlew testJava11 --tests '*VaultBlacklistLoreBenchmark' --no-daemon --console=plain
```

It compares the previous stream/map/collect predicate with the loop now used by
`VaultBlacklistListener`. Each implementation scans 16 lore lines against 12 absent terms.
The benchmark performs five 20,000-operation warmup rounds and records 15 alternating samples
of 20,000 operations, elapsed nanoseconds, and current-thread allocation bytes. It requires a
HotSpot-compatible thread allocation counter.

The raw Java 11 results are in `../results/vault-blacklist-lore-java11.txt`: median cost was
8,659 ns and 11,864 bytes per operation before, versus 7,514 ns and 9,216 bytes after (13.2%
less time and 22.3% fewer allocated bytes). This measures the lore predicate in isolation; it
does not measure event latency or server MSPT.
