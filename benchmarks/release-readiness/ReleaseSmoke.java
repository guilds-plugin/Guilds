import java.io.File;
import java.nio.file.Files;
import java.util.UUID;
import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.database.DatabaseAdapter;
import me.glaremasters.guilds.guild.Guild;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

public final class ReleaseSmoke extends JavaPlugin {
    private static final String ID = "ab54c6a0-8888-4c91-9a10-000000000888";
    private Guilds guilds;
    private UUID guildId;
    private File phaseFile;

    @Override public void onEnable() {
        guilds = (Guilds) Bukkit.getPluginManager().getPlugin("Guilds");
        phaseFile = new File(getDataFolder(), "phase.txt");
        getServer().getScheduler().runTaskLater(this, this::runPhase, 40L);
    }

    private void runPhase() {
        try {
            String phase = new String(Files.readAllBytes(phaseFile.toPath()), "UTF-8").trim();
            guildId = UUID.fromString(ID);
            DatabaseAdapter db = guilds.getDatabase();
            if ("fresh".equals(phase)) {
                if (db.getGuildAdapter().guildExists(ID)) throw new AssertionError("record existed before insert");
                Guild guild = new Guild(guildId);
                guild.setName("release-insert");
                guilds.getGuildHandler().addGuild(guild);
                db.getGuildAdapter().saveGuild(guild);
                guild.setName("release-autosave-update");
                getLogger().info("RELEASE_INSERT_UPDATE_QUEUED");
                getServer().getScheduler().runTaskLater(this, () -> {
                    try {
                        Guild persisted = db.getGuildAdapter().getGuild(ID);
                        if (persisted == null || !"release-autosave-update".equals(persisted.getName())) {
                            throw new AssertionError("autosave update missing: " + (persisted == null ? "null" : persisted.getName()));
                        }
                        getLogger().info("RELEASE_AUTOSAVE_UPDATE_PERSISTED");
                        Bukkit.shutdown();
                    } catch (Throwable e) { fail(e); }
                }, 1300L);
            } else if ("delete".equals(phase)) {
                Guild loaded = guilds.getGuildHandler().getGuild(guildId);
                if (loaded == null || !"release-autosave-update".equals(loaded.getName())) throw new AssertionError("restart did not load updated record");
                guilds.getGuildHandler().removeGuild(loaded);
                getLogger().info("RELEASE_DELETE_QUEUED");
                getServer().getScheduler().runTaskTimer(this, new Runnable() {
                    int ticks;
                    @Override public void run() {
                        try {
                            if (!db.getGuildAdapter().guildExists(ID)) {
                                getLogger().info("RELEASE_DELETE_PERSISTED");
                                Bukkit.shutdown();
                            } else if (++ticks > 200) throw new AssertionError("delete was not persisted");
                        } catch (Throwable e) { fail(e); }
                    }
                }, 1L, 1L);
            } else if ("deleted".equals(phase)) {
                if (guilds.getGuildHandler().getGuild(guildId) != null || db.getGuildAdapter().guildExists(ID)) {
                    throw new AssertionError("deleted record returned after restart");
                }
                getLogger().info("RELEASE_RESTART_DELETE_VERIFIED");
                Bukkit.shutdown();
            } else throw new IllegalArgumentException("unknown phase " + phase);
        } catch (Throwable e) { fail(e); }
    }

    private void fail(Throwable e) {
        e.printStackTrace();
        getLogger().severe("RELEASE_SMOKE_FAILED: " + e);
        Bukkit.shutdown();
    }
}
