package me.glaremasters.guilds.database.cooldowns.provider;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.cooldowns.Cooldown;
import me.glaremasters.guilds.database.JsonFileUtils;
import me.glaremasters.guilds.database.cooldowns.CooldownProvider;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public class CooldownJsonProvider implements CooldownProvider {
    private final File dataFolder;
    private final File cooldownFile;
    private Gson gson;
    private Type cooldownCollectionType;

    public CooldownJsonProvider(File dataFolder) {
        this.dataFolder = dataFolder;
        this.cooldownFile = new File(dataFolder, "cooldowns.json");
        this.gson = Guilds.getGson();
        this.cooldownCollectionType = new TypeToken<List<Cooldown>>(){}.getType(); // needed to serialize a list properly
    }

    @Override
    public void createContainer(@Nullable String tablePrefix) throws IOException {
        Files.createDirectories(this.dataFolder.toPath());

        if (!this.cooldownFile.exists()) {
            this.cooldownFile.createNewFile();
        }
    }

    @Override
    public boolean cooldownExists(@Nullable String tablePrefix, @NotNull String cooldownType, @NotNull String cooldownOwner) throws IOException {
        return cooldownExists(cooldownType, cooldownOwner, getAllCooldowns(tablePrefix));
    }

    @Override
    public List<Cooldown> getAllCooldowns(@Nullable String tablePrefix) throws IOException {
        List<Cooldown> loadedCooldowns = JsonFileUtils.readJson(cooldownFile, gson, cooldownCollectionType, "cooldowns");

        return loadedCooldowns == null ? new ArrayList<>() : loadedCooldowns;
    }

    @Override
    public void createCooldown(@Nullable String tablePrefix, @NotNull String id, @NotNull String cooldownType, @NotNull String cooldownOwner, @NotNull Timestamp cooldownExpiry) throws IOException {
        List<Cooldown> current = getAllCooldowns(tablePrefix);
        if (cooldownExists(cooldownType, cooldownOwner, current)) return;
        current.add(new Cooldown(UUID.fromString(id), Cooldown.Type.getByTypeName(cooldownType), UUID.fromString(cooldownOwner), cooldownExpiry.getTime()));
        writeCooldownFile(cooldownFile, current);
    }

    /** Adds a snapshot in one read and one atomic write while preserving existing record order. */
    public void saveCooldownsStrict(Collection<Cooldown> cooldowns) throws IOException {
        if (cooldowns == null) throw new IOException("Failed to save cooldown batch: snapshot is null");
        if (cooldowns.isEmpty()) return;

        List<Cooldown> current = getAllCooldowns(null);
        Set<String> keys = new HashSet<>();
        for (Cooldown existing : current) {
            if (existing == null || existing.getCooldownType() == null || existing.getCooldownOwner() == null) {
                throw new IOException("Failed to save cooldown batch: existing JSON contains a malformed cooldown");
            }
            keys.add(key(existing.getCooldownType().getTypeName(), existing.getCooldownOwner().toString()));
        }

        IOException failure = null;
        boolean changed = false;
        List<Cooldown> additions = new ArrayList<>();
        for (Cooldown cooldown : cooldowns) {
            try {
                if (cooldown == null) throw new IllegalArgumentException("cooldown is null");
                String key = key(cooldown.getCooldownType().getTypeName(), cooldown.getCooldownOwner().toString());
                if (!keys.contains(key)) {
                    Long expiry = cooldown.getCooldownExpiry();
                    if (expiry == null) throw new IllegalArgumentException("cooldown expiry is null");
                    Cooldown addition = new Cooldown(UUID.randomUUID(), cooldown.getCooldownType(), cooldown.getCooldownOwner(), expiry);
                    current.add(addition);
                    additions.add(addition);
                    keys.add(key);
                    changed = true;
                }
            } catch (RuntimeException e) {
                String identity = cooldown == null ? "<null cooldown>" : cooldown.getCooldownType() + " for " + cooldown.getCooldownOwner();
                IOException next = new IOException("Failed to save cooldown " + identity, e);
                if (failure == null) failure = next;
                else failure.addSuppressed(next);
            }
        }

        if (changed) {
            try {
                writeCooldownFile(cooldownFile, current);
            } catch (IOException | RuntimeException batchWriteFailure) {
                for (Cooldown addition : additions) {
                    try {
                        createCooldown(null, addition.getCooldownId().toString(), addition.getCooldownType().getTypeName(),
                                addition.getCooldownOwner().toString(), new Timestamp(addition.getCooldownExpiry()));
                    } catch (IOException | RuntimeException e) {
                        IOException next = new IOException("Failed to save cooldown " + addition.getCooldownType().getTypeName()
                                + " for " + addition.getCooldownOwner(), e);
                        if (failure == null) failure = next;
                        else failure.addSuppressed(next);
                    }
                }
            }
        }
        if (failure != null) throw failure;
    }

    @Override
    public void deleteCooldown(@Nullable String tablePrefix, @NotNull String cooldownType, @NotNull String cooldownOwner) throws IOException {
        List<Cooldown> current = getAllCooldowns(tablePrefix);
        if (!cooldownExists(cooldownType, cooldownOwner, current)) return;
        current.removeIf(c -> c.getCooldownType().getTypeName().equalsIgnoreCase(cooldownType) && c.getCooldownOwner().toString().equals(cooldownOwner));
        writeCooldownFile(cooldownFile, current);
    }

    protected void writeCooldownFile(File file, List<Cooldown> cooldowns) throws IOException {
        JsonFileUtils.writeAtomically(file, gson.toJson(cooldowns, cooldownCollectionType));
    }

    private boolean cooldownExists(@NotNull String cooldownType, @NotNull String cooldownOwner, @NotNull List<Cooldown> current) throws IOException {
        return current.stream()
                .filter(c -> c.getCooldownType().getTypeName().equalsIgnoreCase(cooldownType) && c.getCooldownOwner().toString().equals(cooldownOwner))
                .findFirst()
                .orElse(null) != null;
    }

    private String key(String cooldownType, String cooldownOwner) {
        return cooldownType.toLowerCase(java.util.Locale.ROOT) + '\u0000' + cooldownOwner;
    }

}
