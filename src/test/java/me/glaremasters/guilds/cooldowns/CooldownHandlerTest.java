package me.glaremasters.guilds.cooldowns;

import co.aikar.commands.lib.expiringmap.ExpirationPolicy;
import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.database.DatabaseAdapter;
import me.glaremasters.guilds.database.cooldowns.CooldownAdapter;
import org.bukkit.OfflinePlayer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers cooldown reads and writes against missing, expired and duplicated entries.
 *
 * <p>Entries are inserted directly into the handler's map with a controlled expiry field, so
 * the persisted format (epoch-millis expiry) is exercised exactly as loaded from storage,
 * without needing a running server or a clock abstraction.
 */
class CooldownHandlerTest {

    private CooldownHandler handler;
    private UUID owner;

    @BeforeEach
    void setUp() {
        handler = new CooldownHandler(null);
        owner = UUID.randomUUID();
    }

    private void put(Cooldown.Type type, UUID ownerId, long expiry) {
        final Cooldown cooldown = new Cooldown(UUID.randomUUID(), type, ownerId, expiry);
        handler.getCooldowns().put(cooldown.getCooldownId(), cooldown, ExpirationPolicy.CREATED, 3600, TimeUnit.SECONDS);
    }

    @Test
    @DisplayName("a missing cooldown has no remaining time instead of throwing")
    void missingCooldownHasZeroRemaining() {
        assertEquals(0, handler.getRemaining(Cooldown.Type.Join, owner));
        assertFalse(handler.hasCooldown(Cooldown.Type.Join, owner));
        assertFalse(handler.hasCooldown("join", owner));
    }

    @Test
    @DisplayName("an expired cooldown is neither active nor negative")
    void expiredCooldownHasZeroRemaining() {
        put(Cooldown.Type.Join, owner, System.currentTimeMillis() - 60_000);

        assertFalse(handler.hasCooldown(Cooldown.Type.Join, owner));
        assertEquals(0, handler.getRemaining(Cooldown.Type.Join, owner));
    }

    @Test
    @DisplayName("the latest expiry wins when duplicate entries exist")
    void latestExpiryWinsAmongDuplicates() {
        put(Cooldown.Type.Join, owner, System.currentTimeMillis() - 60_000);
        put(Cooldown.Type.Join, owner, System.currentTimeMillis() + 120_000);

        assertTrue(handler.hasCooldown(Cooldown.Type.Join, owner), "a still-valid duplicate must not be bypassed");
        final int remaining = handler.getRemaining(Cooldown.Type.Join, owner);
        assertTrue(remaining >= 118 && remaining <= 121, "remaining was " + remaining);
    }

    @Test
    @DisplayName("a far-future expiry saturates instead of overflowing the remaining time")
    void farFutureExpirySaturates() {
        put(Cooldown.Type.Join, owner, 4_000_000_000_000L);

        assertEquals(Integer.MAX_VALUE, handler.getRemaining(Cooldown.Type.Join, owner));
    }

    @Test
    @DisplayName("an absurd duration saturates instead of wrapping into the past")
    void absurdDurationSaturates() {
        handler.addCooldown(Cooldown.Type.Join, owner, Integer.MAX_VALUE, TimeUnit.DAYS);

        final Cooldown cooldown = handler.getCooldown(Cooldown.Type.Join, owner);
        assertNotNull(cooldown);
        assertTrue(cooldown.getCooldownExpiry() > System.currentTimeMillis());
    }

    private static CooldownAdapter adapterFor(Guilds guilds) {
        final DatabaseAdapter database = Mockito.mock(DatabaseAdapter.class);
        final CooldownAdapter adapter = Mockito.mock(CooldownAdapter.class);
        Mockito.when(guilds.getDatabase()).thenReturn(database);
        Mockito.when(database.getCooldownAdapter()).thenReturn(adapter);
        return adapter;
    }

