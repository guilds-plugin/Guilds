package me.glaremasters.guilds.database.guild;

import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.database.DatabaseAdapter;
import me.glaremasters.guilds.database.DatabaseBackend;
import me.glaremasters.guilds.database.SqlJsonBatchWriter;
import me.glaremasters.guilds.database.guild.provider.GuildJsonProvider;
import me.glaremasters.guilds.guild.Guild;
import me.glaremasters.guilds.utils.LoggingUtils;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class GuildAdapter {
    private final GuildProvider provider;
    private final DatabaseAdapter adapter;
    private String sqlTablePrefix;

    public GuildAdapter(Guilds guilds, DatabaseAdapter adapter) {
        this.adapter = adapter;
        DatabaseBackend backend = adapter.getBackend();
        switch (backend) {
            default:
            case JSON:
                File fileDataFolder = new File(guilds.getDataFolder(), "data");
                provider = new GuildJsonProvider(fileDataFolder);
                break;
            case MYSQL:
            case SQLITE:
            case MARIADB:
                sqlTablePrefix = adapter.getSqlTablePrefix();
                provider = adapter.getDatabaseManager().getJdbi().onDemand(backend.getGuildProvider());
                break;
        }
    }

    public void createContainer() throws IOException {
        provider.createContainer(sqlTablePrefix);
    }

    public boolean guildExists(@NotNull String id) throws IOException {
        return provider.guildExists(sqlTablePrefix, id);
    }

    public List<String> getAllGuildIds() throws IOException {
        return provider.getAllGuildIds(sqlTablePrefix);
    }

    public List<Guild> getAllGuilds() throws IOException {
        return provider.getAllGuilds(sqlTablePrefix);
    }

    public Guild getGuild(@NotNull String id) throws IOException {
        return provider.getGuild(sqlTablePrefix, id);
    }

    /**
     * Saves every guild.
     *
     * <p>A record that fails to save is logged with its id and the cause, then the batch carries on.
     * Previously the first failure propagated out of the loop and every guild after it was silently
     * never written. That is only survivable while saving periodically, but this is also the
     * shutdown save, where it means the remaining guilds are lost for good.
     *
     * <p>SQL backends write every valid record and throw an {@link IOException} if serialization or
     * an individual write failed. JSON retains its historical per-record best-effort behavior.
     *
     * @param guilds the guilds to save
     * @throws IOException if any SQL record could not be serialized or written
     */
    public void saveGuilds(@NotNull Collection<Guild> guilds) throws IOException {
        if (adapter.getBackend() != DatabaseBackend.JSON) {
            SqlJsonBatchWriter.SerializationResult serialized = SqlJsonBatchWriter.serializeResult(guilds,
                    guild -> guild.getId().toString(), guild -> Guilds.getGson().toJson(guild, Guild.class), "guild");
            int failed = serialized.getFailed() + SqlJsonBatchWriter.upsert(adapter.getDatabaseManager().getJdbi(), adapter.getBackend(),
                    sqlTablePrefix, "guild", serialized.getRecords());
            if (failed > 0) throw new IOException(failed + " of " + guilds.size() + " guilds failed to save");
            return;
        }

        int failed = 0;

        for (Guild guild : guilds) {
            try {
                saveGuild(guild);
            } catch (IOException | RuntimeException e) {
                failed++;
                LoggingUtils.warn("Failed to save guild " + guild.getId() + "; the other guilds are still being saved.", e);
            }
        }

        if (failed > 0) {
            LoggingUtils.severe(failed + " of " + guilds.size() + " guilds failed to save. See the warnings above.");
        }
    }

    /** Persists an immutable set of already serialized guild records. */
    public void saveGuildRecords(@NotNull Map<String, String> records) throws IOException {
        if (adapter.getBackend() != DatabaseBackend.JSON) {
            int failed = SqlJsonBatchWriter.upsert(adapter.getDatabaseManager().getJdbi(), adapter.getBackend(),
                    sqlTablePrefix, "guild", records);
            if (failed > 0) throw new IOException(failed + " guild records failed to save");
            return;
        }
        IOException failure = null;
        for (Map.Entry<String, String> record : records.entrySet()) {
            try {
                if (provider.guildExists(sqlTablePrefix, record.getKey())) {
                    provider.updateGuild(sqlTablePrefix, record.getKey(), record.getValue());
                } else {
                    provider.createGuild(sqlTablePrefix, record.getKey(), record.getValue());
                }
            } catch (IOException | RuntimeException e) {
                failure = appendFailure(failure, "Failed to save guild " + record.getKey(), e);
            }
        }
        if (failure != null) throw failure;
    }

    public void saveGuild(@NotNull Guild guild) throws IOException {
        if (adapter.getBackend() != DatabaseBackend.JSON) {
            Map<String, String> record = new LinkedHashMap<>();
            record.put(guild.getId().toString(), Guilds.getGson().toJson(guild, Guild.class));
            if (SqlJsonBatchWriter.upsert(adapter.getDatabaseManager().getJdbi(), adapter.getBackend(),
                    sqlTablePrefix, "guild", record) > 0) throw new IOException("Failed to save guild " + guild.getId());
            return;
        }

        if (!guildExists(guild.getId().toString())) {
            createGuild(guild);
        } else {
            updateGuild(guild);
        }
    }

    public void createGuild(@NotNull Guild guild) throws IOException {
        provider.createGuild(sqlTablePrefix, guild.getId().toString(), Guilds.getGson().toJson(guild, Guild.class));
    }

    public void updateGuild(@NotNull Guild guild) throws IOException {
        provider.updateGuild(sqlTablePrefix, guild.getId().toString(), Guilds.getGson().toJson(guild, Guild.class));
    }

    public void deleteGuild(@NotNull String id) throws IOException {
        provider.deleteGuild(sqlTablePrefix, id);
    }

    private static IOException appendFailure(IOException failure, String message, Exception cause) {
        IOException next = new IOException(message, cause);
        if (failure == null) return next;
        failure.addSuppressed(next);
        return failure;
    }
}
