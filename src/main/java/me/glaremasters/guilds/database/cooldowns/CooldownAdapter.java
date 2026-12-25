package me.glaremasters.guilds.database.cooldowns;

import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.cooldowns.Cooldown;
import me.glaremasters.guilds.database.DatabaseAdapter;
import me.glaremasters.guilds.database.DatabaseBackend;
import me.glaremasters.guilds.database.cooldowns.provider.CooldownJsonProvider;
import me.glaremasters.guilds.utils.LoggingUtils;

import java.io.File;
import java.io.IOException;
import java.sql.Timestamp;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public class CooldownAdapter {
    private final CooldownProvider provider;
    private String sqlTablePrefix;

    public CooldownAdapter(Guilds guilds, DatabaseAdapter adapter) {
        DatabaseBackend backend = adapter.getBackend();
        switch (backend) {
            default:
            case JSON:
                File fileDataFolder = new File(guilds.getDataFolder(), "cooldowns");
                provider = new CooldownJsonProvider(fileDataFolder);
                break;
            case MYSQL:
            case SQLITE:
            case MARIADB:
                sqlTablePrefix = adapter.getSqlTablePrefix();
                provider = adapter.getDatabaseManager().getJdbi().onDemand(backend.getCooldownProvider());
                break;
        }
    }

    public void createContainer() throws IOException {
        provider.createContainer(sqlTablePrefix);
    }

    public List<Cooldown> getAllCooldowns() throws IOException {
        return provider.getAllCooldowns(sqlTablePrefix);
    }

    public boolean cooldownExists(Cooldown cooldown) throws IOException {
        return cooldownExists(cooldown.getCooldownType(), cooldown.getCooldownOwner());
    }

    public boolean cooldownExists(Cooldown.Type cooldownType, UUID cooldownOwner) throws IOException {
        return provider.cooldownExists(sqlTablePrefix, cooldownType.getTypeName(), cooldownOwner.toString());
    }

    public void createCooldown(Cooldown cooldown) throws IOException {
        createCooldown(cooldown.getCooldownType(), cooldown.getCooldownOwner(), cooldown.getCooldownExpiry());
    }

    public void createCooldown(Cooldown.Type cooldownType, UUID cooldownOwner, Long cooldownExpiry) throws IOException {
        provider.createCooldown(sqlTablePrefix, cooldownType.getTypeName(), cooldownOwner.toString(), new Timestamp(cooldownExpiry));
    }

    public void deleteCooldown(Cooldown cooldown) throws IOException {
        deleteCooldown(cooldown.getCooldownType(), cooldown.getCooldownOwner());
    }

    public void deleteCooldown(Cooldown.Type cooldownType, UUID cooldownOwner) throws IOException {
        provider.deleteCooldown(sqlTablePrefix, cooldownType.getTypeName(), cooldownOwner.toString());
    }

    /**
     * Saves every cooldown that is not already stored, one record at a time.
     *
     * <p>Previously a single wrapped try around the whole loop: the first failure abandoned every
     * cooldown after it, and the catch logged a fixed string with no record identity and, crucially,
     * no throwable — so the cause was never visible anywhere. The only caller is the shutdown save,
     * so each abandoned cooldown was lost for good.
     *
     * @param cooldowns the cooldowns to save
     */
    public void saveCooldowns(Collection<Cooldown> cooldowns) {
        int failed = 0;

        for (Cooldown cooldown : cooldowns) {
            try {
                if (!cooldownExists(cooldown)) {
                    createCooldown(cooldown);
                }
            } catch (IOException | RuntimeException e) {
                failed++;
                LoggingUtils.warn("Failed to save cooldown " + cooldown.getCooldownType().getTypeName()
                        + " for " + cooldown.getCooldownOwner() + "; the other cooldowns are still being saved.", e);
            }
        }

        if (failed > 0) {
            LoggingUtils.severe(failed + " of " + cooldowns.size() + " cooldowns failed to save. See the warnings above.");
        }
    }

    /** Persists a copied immutable cooldown snapshot and reports partial failures to its caller. */
    public void saveCooldownsStrict(Collection<Cooldown> cooldowns) throws IOException {
        if (cooldowns == null) throw new IOException("Failed to save cooldown batch: snapshot is null");

        if (provider instanceof CooldownJsonProvider) {
            ((CooldownJsonProvider) provider).saveCooldownsStrict(cooldowns);
            return;
        }

        IOException failure = null;
        for (Cooldown cooldown : cooldowns) {
            try {
                if (!cooldownExists(cooldown)) createCooldown(cooldown);
            } catch (IOException | RuntimeException e) {
                String identity = cooldown == null ? "<null cooldown>" : cooldown.getCooldownType() + " for " + cooldown.getCooldownOwner();
                IOException next = new IOException("Failed to save cooldown "
                        + identity, e);
                if (failure == null) failure = next;
                else failure.addSuppressed(next);
            }
        }
        if (failure != null) throw failure;
    }
}