    @Test
    @DisplayName("loading skips null expiries untouched, deletes only lone expired records, and keeps valid duplicates")
    void loadHandlesNullExpiredAndDuplicateRecords() throws Exception {
        final Guilds guilds = Mockito.mock(Guilds.class);
        final CooldownAdapter adapter = adapterFor(guilds);
        final CooldownHandler loading = new CooldownHandler(guilds);

        final long now = System.currentTimeMillis();
        final UUID o1 = UUID.randomUUID();
        final UUID o2 = UUID.randomUUID();
        final UUID o3 = UUID.randomUUID();
        final UUID o4 = UUID.randomUUID();
        final Cooldown nullExpiry = new Cooldown(UUID.randomUUID(), Cooldown.Type.Join, o1, null);
        final Cooldown expiredAlone = new Cooldown(UUID.randomUUID(), Cooldown.Type.Request, o2, now - 60_000);
        final Cooldown valid120 = new Cooldown(UUID.randomUUID(), Cooldown.Type.Join, o3, now + 120_000);
        final Cooldown valid300 = new Cooldown(UUID.randomUUID(), Cooldown.Type.Join, o3, now + 300_000);
        final Cooldown expiredSibling = new Cooldown(UUID.randomUUID(), Cooldown.Type.Home, o4, now - 10_000);
        final Cooldown validSibling = new Cooldown(UUID.randomUUID(), Cooldown.Type.Home, o4, now + 120_000);
        Mockito.when(adapter.getAllCooldowns()).thenReturn(List.of(nullExpiry, expiredAlone, valid120, valid300, expiredSibling, validSibling));

        assertDoesNotThrow(loading::loadCooldowns);

        Mockito.verify(adapter, Mockito.times(1)).deleteCooldown(expiredAlone);
        Mockito.verify(adapter, Mockito.never()).deleteCooldown(nullExpiry);
        Mockito.verify(adapter, Mockito.never()).deleteCooldown(valid120);
        Mockito.verify(adapter, Mockito.never()).deleteCooldown(valid300);
        Mockito.verify(adapter, Mockito.never()).deleteCooldown(expiredSibling);
        Mockito.verify(adapter, Mockito.never()).deleteCooldown(validSibling);

        assertFalse(loading.hasCooldown(Cooldown.Type.Join, o1), "a null-expiry record loads as no cooldown");
        assertFalse(loading.hasCooldown(Cooldown.Type.Request, o2));
        assertTrue(loading.hasCooldown(Cooldown.Type.Join, o3));
        final int remaining = loading.getRemaining(Cooldown.Type.Join, o3);
        assertTrue(remaining >= 295 && remaining <= 301, "the latest duplicate expiry must win, was " + remaining);
        assertTrue(loading.hasCooldown(Cooldown.Type.Home, o4), "the valid sibling must survive its expired duplicate");
    }

    @Test
    @DisplayName("saving presents only the latest non-null entry per key")
    void savePresentsLatestPerKey() {
        final Guilds guilds = Mockito.mock(Guilds.class);
        final CooldownAdapter adapter = adapterFor(guilds);
        final CooldownHandler saving = new CooldownHandler(guilds);

        final long now = System.currentTimeMillis();
        final UUID joinOwner = UUID.randomUUID();
        final Cooldown expired = new Cooldown(UUID.randomUUID(), Cooldown.Type.Join, joinOwner, now - 60_000);
        final Cooldown valid120 = new Cooldown(UUID.randomUUID(), Cooldown.Type.Join, joinOwner, now + 120_000);
        final Cooldown latest300 = new Cooldown(UUID.randomUUID(), Cooldown.Type.Join, joinOwner, now + 300_000);
        final Cooldown nullExpiry = new Cooldown(UUID.randomUUID(), Cooldown.Type.Join, joinOwner, null);
        final Cooldown home60 = new Cooldown(UUID.randomUUID(), Cooldown.Type.Home, joinOwner, now + 60_000);
        final CooldownHandler target = saving;
        target.getCooldowns().put(expired.getCooldownId(), expired, ExpirationPolicy.CREATED, 3600, TimeUnit.SECONDS);
        target.getCooldowns().put(valid120.getCooldownId(), valid120, ExpirationPolicy.CREATED, 3600, TimeUnit.SECONDS);
        target.getCooldowns().put(latest300.getCooldownId(), latest300, ExpirationPolicy.CREATED, 3600, TimeUnit.SECONDS);
        target.getCooldowns().put(nullExpiry.getCooldownId(), nullExpiry, ExpirationPolicy.CREATED, 3600, TimeUnit.SECONDS);
        target.getCooldowns().put(home60.getCooldownId(), home60, ExpirationPolicy.CREATED, 3600, TimeUnit.SECONDS);

        saving.saveCooldowns();

        @SuppressWarnings("unchecked")
        final ArgumentCaptor<Collection<Cooldown>> captor = ArgumentCaptor.forClass(Collection.class);
        Mockito.verify(adapter, Mockito.times(1)).saveCooldowns(captor.capture());
        final Collection<Cooldown> captured = captor.getValue();
        assertEquals(2, captured.size(), "one entry per distinct key");
        assertTrue(captured.contains(latest300), "the latest Join expiry must be the one presented");
        assertTrue(captured.contains(home60));
        assertTrue(captured.stream().allMatch(c -> c.getCooldownExpiry() != null), "no null expiry may be persisted");
    }

