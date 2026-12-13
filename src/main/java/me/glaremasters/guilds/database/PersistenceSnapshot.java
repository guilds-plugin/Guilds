package me.glaremasters.guilds.database;

import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.arena.ArenaHandler;
import me.glaremasters.guilds.challenges.ChallengeHandler;
import me.glaremasters.guilds.cooldowns.Cooldown;
import me.glaremasters.guilds.cooldowns.CooldownHandler;
import me.glaremasters.guilds.database.cooldowns.CooldownAdapter;
import me.glaremasters.guilds.database.arenas.ArenaAdapter;
import me.glaremasters.guilds.database.challenges.ChallengeAdapter;
import me.glaremasters.guilds.database.guild.GuildAdapter;
import me.glaremasters.guilds.guild.Guild;
import me.glaremasters.guilds.guild.GuildChallenge;
import me.glaremasters.guilds.guild.GuildHandler;
import me.glaremasters.guilds.utils.LoggingUtils;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashSet;

/**
 * Immutable serialized state captured on the server thread and safe to persist off-thread.
 */
public final class PersistenceSnapshot {
    private final Map<String, String> guilds;
    private final Map<String, String> arenas;
    private final Map<String, String> challenges;
    private final List<Cooldown> cooldowns;
    private final boolean arenasComplete;
    private final List<IOException> captureFailures;
    private final Set<String> guildDeletes;

    public PersistenceSnapshot(Map<String, String> guilds, Map<String, String> arenas,
            Map<String, String> challenges, List<Cooldown> cooldowns) {
        this(guilds, arenas, challenges, cooldowns, true, Collections.emptyList(), Collections.emptySet());
    }

    private PersistenceSnapshot(Map<String, String> guilds, Map<String, String> arenas,
            Map<String, String> challenges, List<Cooldown> cooldowns, boolean arenasComplete,
            List<IOException> captureFailures, Set<String> guildDeletes) {
        this.guilds = immutableMap(guilds);
        this.arenas = immutableMap(arenas);
        this.challenges = immutableMap(challenges);
        this.cooldowns = Collections.unmodifiableList(new ArrayList<>(cooldowns));
        this.arenasComplete = arenasComplete;
        this.captureFailures = Collections.unmodifiableList(new ArrayList<>(captureFailures));
        this.guildDeletes = Collections.unmodifiableSet(new LinkedHashSet<>(guildDeletes));
    }

    public static PersistenceSnapshot capture(GuildHandler guildHandler,
            ArenaHandler arenaHandler, ChallengeHandler challengeHandler, CooldownHandler cooldownHandler) {
        List<IOException> failures = new ArrayList<>();
        Map<String, String> guildRecords = new LinkedHashMap<>();
        for (Guild guild : guildHandler.getGuilds().values()) {
            try {
                guildRecords.put(guild.getId().toString(), guildHandler.captureSerializedGuild(guild));
            } catch (RuntimeException e) {
                failures.add(new IOException("Unable to capture guild " + guild.getId(), e));
                LoggingUtils.warn("Unable to capture guild " + guild.getId() + "; its previous stored record will be retained.", e);
            }
        }
        Map<String, String> arenaRecords = new LinkedHashMap<>();
        boolean arenasComplete = true;
        for (me.glaremasters.guilds.arena.Arena arena : arenaHandler.getArenas()) {
            try {
                arenaRecords.put(arena.getId().toString(), Guilds.getGson().toJson(arena));
            } catch (RuntimeException e) {
                arenasComplete = false;
                failures.add(new IOException("Unable to capture arena " + arena.getId(), e));
                LoggingUtils.warn("Unable to capture arena " + arena.getId() + "; stale arena cleanup will be skipped.", e);
            }
        }
        Map<String, String> challengeRecords = new LinkedHashMap<>();
        for (GuildChallenge challenge : challengeHandler.getChallenges()) {
            try {
                challengeRecords.put(challenge.getId().toString(), Guilds.getGson().toJson(challenge));
            } catch (RuntimeException e) {
                failures.add(new IOException("Unable to capture challenge " + challenge.getId(), e));
                LoggingUtils.warn("Unable to capture challenge " + challenge.getId() + "; its previous stored record will be retained.", e);
            }
        }
        List<Cooldown> cooldownRecords = new ArrayList<>();
        for (Cooldown cooldown : cooldownHandler.getCooldowns().values()) {
            cooldownRecords.add(new Cooldown(cooldown.getCooldownId(), cooldown.getCooldownType(),
                    cooldown.getCooldownOwner(), cooldown.getCooldownExpiry()));
        }
        return new PersistenceSnapshot(guildRecords, arenaRecords, challengeRecords, cooldownRecords,
                arenasComplete, failures, Collections.emptySet());
    }

    public PersistenceSnapshot withGuildDeletes(Set<String> deletes) {
        return new PersistenceSnapshot(guilds, arenas, challenges, cooldowns, arenasComplete,
                captureFailures, deletes);
    }

    public Map<String, String> getGuilds() {
        return guilds;
    }

    public Map<String, String> getArenas() {
        return arenas;
    }

    public Map<String, String> getChallenges() {
        return challenges;
    }

    public List<Cooldown> getCooldowns() {
        return cooldowns;
    }

    public Set<String> getGuildDeletes() {
        return guildDeletes;
    }

    public void writeTo(DatabaseAdapter adapter, boolean includeCooldowns) throws IOException {
        GuildAdapter guildAdapter = adapter.getGuildAdapter();
        ArenaAdapter arenaAdapter = adapter.getArenaAdapter();
        ChallengeAdapter challengeAdapter = adapter.getChallengeAdapter();
        IOException failure = null;
        try {
            guildAdapter.saveGuildRecords(guilds);
        } catch (IOException | RuntimeException e) {
            failure = appendFailure(failure, asIo("Guild persistence failed", e));
        }
        for (String id : guildDeletes) {
            try {
                guildAdapter.deleteGuild(id);
            } catch (IOException e) {
                failure = appendFailure(failure, new IOException("Failed to delete guild " + id, e));
            }
        }
        try {
            arenaAdapter.saveArenaRecords(arenas, arenasComplete);
        } catch (IOException | RuntimeException e) {
            failure = appendFailure(failure, asIo("Arena persistence failed", e));
        }
        try {
            challengeAdapter.saveChallengeRecords(challenges);
        } catch (IOException | RuntimeException e) {
            failure = appendFailure(failure, asIo("Challenge persistence failed", e));
        }
        if (includeCooldowns) {
            CooldownAdapter cooldownAdapter = adapter.getCooldownAdapter();
            try {
                cooldownAdapter.saveCooldownsStrict(cooldowns);
            } catch (IOException | RuntimeException e) {
                failure = appendFailure(failure, asIo("Cooldown persistence failed", e));
            }
        }
        for (IOException captureFailure : captureFailures) failure = appendFailure(failure, captureFailure);
        if (failure != null) throw failure;
    }

    private static Map<String, String> immutableMap(Map<String, String> source) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }

    private static IOException appendFailure(IOException failure, IOException next) {
        if (failure == null) return new IOException("One or more persistence operations failed", next);
        failure.addSuppressed(next);
        return failure;
    }

    private static IOException asIo(String message, Exception failure) {
        return failure instanceof IOException ? (IOException) failure : new IOException(message, failure);
    }
}
