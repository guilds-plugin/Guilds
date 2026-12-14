package me.glaremasters.guilds.cooldowns;

import co.aikar.commands.lib.expiringmap.ExpirationPolicy;
import co.aikar.commands.lib.expiringmap.ExpiringMap;
import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.guild.Guild;
import me.glaremasters.guilds.utils.LoggingUtils;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Handles cooldowns for players and guilds.
 */
public class CooldownHandler {
    private final ExpiringMap<UUID, Cooldown> cooldowns = ExpiringMap.builder().variableExpiration().expirationListener((key, cooldown) -> {
    }).build();
    private final Guilds guilds;

    /**
     * Creates a new instance of the {@code CooldownHandler} class.
     *
     * @param guilds the {@code Guilds} instance.
     */
    public CooldownHandler(Guilds guilds) {
        this.guilds = guilds;
    }

    /**
     * Loads all the cooldowns from the database when the plugin first enables.
     */
    public void loadCooldowns() {
        try {
            final List<Cooldown> saved = guilds.getDatabase().getCooldownAdapter().getAllCooldowns();
            final long now = System.currentTimeMillis();

            // Keys that have a still-valid record in this load. Deleting an expired sibling
            // deletes by (type, owner) on both backends, which would take a valid duplicate
            // record with it and shorten that cooldown across the restart. Keys with a
            // null-expiry sibling are likewise preserved: that record is left untouched, so
            // the expired one sharing its key must not be purged from under it either.
            final Set<String> liveKeys = new HashSet<>();
            for (final Cooldown cooldown : saved) {
                if (cooldown != null && (cooldown.getCooldownExpiry() == null || cooldown.getCooldownExpiry() >= now)) {
                    liveKeys.add(cooldown.getCooldownType() + "|" + cooldown.getCooldownOwner());
                }
            }

            for (final Cooldown cooldown : saved) {
                // Null-expiry records are skipped and left untouched in storage: not loaded,
                // not deleted, not repaired. They also must not abort the rest of the load.
                if (cooldown == null || cooldown.getCooldownExpiry() == null) {
                    continue;
                }
                if (cooldown.getCooldownExpiry() < now) {
                    if (!liveKeys.contains(cooldown.getCooldownType() + "|" + cooldown.getCooldownOwner())) {
                        guilds.getDatabase().getCooldownAdapter().deleteCooldown(cooldown);
                    }
                } else {
                    addCooldown(cooldown);
                }
            }
        } catch (IOException e) {
            LoggingUtils.severe("An error occurred while loading cooldown data.", e);
        }
    }

    /**
     * The latest non-null entry per (type, owner), for persistence.
     *
     * <p>Duplicates can coexist in memory (every add uses a fresh id, and storage allows them),
     * and the adapter persists first-wins per key in iteration order, which is earliest-expiring
     * first. Persisting every entry would therefore store the expired duplicate and silently
     * drop the valid later expiry across a restart, shortening that cooldown. Presenting only
     * the latest entry per key guarantees the best candidate is the one offered; rows already
     * in storage are never touched by this filter.
     *
     * @return one cooldown per (type, owner) key, the latest expiry in memory
     */
    public List<Cooldown> latestCooldowns() {
        final Map<String, Cooldown> latest = new HashMap<>();
        for (final Cooldown cooldown : cooldowns.values()) {
            if (cooldown == null || cooldown.getCooldownType() == null || cooldown.getCooldownOwner() == null
                    || cooldown.getCooldownExpiry() == null) {
                continue;
            }
            latest.merge(cooldown.getCooldownType().name() + '|' + cooldown.getCooldownOwner(), cooldown,
                    (a, b) -> b.getCooldownExpiry() >= a.getCooldownExpiry() ? b : a);
        }
        return new ArrayList<>(latest.values());
    }

    /**
     * Saves all the cooldowns to the database.
     */
    public void saveCooldowns() {
        guilds.getDatabase().getCooldownAdapter().saveCooldowns(latestCooldowns());
    }

    /**
     * Gets a cooldown from the list.
     *
     * @param cooldownType  the type of cooldown.
     * @param cooldownOwner the owner UUID of the cooldown.
     * @return the {@code Cooldown} object if found, otherwise {@code null}.
     */
    public Cooldown getCooldown(@NotNull final Cooldown.Type cooldownType, @NotNull final UUID cooldownOwner) {
        // The latest expiry wins: duplicates for the same type and owner can exist (expired
        // entries not yet evicted beside a fresh one, or legacy rows), and picking an arbitrary
        // one could surface the expired entry and bypass a still-valid cooldown.
        return cooldowns.values().stream()
                .filter(c -> c.getCooldownType() == cooldownType && cooldownOwner.equals(c.getCooldownOwner()) && c.getCooldownExpiry() != null)
                .max(Comparator.comparing(Cooldown::getCooldownExpiry))
                .orElse(null);
    }