    @Test
    @DisplayName("loading a real JSON fixture keeps a null-expiry sibling of an expired record")
    void loadPreservesNullExpirySiblingInJsonStorage(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dataFolder) throws Exception {
        // Real adapter + real JSON provider against a copied storage fixture: an expired
        // record and a null-expiry record share the same (type, owner) key. Cleanup of the
        // expired one deletes by key on this backend, so it must be suppressed entirely or
        // the null record (which must be left untouched) would be deleted with it.
        final java.nio.file.Path cooldownsDir = dataFolder.resolve("cooldowns");
        java.nio.file.Files.createDirectories(cooldownsDir);
        try (var in = CooldownHandlerTest.class.getResourceAsStream("/compat/cooldowns-expired-and-null.json")) {
            org.junit.jupiter.api.Assertions.assertNotNull(in);
            java.nio.file.Files.copy(in, cooldownsDir.resolve("cooldowns.json"));
        }

        final Guilds guilds = Mockito.mock(Guilds.class);
        Mockito.when(guilds.getDataFolder()).thenReturn(dataFolder.toFile());
        final DatabaseAdapter database = Mockito.mock(DatabaseAdapter.class);
        Mockito.when(database.getBackend()).thenReturn(me.glaremasters.guilds.database.DatabaseBackend.JSON);
        final CooldownAdapter adapter = new CooldownAdapter(guilds, database);
        Mockito.when(guilds.getDatabase()).thenReturn(database);
        Mockito.when(database.getCooldownAdapter()).thenReturn(adapter);

        final CooldownHandler loading = new CooldownHandler(guilds);
        assertDoesNotThrow(loading::loadCooldowns);

        final String stored = java.nio.file.Files.readString(cooldownsDir.resolve("cooldowns.json"));
        assertTrue(stored.contains("11111111-1111-1111-1111-111111111111"),
                "the expired record must survive alongside its null sibling, stored was: " + stored);
        assertTrue(stored.contains("33333333-3333-3333-3333-333333333333"),
                "the null-expiry record must not be deleted by its expired sibling's cleanup, stored was: " + stored);
        assertFalse(loading.hasCooldown(Cooldown.Type.Join, UUID.fromString("22222222-2222-2222-2222-222222222222")),
                "neither record grants an active cooldown");
    }

    @Test
    @DisplayName("zero and negative lengths and unknown types are no-ops")
    void invalidAdditionsAreNoOps() {
        handler.addCooldown(Cooldown.Type.Join, owner, 0, TimeUnit.SECONDS);
        handler.addCooldown(Cooldown.Type.Join, owner, -5, TimeUnit.SECONDS);
        assertNull(handler.getCooldown(Cooldown.Type.Join, owner));

        final OfflinePlayer player = Mockito.mock(OfflinePlayer.class);
        Mockito.when(player.getUniqueId()).thenReturn(owner);
        handler.addCooldown(player, "NoSuchType", 60, TimeUnit.SECONDS);

        assertFalse(handler.hasCooldown("NoSuchType", owner));
        assertEquals(0, handler.getRemaining("NoSuchType", owner));
    }
}
