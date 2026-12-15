package me.glaremasters.guilds;

import co.aikar.commands.PaperCommandManager;
import co.aikar.taskchain.BukkitTaskChainFactory;
import co.aikar.taskchain.TaskChain;
import co.aikar.taskchain.TaskChainFactory;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import me.glaremasters.guilds.acf.ACFHandler;
import me.glaremasters.guilds.actions.ActionHandler;
import me.glaremasters.guilds.api.GuildsAPI;
import me.glaremasters.guilds.arena.ArenaHandler;
import me.glaremasters.guilds.challenges.ChallengeHandler;
import me.glaremasters.guilds.conf.GuildBuffSettings;
import me.glaremasters.guilds.configuration.SettingsHandler;
import me.glaremasters.guilds.configuration.sections.HooksSettings;
import me.glaremasters.guilds.configuration.sections.PluginSettings;
import me.glaremasters.guilds.configuration.sections.StorageSettings;
import me.glaremasters.guilds.cooldowns.CooldownHandler;
import me.glaremasters.guilds.database.DatabaseAdapter;
import me.glaremasters.guilds.database.MigrationLifecycle;
import me.glaremasters.guilds.database.OrderedPersistenceWriter;
import me.glaremasters.guilds.database.PersistenceSnapshot;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import me.glaremasters.guilds.guild.GuildHandler;
import me.glaremasters.guilds.guis.GUIHandler;
import me.glaremasters.guilds.listeners.ArenaListener;
import me.glaremasters.guilds.listeners.ChatListener;
import me.glaremasters.guilds.listeners.ClaimSignListener;
import me.glaremasters.guilds.listeners.EntityListener;
import me.glaremasters.guilds.listeners.EssentialsChatListener;
import me.glaremasters.guilds.listeners.PlayerListener;
import me.glaremasters.guilds.listeners.TicketListener;
import me.glaremasters.guilds.listeners.VaultBlacklistListener;
import me.glaremasters.guilds.listeners.WorldGuardListener;
import me.glaremasters.guilds.placeholders.PlaceholderAPI;
import me.glaremasters.guilds.updater.UpdateChecker;
import me.glaremasters.guilds.utils.LanguageUpdater;
import me.glaremasters.guilds.utils.LoggingUtils;
import me.glaremasters.guilds.utils.ProviderStartup;
import net.kyori.adventure.platform.bukkit.BukkitAudiences;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.permission.Permission;
import org.bstats.bukkit.Metrics;
import org.bstats.charts.SimplePie;
import org.bstats.charts.SingleLineChart;
import org.bukkit.Bukkit;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import org.codemc.worldguardwrapper.WorldGuardWrapper;
import org.bxteam.quark.bukkit.BukkitLibraryManager;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.stream.Stream;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public final class Guilds extends JavaPlugin {

    /** Ticks in one Minecraft minute, as used by the autosave period. */
    private static final long TICKS_PER_MINUTE = 20L * 60L;

    /** Delay before the first autosave runs, in ticks (one minute). */
    private static final long SAVE_TASK_INITIAL_DELAY_TICKS = TICKS_PER_MINUTE;

    /** Smallest autosave period the scheduler will accept, in whole minutes. */
    private static final int MINIMUM_SAVE_INTERVAL_MINUTES = 1;

    /**
     * A save routine that is allowed to throw {@link IOException}.
     *
     * <p>{@link java.util.function.Consumer} cannot express a checked exception, so the save
     * paths need their own functional interface to be passed around as a value.
     */
    @FunctionalInterface
    private interface SaveRoutine {
        void run() throws IOException;
    }

    private static GuildsAPI api;
    private static Gson gson;
    private ACFHandler acfHandler;
    private GuildHandler guildHandler;
    private CooldownHandler cooldownHandler;
    private ArenaHandler arenaHandler;
    private ChallengeHandler challengeHandler;
    private static TaskChainFactory taskChainFactory;
    private volatile DatabaseAdapter database;
    private SettingsHandler settingsHandler;
    private PaperCommandManager commandManager;
    private ActionHandler actionHandler;
    private GUIHandler guiHandler;
    private Economy economy;
    private Permission permissions;
    private BukkitAudiences adventure;
    private ChatListener chatListener;
    private BukkitLibraryManager libraryManager;
    private final OrderedPersistenceWriter persistenceWriter = new OrderedPersistenceWriter();
    private final MigrationLifecycle migrationLifecycle = new MigrationLifecycle(persistenceWriter);
    private final Set<String> pendingGuildDeletes = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean deferredSnapshotRequired = new AtomicBoolean();
    private int saveTaskId = -1;

    public static Gson getGson() {
        return gson;
    }

    public static GuildsAPI getApi() {
        return Guilds.api;
    }

    @Override
    public void onLoad() {
        libraryManager = new BukkitLibraryManager(this);
        libraryManager.loadFromGradle();
    }

    @Override
    public void onDisable() {
        /*
         * Persist first, and unconditionally. This sat behind a `checkVault() && economy != null`
         * guard, so a server that lost its Vault economy provider saved nothing at all.
         */
        if (saveTaskId != -1) {
            getServer().getScheduler().cancelTask(saveTaskId);
            saveTaskId = -1;
        }

        awaitMigrationCompletion();

        savePluginData();

        /*
         * Teardown, one step at a time.
         *
         * Every step below can be missing after a partial onEnable, and each one is wrapped so a
         * failure is logged rather than thrown. A step that threw here would skip every step after
         * it, including closing the database, and would bury the original startup error underneath
         * a shutdown stack trace. See #777.
         *
         * The chat listener is the awkward one: it is created near the end of onEnable, so a guild
         * handler can exist while it does not, and GuildHandler#chatLogout() reads through it.
         */
        runCleanup(chatListener == null ? null : () -> guildHandler.chatLogout(), "guild chat");
        runCleanup(guildHandler == null ? null : () -> guildHandler.getLookupCache().clear(), "the guild lookup cache");
        runCleanup(commandManager == null ? null : commandManager::unregisterCommands, "commands");

        if (database != null) {
            LoggingUtils.info("Shutting down database...");
            if (runCleanup(database::close, "the database")) {
                LoggingUtils.info("Database has been shut down.");
            }
        }

        if (adventure != null) {
            runCleanup(() -> adventure.close(), "adventure audiences");
            adventure = null;
        }
    }

    /**
     * Flushes every data handler to its storage backend.
     *
     * <p>Each handler is saved independently, so one bad record does not cost the server owner
     * every other kind of data.
     */
    private void savePluginData() {
        try {
            if (database != null && guildHandler != null && arenaHandler != null
                    && challengeHandler != null && cooldownHandler != null) {
                PersistenceSnapshot snapshot = capturePersistenceSnapshot();
                persistenceWriter.submit(() -> writeSnapshot(snapshot, database, true));
            }
        } catch (RuntimeException e) {
            LoggingUtils.severe("An error occurred while capturing final plugin data during shutdown.", e);
        } finally {
            try {
                migrationLifecycle.shutdown();
            } catch (IOException | RuntimeException e) {
                LoggingUtils.severe("An error occurred while flushing persistence work during shutdown.", e);
            }
        }
    }

    /**
     * Runs one shutdown step, logging (never rethrowing) whatever it throws.
     *
     * @param step  the routine, or null when the object it needs was never created
     * @param label what is being saved or cleaned up, used in log messages
     * @return true when the step ran without throwing
     */
    private boolean runCleanup(@Nullable SaveRoutine step, String label) {
        if (step == null) {
            return false;
        }

        try {
            step.run();
            return true;
        } catch (IOException | RuntimeException e) {
            LoggingUtils.severe("An error occurred while saving or cleaning up " + label + ".", e);
            return false;
        }
    }

    /**
     * Implement Vault's Economy API
     */
    private void setupEconomy() {
        RegisteredServiceProvider<Economy> economyProvider = getServer().getServicesManager().getRegistration(Economy.class);
        if (economyProvider != null) economy = economyProvider.getProvider();
    }

    /**
     * Implement Vault's Permission API
     */
    private void setupPermissions() {
        RegisteredServiceProvider<Permission> rsp = getServer().getServicesManager().getRegistration(Permission.class);
        if (rsp != null) permissions = rsp.getProvider();
    }

    @Override
    public void onEnable() {
        LoggingUtils.logLogo(Bukkit.getConsoleSender(), this);

        // Check if the server is running Vault
        if (!Bukkit.getPluginManager().isPluginEnabled("Vault")) {
            LoggingUtils.warn("It looks like you don't have Vault on your server! Stopping plugin..");
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        gson = new GsonBuilder().setPrettyPrinting().create();

        this.adventure = BukkitAudiences.create(this);

        setupEconomy();
        setupPermissions();

        switch (ProviderStartup.decide(economy != null, permissions != null, false)) {
            case FINISH:
                finishEnable();
                break;
            case RETRY_AFTER_LOAD:
                LoggingUtils.info("A Vault economy or permissions provider is not registered yet. Guilds will check again once the server has finished loading.");
                Bukkit.getScheduler().runTask(this, this::retryProviders);
                break;
            case STOP_NO_ECONOMY:
            case STOP_NO_PERMISSIONS:
                throw new IllegalStateException("decide() cannot stop startup before the server has finished loading");
        }
    }

    /**
     * Looks the Vault providers up again on the first server tick, after every plugin has had
     * a chance to register them.
     */
    private void retryProviders() {
        if (!isEnabled()) {
            return;
        }

        setupEconomy();
        setupPermissions();

        switch (ProviderStartup.decide(economy != null, permissions != null, true)) {
            case FINISH:
                finishEnable();
                break;
            case STOP_NO_ECONOMY:
                LoggingUtils.warn("It looks like you don't have an Economy plugin on your server! Stopping plugin..");
                Bukkit.getPluginManager().disablePlugin(this);
                break;
            case STOP_NO_PERMISSIONS:
                LoggingUtils.warn("It looks like you don't have a Permissions plugin hooked into Vault on your server! Stopping plugin..");
                Bukkit.getPluginManager().disablePlugin(this);
                break;
            case RETRY_AFTER_LOAD:
                throw new IllegalStateException("decide() only defers startup before the server has finished loading");
        }
    }

    private void finishEnable() {
        settingsHandler = new SettingsHandler(this);

        LoggingUtils.info("Economy Found: " + economy.getName());
        LoggingUtils.info("Permissions Found: " + permissions.getName());

        if (permissions.getName().equals("GroupManager") || permissions.getName().equals("PermissionsEx")) {
            LoggingUtils.warn(permissions.getName() + " is not designed to run permissions async. Expect some possible issues");
            settingsHandler.getMainConf().setProperty(PluginSettings.RUN_VAULT_ASYNC, false);
            settingsHandler.getMainConf().save();
        }

        // This is really just for shits and giggles
        // A variable for checking how long startup took.
        long startingTime = System.currentTimeMillis();

        // Load up TaskChain
        taskChainFactory = BukkitTaskChainFactory.create(this);

        new LanguageUpdater(this).saveLang();

        // Load data here.
        try {
            setDatabase(new DatabaseAdapter(this, settingsHandler.getMainConf()));
            if (!database.isConnected()) {
                // Jump down to the catch
                throw new IOException("Failed to connect to Database.");
            }
            // Load the cooldown objects
            cooldownHandler = new CooldownHandler(this);
            cooldownHandler.loadCooldowns();
            // Load the arena objects
            arenaHandler = new ArenaHandler(this);
            arenaHandler.loadArenas();
            // Load the challenge handler
            challengeHandler = new ChallengeHandler(this);
            challengeHandler.loadChallenges();
            // Load guildhandler with provider
            guildHandler = new GuildHandler(this, settingsHandler.getMainConf());
        } catch (IOException e) {
            LoggingUtils.severe("An error occurred loading data! Stopping plugin..", e);
            Bukkit.getPluginManager().disablePlugin(this);
            return;
        }

        // If they have placeholderapi, enable it.
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new PlaceholderAPI(guildHandler).register();
            guildHandler.setPapi(true);
        }
        // start bstats
        Metrics metrics = new Metrics(this, 881);
        metrics.addCustomChart(new SingleLineChart("guilds", () -> getGuildHandler().getGuildsSize()));
        metrics.addCustomChart(new SingleLineChart("tiers", () -> getGuildHandler().getTiers().size()));
        metrics.addCustomChart(new SingleLineChart("roles", () -> getGuildHandler().getRoles().size()));
        metrics.addCustomChart(new SingleLineChart("buffs", () -> settingsHandler.getBuffConf().getProperty(GuildBuffSettings.BUFFS).size()));
        metrics.addCustomChart(new SimplePie("language", () -> settingsHandler.getMainConf().getProperty(PluginSettings.MESSAGES_LANGUAGE)));

        // Initialize the action handler for actions in the plugin
        actionHandler = new ActionHandler();
        // Load the ACF command manager
        commandManager = new PaperCommandManager(this);
        acfHandler = new ACFHandler(this, commandManager);
        acfHandler.load();

        guiHandler = new GUIHandler(this, settingsHandler.getMainConf(), guildHandler, getCommandManager(), cooldownHandler);

        UpdateChecker.runCheck(this, settingsHandler.getMainConf());

        // Load all the listeners
        Stream.of(
                new EntityListener(guildHandler, settingsHandler.getMainConf(), challengeHandler),
                new PlayerListener(this, settingsHandler.getMainConf(), guildHandler, permissions),
                new TicketListener(this, guildHandler, settingsHandler.getMainConf()),
                new VaultBlacklistListener(this, guildHandler, settingsHandler.getMainConf()),
                new ArenaListener(this, challengeHandler, settingsHandler.getMainConf()))
                .forEach(l -> Bukkit.getPluginManager().registerEvents(l, this));
        // Load the optional listeners
        optionalListeners();

        api = new GuildsAPI(guildHandler, cooldownHandler);

        chatListener = new ChatListener(this);

        LoggingUtils.info("Ready to go! That only took " + (System.currentTimeMillis() - startingTime) + "ms");
        saveTaskId = getServer().getScheduler().scheduleSyncRepeatingTask(this, () -> {
            try {
                if (guildHandler.isMigrating()) {
                    return;
                }
                if (deferredSnapshotRequired.get()) {
                    flushDeferredSnapshot();
                    return;
                }
                if (persistenceWriter.hasPendingWork()) return;
                PersistenceSnapshot snapshot = capturePersistenceSnapshot();
                persistenceWriter.submit(() -> writeSnapshot(snapshot, database, false));
            } catch (RuntimeException e) {
                LoggingUtils.severe("An error occurred while capturing plugin data during the scheduled save task.", e);
            }
        }, SAVE_TASK_INITIAL_DELAY_TICKS, resolveSaveIntervalTicks());
    }

    /** Captures live Bukkit and plugin state on the calling (server) thread. */
    private PersistenceSnapshot capturePersistenceSnapshot() {
        return PersistenceSnapshot.capture(guildHandler, arenaHandler, challengeHandler, cooldownHandler)
                .withGuildDeletes(pendingGuildDeletes);
    }

    /** Submits a guild deletion after any earlier autosave snapshots. */
    public void enqueueGuildDelete(String id) {
        pendingGuildDeletes.add(id);
        queueGuildDelete(id);
    }

    /** Queues challenge records serialized by the caller on the server thread. */
    public void enqueueChallengeRecords(Map<String, String> records) {
        Map<String, String> snapshot = Collections.unmodifiableMap(new LinkedHashMap<>(records));
        DatabaseAdapter target = database;
        if (target == null) {
            deferredSnapshotRequired.set(true);
            return;
        }
        boolean queued = persistenceWriter.trySubmit(() -> {
            try {
                target.getChallengeAdapter().saveChallengeRecords(snapshot);
            } catch (IOException e) {
                LoggingUtils.severe("An asynchronous challenge save failed; the next autosave will retry current state.", e);
                throw new PersistenceTaskException(e);
            }
        });
        if (!queued) {
            deferredSnapshotRequired.set(true);
            LoggingUtils.warn("Challenge save was deferred until storage migration or shutdown finishes.");
        }
    }

    private void queueGuildDelete(String id) {
        DatabaseAdapter target = database;
        if (target == null) return;
        try {
            persistenceWriter.submit(() -> {
                try {
                    target.getGuildAdapter().deleteGuild(id);
                    pendingGuildDeletes.remove(id);
                } catch (IOException e) {
                    LoggingUtils.warn("Guild deletion failed for " + id + "; it will be retried by the next save.", e);
                    throw new PersistenceTaskException(e);
                }
            });
        } catch (RuntimeException e) {
            LoggingUtils.warn("Failed to queue guild deletion " + id + "; it will be retried by the next save.", e);
        }
    }

    /** Pauses new persistence work and captures a migration snapshot on the server thread. */
    public PersistenceSnapshot beginMigrationSnapshot() throws IOException {
        migrationLifecycle.begin();
        guildHandler.setMigrating(true);
        try {
            return capturePersistenceSnapshot();
        } catch (RuntimeException e) {
            abortMigration();
            throw e;
        }
    }

    /** Completes a successful migration after the new adapter has accepted the full snapshot. */
    public void completeMigration(DatabaseAdapter replacement, PersistenceSnapshot snapshot) {
        DatabaseAdapter previous = database;
        database = replacement;
        pendingGuildDeletes.removeAll(snapshot.getGuildDeletes());
        try {
            previous.close();
        } catch (RuntimeException e) {
            LoggingUtils.warn("The previous storage connection could not be closed after migration; the new backend remains active.", e);
        } finally {
            finishMigrationState();
            new java.util.ArrayList<>(pendingGuildDeletes).forEach(this::queueGuildDelete);
        }
    }

    /** Reopens the existing writer after a failed migration attempt. */
    public void abortMigration() {
        finishMigrationState();
        if (database != null) new java.util.ArrayList<>(pendingGuildDeletes).forEach(this::queueGuildDelete);
    }

    private void finishMigrationState() {
        try {
            migrationLifecycle.finish();
        } finally {
            if (guildHandler != null) guildHandler.setMigrating(false);
        }
    }

    private void awaitMigrationCompletion() {
        migrationLifecycle.await();
    }

    /** Captures and queues a deferred full save on the server thread after a migration. */
    public void flushDeferredSnapshot() {
        if (!deferredSnapshotRequired.compareAndSet(true, false)) return;
        if (database == null || guildHandler == null || arenaHandler == null
                || challengeHandler == null || cooldownHandler == null) {
            deferredSnapshotRequired.set(true);
            return;
        }
        try {
            PersistenceSnapshot snapshot = capturePersistenceSnapshot();
            if (!persistenceWriter.trySubmit(() -> writeSnapshot(snapshot, database, true))) {
                deferredSnapshotRequired.set(true);
            }
        } catch (RuntimeException e) {
            deferredSnapshotRequired.set(true);
            LoggingUtils.severe("An error occurred while capturing deferred plugin data after storage migration.", e);
        }
    }

    private void writeSnapshot(PersistenceSnapshot snapshot, DatabaseAdapter target, boolean includeCooldowns) {
        try {
            snapshot.writeTo(target, includeCooldowns);
            pendingGuildDeletes.removeAll(snapshot.getGuildDeletes());
        } catch (IOException e) {
            LoggingUtils.severe("An asynchronous persistence snapshot failed; the next save will retry current state.", e);
            throw new PersistenceTaskException(e);
        }
    }

    private static final class PersistenceTaskException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private PersistenceTaskException(IOException cause) {
            super(cause);
        }
    }

    /**
     * Resolves the configured autosave interval into a period Bukkit will accept.
     *
     * <p>{@code scheduleSyncRepeatingTask} rejects a non-positive period, and {@code 0} is a
     * natural thing to write to mean "only on shutdown". A large interval also overflows the
     * {@code int} tick count. Both used to escape {@link #onEnable()} as a stack trace that never
     * named the config key.
     *
     * @return the autosave period in ticks, always positive
     */
    private long resolveSaveIntervalTicks() {
        final int configuredMinutes = settingsHandler.getMainConf().getProperty(StorageSettings.SAVE_INTERVAL);

        if (configuredMinutes < MINIMUM_SAVE_INTERVAL_MINUTES) {
            LoggingUtils.warn("storage.save-interval must be at least " + MINIMUM_SAVE_INTERVAL_MINUTES
                    + " (found " + configuredMinutes + "). Falling back to " + MINIMUM_SAVE_INTERVAL_MINUTES
                    + ". Data is still saved when the server stops.");
        }

        return Math.max((long) configuredMinutes, MINIMUM_SAVE_INTERVAL_MINUTES) * TICKS_PER_MINUTE;
    }

    //todo what about a hook package with a hook manager for these 3 listeners and PlaceholderAPI?

    /**
     * Register optional listeners based off values in the config
     */
    private void optionalListeners() {
        if (settingsHandler.getMainConf().getProperty(HooksSettings.ESSENTIALS)) {
            getServer().getPluginManager().registerEvents(new EssentialsChatListener(guildHandler), this);
        }

        if (settingsHandler.getMainConf().getProperty(HooksSettings.WORLDGUARD)) {
            registerWorldGuardListeners();
        }
    }

    /**
     * Register WorldGuard-backed listeners only when the optional hook is available.
     */
    private void registerWorldGuardListeners() {
        if (!Bukkit.getPluginManager().isPluginEnabled("WorldGuard")) {
            LoggingUtils.warn("WorldGuard hook is enabled in config, but WorldGuard is not installed or enabled. Skipping WorldGuard claim listeners.");
            return;
        }

        final WorldGuardWrapper wrapper;
        try {
            wrapper = WorldGuardWrapper.getInstance();
        } catch (RuntimeException | LinkageError e) {
            LoggingUtils.warn("WorldGuard hook is enabled, but WorldGuardWrapper could not initialize. Skipping WorldGuard claim listeners.", e);
            return;
        }

        if (wrapper == null) {
            LoggingUtils.warn("WorldGuard hook is enabled, but WorldGuardWrapper returned no instance. Skipping WorldGuard claim listeners.");
            return;
        }

        getServer().getPluginManager().registerEvents(new WorldGuardListener(guildHandler, wrapper), this);
        getServer().getPluginManager().registerEvents(new ClaimSignListener(this, settingsHandler.getMainConf(), guildHandler, wrapper), this);
    }

    /**
     * Used to create a new chain of commands
     *
     * @param <T> the type
     * @return chain
     */
    public static <T> TaskChain<T> newChain() {
        return taskChainFactory.newChain();
    }

    /**
     * Used to create new shared chain of commands
     *
     * @param name the name of the chain
     * @param <T>  the type of chain
     * @return shared chain
     */
    public static <T> TaskChain<T> newSharedChain(String name) {
        return taskChainFactory.newSharedChain(name);
    }

    public ACFHandler getAcfHandler() {
        return this.acfHandler;
    }

    public GuildHandler getGuildHandler() {
        return this.guildHandler;
    }

    public CooldownHandler getCooldownHandler() {
        return this.cooldownHandler;
    }

    public ArenaHandler getArenaHandler() {
        return this.arenaHandler;
    }

    public ChallengeHandler getChallengeHandler() {
        return this.challengeHandler;
    }

    public DatabaseAdapter getDatabase() {
        return this.database;
    }

    public void setDatabase(DatabaseAdapter database) {
        this.database = database;
    }

    public SettingsHandler getSettingsHandler() {
        return this.settingsHandler;
    }

    public PaperCommandManager getCommandManager() {
        return this.commandManager;
    }

    public ActionHandler getActionHandler() {
        return this.actionHandler;
    }

    public GUIHandler getGuiHandler() {
        return this.guiHandler;
    }

    public Economy getEconomy() {
        return this.economy;
    }

    public Permission getPermissions() {
        return this.permissions;
    }

    public BukkitAudiences getAdventure() {
        return adventure;
    }

    public ChatListener getChatListener() {
        return chatListener;
    }
}
