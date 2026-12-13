package me.glaremasters.guilds.database.arenas;

import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.arena.Arena;
import me.glaremasters.guilds.database.DatabaseAdapter;
import me.glaremasters.guilds.database.DatabaseBackend;
import me.glaremasters.guilds.database.SqlJsonBatchWriter;
import me.glaremasters.guilds.database.arenas.provider.ArenaJsonProvider;
import me.glaremasters.guilds.utils.LoggingUtils;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * This class serves as an adapter between the {@link Arena} and the underlying data storage mechanism (either JSON or SQL)
 */
public class ArenaAdapter {
    private final ArenaProvider provider;
    private final DatabaseAdapter adapter;
    private String sqlTablePrefix;

    /**
     * Constructs a new {@link ArenaAdapter}
     *
     * @param guilds  the main {@link Guilds} instance
     * @param adapter the {@link DatabaseAdapter} instance that manages the data storage mechanism for the plugin
     */
    public ArenaAdapter(Guilds guilds, DatabaseAdapter adapter) {
        this.adapter = adapter;
        DatabaseBackend backend = adapter.getBackend();
        switch (backend) {
            default:
            case JSON:
                File fileDataFolder = new File(guilds.getDataFolder(), "arenas");
                provider = new ArenaJsonProvider(fileDataFolder);
                break;
            case MYSQL:
            case SQLITE:
            case MARIADB:
                sqlTablePrefix = adapter.getSqlTablePrefix();
                provider = adapter.getDatabaseManager().getJdbi().onDemand(backend.getArenaProvider());
        }
    }

    /**
     * Creates a new container for arenas in the data storage mechanism
     *
     * @throws IOException if an I/O error occurs
     */
    public void createContainer() throws IOException {
        provider.createContainer(sqlTablePrefix);
    }

    /**
     * Checks if an arena with the given ID exists in the data storage mechanism
     *
     * @param id the ID of the arena to check for
     * @return {@code true} if an arena with the given ID exists, {@code false} otherwise
     * @throws IOException if an I/O error occurs
     */
    public boolean arenaExists(@NotNull String id) throws IOException {
        return provider.arenaExists(sqlTablePrefix, id);
    }

    /**
     * Gets a list of all arena IDs in the data storage mechanism
     *
     * @return a list of all arena IDs
     * @throws IOException if an I/O error occurs
     */
    public List<String> getAllArenaIds() throws IOException {
        return provider.getAllArenaIds(sqlTablePrefix);
    }

    /**
     * Gets a list of all arenas in the data storage mechanism
     *
     * @return a list of all arenas
     * @throws IOException if an I/O error occurs
     */
    public List<Arena> getAllArenas() throws IOException {
        return provider.getAllArenas(sqlTablePrefix);
    }

    /**
     * Saves all the arenas in the collection to the data storage backend.
     * Any arena in the data storage backend that is not present in the collection will be deleted.
     *
     * @param arenas a collection of arenas to be saved
     * @throws IOException if an I/O error occurs
     */
    public void saveArenas(@NotNull Collection<Arena> arenas) throws IOException {
        Set<String> savedIds = new HashSet<>();
        int failed = 0;

        if (adapter.getBackend() != DatabaseBackend.JSON) {
            for (Arena arena : arenas) {
                savedIds.add(arena.getId().toString());
            }
            Map<String, String> records = SqlJsonBatchWriter.serialize(arenas,
                    arena -> arena.getId().toString(), arena -> Guilds.getGson().toJson(arena, Arena.class), "arena");
            failed += arenas.size() - records.size();
            failed += SqlJsonBatchWriter.upsert(adapter.getDatabaseManager().getJdbi(), adapter.getBackend(),
                    sqlTablePrefix, "arena", records);
        } else {
            for (Arena arena : arenas) {
                try {
                    saveArena(arena);
                } catch (IOException | RuntimeException e) {
                    failed++;
                    LoggingUtils.warn("Failed to save arena " + arena.getId()
                            + "; the other arenas are still being saved.", e);
                }
                savedIds.add(arena.getId().toString());
            }
        }

        if (failed == 0) {
            for (String arenaId : getAllArenaIds()) {
                if (!savedIds.contains(arenaId)) deleteArena(arenaId);
            }
        } else {
            LoggingUtils.warn("Skipping stale arena cleanup because at least one arena could not be saved.");
        }

        if (failed > 0) {
            LoggingUtils.severe(failed + " of " + arenas.size() + " arenas failed to save. See the warnings above.");
        }

    }