    /**
     * Checks if a cooldown is still valid.
     *
     * @param cooldownType  the name of the cooldown type.
     * @param cooldownOwner the owner UUID of the cooldown.
     * @return {@code true} if the cooldown is still valid, otherwise {@code false}.
     */
    public boolean hasCooldown(@NotNull final String cooldownType, @NotNull final UUID cooldownOwner) {
        return hasCooldown(Cooldown.Type.getByTypeName(cooldownType), cooldownOwner);
    }

    /**
     * Check if a cooldown is still valid
     *
     * @param cooldownType  The type of cooldown to check.
     * @param cooldownOwner The owner UUID of the cooldown.
     * @return `true` if the cooldown is still valid, `false` otherwise.
     */
    public boolean hasCooldown(@NotNull final Cooldown.Type cooldownType, @NotNull final UUID cooldownOwner) {
        final Cooldown cooldown = getCooldown(cooldownType, cooldownOwner);
        return cooldown != null && cooldown.getCooldownExpiry() > System.currentTimeMillis();
    }

    /**
     * Get the remaining time of the cooldown.
     *
     * @param cooldownType  The string representation of the type of the cooldown.
     * @param cooldownOwner The UUID of the owner of the cooldown.
     * @return The remaining time of the cooldown in seconds.
     */
    public int getRemaining(@NotNull final String cooldownType, @NotNull final UUID cooldownOwner) {
        return getRemaining(Cooldown.Type.getByTypeName(cooldownType), cooldownOwner);
    }

    /**
     * Get the remaining time of the cooldown in seconds.
     *
     * @param cooldownType  The type of cooldown to check.
     * @param cooldownOwner The owner UUID of the cooldown.
     * @return The remaining time in seconds.
     */
    public int getRemaining(@NotNull final Cooldown.Type cooldownType, @NotNull final UUID cooldownOwner) {
        final Cooldown cooldown = getCooldown(cooldownType, cooldownOwner);
        if (cooldown == null) return 0;
        final long diff = TimeUnit.MILLISECONDS.toSeconds(cooldown.getCooldownExpiry())
                - TimeUnit.MILLISECONDS.toSeconds(System.currentTimeMillis());
        if (diff <= 0) return 0;
        return (int) Math.min(Integer.MAX_VALUE, diff);
    }

    /**
     * Adds a player to the cooldown.
     *
     * @param player   The player to add to the cooldown.
     * @param type     The type of cooldown to add.
     * @param length   The length of the cooldown in the specified time unit.
     * @param timeUnit The time unit of the `length` parameter.
     */
    public void addCooldown(@NotNull final OfflinePlayer player, @NotNull final String type, final int length, @NotNull final TimeUnit timeUnit) {
        addCooldown(Cooldown.Type.getByTypeName(type), player.getUniqueId(), length, timeUnit);
    }

    /**
     * Adds a guild to the cooldown.
     *
     * @param guild    The guild to add to the cooldown.
     * @param type     The type of cooldown to add.
     * @param length   The length of the cooldown in the specified time unit.
     * @param timeUnit The time unit of the `length` parameter.
     */
    public void addCooldown(@NotNull final Guild guild, @NotNull final String type, final int length, @NotNull final TimeUnit timeUnit) {
        addCooldown(Cooldown.Type.getByTypeName(type), guild.getId(), length, timeUnit);
    }

    /**
     * Adds a cooldown.
     *
     * @param cooldownType  The type of cooldown to add.
     * @param cooldownOwner The owner UUID of the cooldown.
     * @param length        The length of the cooldown in the specified time unit.
     * @param timeUnit      The time unit of the `length` parameter.
     */
    public void addCooldown(@NotNull final Cooldown.Type cooldownType, @NotNull final UUID cooldownOwner, final int length, @NotNull final TimeUnit timeUnit) {
        if (cooldownType == null || length <= 0) return;
        final long now = System.currentTimeMillis();
        final long durationMs = timeUnit.toMillis(length);
        final long expiry = durationMs >= Long.MAX_VALUE - now ? Long.MAX_VALUE : now + durationMs;
        final Cooldown cooldown = new Cooldown(UUID.randomUUID(), cooldownType, cooldownOwner, expiry);
        cooldowns.put(cooldown.getCooldownId(), cooldown, ExpirationPolicy.CREATED, length, timeUnit);
    }

    /**
     * Adds a cooldown.
     *
     * @param cooldown The cooldown to add.
     */
    private void addCooldown(@NotNull final Cooldown cooldown) {
        if (cooldown.getCooldownExpiry() == null) return;
        final long remainingMs = cooldown.getCooldownExpiry() - System.currentTimeMillis();
        if (remainingMs <= 0) return;
        cooldowns.put(cooldown.getCooldownId(), cooldown, ExpirationPolicy.CREATED, remainingMs, TimeUnit.MILLISECONDS);
    }

    public ExpiringMap<UUID, Cooldown> getCooldowns() {
        return cooldowns;
    }
}
