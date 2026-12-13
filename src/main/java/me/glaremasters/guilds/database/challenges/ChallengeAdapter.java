package me.glaremasters.guilds.database.challenges;

import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.database.DatabaseAdapter;
import me.glaremasters.guilds.database.DatabaseBackend;
import me.glaremasters.guilds.database.SqlJsonBatchWriter;
import me.glaremasters.guilds.database.challenges.provider.ChallengeJsonProvider;
import me.glaremasters.guilds.guild.GuildChallenge;
import me.glaremasters.guilds.utils.LoggingUtils;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.Map;

public class ChallengeAdapter {
    private final ChallengeProvider provider;
    private final DatabaseAdapter adapter;
    private String sqlTablePrefix;

    public ChallengeAdapter(Guilds guilds, DatabaseAdapter adapter) {
        this.adapter = adapter;
        DatabaseBackend backend = adapter.getBackend();
        switch (backend) {
            default:
            case JSON:
                File fileDataFolder = new File(guilds.getDataFolder(), "challenges");
                provider = new ChallengeJsonProvider(fileDataFolder);
                break;
            case MYSQL:
            case SQLITE:
            case MARIADB:
                sqlTablePrefix = adapter.getSqlTablePrefix();
                provider = adapter.getDatabaseManager().getJdbi().onDemand(backend.getChallengeProvider());
                break;
        }
    }

   public void createContainer() throws IOException {
        provider.createContainer(sqlTablePrefix);
   }

    public boolean challengeExists(@NotNull String id) throws IOException {
        return provider.challengeExists(sqlTablePrefix, id);
    }

   public Set<GuildChallenge> getAllChallenges() throws IOException {
        return provider.getAllChallenges(sqlTablePrefix);
   }

   public GuildChallenge getChallenge(@NotNull String id) throws IOException {
        return provider.getChallenge(sqlTablePrefix, id);
   }

   /**
    * Saves every challenge.
    *
    * <p>A record that fails to save is logged with its id and the cause, then the batch carries on.
    * Previously the first failure propagated out of the loop and every challenge after it was never
    * written. SQL backends throw an {@link IOException} after attempting all valid records if any
    * serialization or individual write failed. JSON retains its best-effort logging behavior.
    *
    * @param challenges the challenges to save
    * @throws IOException if any SQL record could not be serialized or written
    */
   public void saveChallenges(@NotNull Set<GuildChallenge> challenges) throws IOException {
       if (adapter.getBackend() != DatabaseBackend.JSON) {
           SqlJsonBatchWriter.SerializationResult serialized = SqlJsonBatchWriter.serializeResult(challenges,
                   challenge -> challenge.getId().toString(),
                   challenge -> Guilds.getGson().toJson(challenge, GuildChallenge.class), "challenge");
           int failed = serialized.getFailed() + SqlJsonBatchWriter.upsert(adapter.getDatabaseManager().getJdbi(), adapter.getBackend(),
                   sqlTablePrefix, "challenge", serialized.getRecords());
           if (failed > 0) throw new IOException(failed + " of " + challenges.size() + " challenges failed to save");
           return;
       }

       int failed = 0;

       for (GuildChallenge challenge : challenges) {
           try {
               saveChallenge(challenge);
           } catch (IOException | RuntimeException e) {
               failed++;
               LoggingUtils.warn("Failed to save challenge " + challenge.getId()
                       + "; the other challenges are still being saved.", e);
           }
       }

       if (failed > 0) {
           LoggingUtils.severe(failed + " of " + challenges.size()
                   + " challenges failed to save. See the warnings above.");
       }
   }

   /** Persists immutable serialized records without reading live challenge objects. */
   public void saveChallengeRecords(@NotNull Map<String, String> records) throws IOException {
       if (adapter.getBackend() != DatabaseBackend.JSON) {
           int failed = SqlJsonBatchWriter.upsert(adapter.getDatabaseManager().getJdbi(), adapter.getBackend(),
                   sqlTablePrefix, "challenge", records);
           if (failed > 0) throw new IOException(failed + " challenge records failed to save");
           return;
       }
       IOException failure = null;
       for (Map.Entry<String, String> record : records.entrySet()) {
           try {
               if (provider.challengeExists(sqlTablePrefix, record.getKey())) {
                   provider.updateChallenge(sqlTablePrefix, record.getKey(), record.getValue());
               } else {
                   provider.createChallenge(sqlTablePrefix, record.getKey(), record.getValue());
               }
           } catch (IOException | RuntimeException e) {
               IOException next = new IOException("Failed to save challenge " + record.getKey(), e);
               if (failure == null) failure = next;
               else failure.addSuppressed(next);
           }
       }
       if (failure != null) throw failure;
   }

   public void saveChallenge(@NotNull GuildChallenge challenge) throws IOException {
       if (adapter.getBackend() != DatabaseBackend.JSON) {
           Map<String, String> record = new LinkedHashMap<>();
           record.put(challenge.getId().toString(), Guilds.getGson().toJson(challenge, GuildChallenge.class));
           if (SqlJsonBatchWriter.upsert(adapter.getDatabaseManager().getJdbi(), adapter.getBackend(),
                   sqlTablePrefix, "challenge", record) > 0) throw new IOException("Failed to save challenge " + challenge.getId());
           return;
       }

       if (!challengeExists(challenge.getId().toString())) {
           createChallenge(challenge);
       } else {
           updateChallenge(challenge);
       }
   }

   public void createChallenge(@NotNull GuildChallenge challenge) throws IOException {
        provider.createChallenge(sqlTablePrefix, challenge.getId().toString(), Guilds.getGson().toJson(challenge, GuildChallenge.class));
   }

    public void updateChallenge(@NotNull GuildChallenge challenge) throws IOException {
        provider.updateChallenge(sqlTablePrefix, challenge.getId().toString(), Guilds.getGson().toJson(challenge, GuildChallenge.class));
    }

   public void deleteChallenge(@NotNull String id) throws IOException {
        provider.deleteChallenge(sqlTablePrefix, id);
   }
}