    private int saveArenasIndividually(Collection<Arena> arenas) {
        int failed = 0;
        for (Arena arena : arenas) {
            try {
                saveArena(arena);
            } catch (IOException | RuntimeException e) {
                failed++;
                LoggingUtils.warn("Failed to save arena " + arena.getId()
                        + "; the other arenas are still being saved.", e);
            }
        }
        return failed;
    }

    /** Persists an immutable, pre-serialized arena snapshot and removes stale stored arenas. */
    public void saveArenaRecords(@NotNull Map<String, String> records) throws IOException {
        saveArenaRecords(records, true);
    }

    /** Persists serialized arenas; stale cleanup is skipped when the snapshot was incomplete. */
    public void saveArenaRecords(@NotNull Map<String, String> records, boolean complete) throws IOException {
        IOException failure = null;
        int failed;
        if (adapter.getBackend() != DatabaseBackend.JSON) {
            failed = SqlJsonBatchWriter.upsert(adapter.getDatabaseManager().getJdbi(), adapter.getBackend(),
                    sqlTablePrefix, "arena", records);
        } else {
            failed = 0;
            for (Map.Entry<String, String> record : records.entrySet()) {
                try {
                    if (arenaExists(record.getKey())) {
                        provider.updateArena(sqlTablePrefix, record.getKey(), record.getValue());
                    } else {
                        provider.createArena(sqlTablePrefix, record.getKey(), record.getValue());
                    }
                } catch (IOException | RuntimeException e) {
                    failed++;
                    IOException next = new IOException("Failed to save arena " + record.getKey(), e);
                    if (failure == null) failure = next;
                    else failure.addSuppressed(next);
                }
            }
        }
        if (failed > 0) failure = appendFailure(failure, new IOException(failed + " arena records failed to save"));

        // A partial save must not prune existing data. The next full snapshot retries it.
        if (failed == 0 && complete) {
            for (String storedId : getAllArenaIds()) {
                if (!records.containsKey(storedId)) {
                    try {
                        deleteArena(storedId);
                    } catch (IOException | RuntimeException e) {
                        IOException next = new IOException("Failed to delete stale arena " + storedId, e);
                        if (failure == null) failure = next;
                        else failure.addSuppressed(next);
                    }
                }
            }
        }
        if (failure != null) throw failure;
    }

    /**
     * Saves an arena to the data storage backend. If the arena already exists, it will be updated.
     * If not, a new arena will be created.
     *
     * @param arena the arena to be saved
     * @throws IOException if an I/O error occurs
     */
    public void saveArena(@NotNull Arena arena) throws IOException {
        if (adapter.getBackend() != DatabaseBackend.JSON) {
            Map<String, String> record = new LinkedHashMap<>();
            record.put(arena.getId().toString(), Guilds.getGson().toJson(arena, Arena.class));
            SqlJsonBatchWriter.upsert(adapter.getDatabaseManager().getJdbi(), adapter.getBackend(),
                    sqlTablePrefix, "arena", record);
            return;
        }

        if (!arenaExists(arena.getId().toString())) {
            createArena(arena);
        } else {
            updateArena(arena);
        }
    }

    private static IOException appendFailure(IOException failure, IOException next) {
        if (failure == null) return next;
        failure.addSuppressed(next);
        return failure;
    }

    /**
     * Creates a new arena in the data storage backend.
     *
     * @param arena the arena to be created
     * @throws IOException if an I/O error occurs
     */
    public void createArena(@NotNull Arena arena) throws IOException {
        provider.createArena(sqlTablePrefix, arena.getId().toString(), Guilds.getGson().toJson(arena, Arena.class));
    }

    /**
     * Updates an existing arena in the data storage backend.
     *
     * @param arena the arena to be updated
     * @throws IOException if an I/O error occurs
     */
    public void updateArena(@NotNull Arena arena) throws IOException {
        provider.updateArena(sqlTablePrefix, arena.getId().toString(), Guilds.getGson().toJson(arena, Arena.class));
    }

    /**
     * Deletes an arena from the data storage backend.
     *
     * @param id the ID of the arena to be deleted
     * @throws IOException if an I/O error occurs
     */
    public void deleteArena(@NotNull String id) throws IOException {
        provider.deleteArena(sqlTablePrefix, id);
    }
}
