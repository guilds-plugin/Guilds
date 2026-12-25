package me.glaremasters.guilds.guild;

import ch.jalu.configme.SettingsManager;
import com.cryptomorin.xseries.XMaterial;
import co.aikar.commands.ACFBukkitUtil;
import co.aikar.commands.ACFUtil;
import co.aikar.commands.PaperCommandManager;
import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.api.events.GuildJoinEvent;
import me.glaremasters.guilds.configuration.sections.GuildSettings;
import me.glaremasters.guilds.configuration.sections.GuildVaultSettings;
import me.glaremasters.guilds.configuration.sections.PluginSettings;
import me.glaremasters.guilds.configuration.sections.TicketSettings;
import me.glaremasters.guilds.exceptions.ExpectationNotMet;
import me.glaremasters.guilds.messages.Messages;
import me.glaremasters.guilds.utils.ClaimUtils;
import me.glaremasters.guilds.utils.ItemBuilder;
import me.glaremasters.guilds.utils.LoggingUtils;
import me.glaremasters.guilds.utils.PlayerUtils;
import me.glaremasters.guilds.utils.Serialization;
import me.glaremasters.guilds.utils.StringUtils;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.codemc.worldguardwrapper.WorldGuardWrapper;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class GuildHandler {

    /**
     * Shared chain serialising every asynchronous Vault permission write. Separate chains run
     * concurrently on the taskchain cached thread pool, so back-to-back writes (add then
     * remove for the same node, or two tier upgrades) could land in the wrong order and leave
     * stale nodes behind. One named shared chain executes strictly in submission order.
     */
    private static final String VAULT_PERM_CHAIN = "vault-permissions";

    private final Guilds guildsPlugin;
    private final SettingsManager settingsManager;
    private final Map<UUID, Guild> guilds = Collections.synchronizedMap(new HashMap<>());
    private final GuildRankingCache rankingCache = new GuildRankingCache(() -> guilds.values());
    private final List<GuildRole> roles = new ArrayList<>();
    private final List<GuildTier> tiers = new ArrayList<>();
    private final List<Player> spies = new ArrayList<>();

    private final Map<Guild, List<Inventory>> vaults = new HashMap<>();
    private final List<Player> opened = new ArrayList<>();

    private final Map<UUID, String> lookupCache = new HashMap<>();
    private final Map<UUID, UUID> memberCache = new HashMap<>();

    private volatile boolean migrating = false;
    public boolean papi = false;

    //as well as guild permissions from tiers using permission field and tiers list.

    public GuildHandler(Guilds guildsPlugin, SettingsManager settingsManager) {
        this.guildsPlugin = guildsPlugin;
        this.settingsManager = settingsManager;

        loadRoles();
        loadTiers();
        try {
            loadGuilds();
        } catch (IOException e) {
            LoggingUtils.severe("An error occurred while loading guild data.", e);
        }
    }

    GuildHandler(SettingsManager settingsManager) {
        this.guildsPlugin = null;
        this.settingsManager = settingsManager;
    }

    /**
     * Loads all guilds from the database and sets the necessary data for each guild and member.
     *
     * @throws IOException if there is an error while loading guilds from the database.
     */
    private void loadGuilds() throws IOException {
        final List<Guild> loaded = guildsPlugin.getDatabase().getGuildAdapter().getAllGuilds();
        loaded.forEach(guild -> guilds.put(guild.getId(), guild));

        // Loop through each guild and set the data needed
        for (Guild guild : guilds.values()) {
            // Create the vault cache
            createVaultCache(guild);
            // A guild whose tier could not be resolved when it was last saved has a null tier.
            // Gson omits null fields, so the tier key is missing from the stored JSON entirely.
            // Reading through it here would throw and take the whole plugin down at startup, so
            // put the guild back on the lowest tier and say so.
            if (guild.getTier() == null) {
                guild.setTier(getLowestGuildTier());
                LoggingUtils.severe("The guild (" + guild.getName() + ") had no tier saved. To prevent issues, they've been automatically set to the lowest tier level on the server.");
            }
            // Create a temp tier object for the guild
            GuildTier tier = getGuildTier(guild.getTier().getLevel());
            if (tier != null) {
                // Set the tier object
                guild.setTier(tier);
            } else {
                guild.setTier(getLowestGuildTier());
                LoggingUtils.severe("The guild (" + guild.getName() + ") had a tier level that doesn't exist on the server anymore. To prevent issues, they've been automatically set the the lowest tier level on the server.");
            }
            // Check creation date
            if (guild.getCreationDate() == 0) {
                guild.setCreationDate(System.currentTimeMillis());
            }
            // Loop through each member.
            for (GuildMember member : guild.getMembers()) {
                // Create a temp role
                GuildRole role = getGuildRole(member.getRole().getLevel());
                if (role != null) {
                    // Set each member to their role
                    member.setRole(role);
                } else {
                    member.setRole(getLowestGuildRole());
                    LoggingUtils.severe("The player (" + member.getName() + ") had a role level that doesn't exist on the server anymore. To prevent issues, they've been automatically set the the lowest role level on the server.");
                }
                addToMemberCache(member.getUuid(), guild.getId());
            }
        }
    }


    /**
     * Loads all the guild roles from the configuration file and adds them to the list of roles.
     *
     * The method uses a YAML configuration file located at 'roles.yml' within the plugin's data folder.
     *
     * Each role is defined within a configuration section named "roles". The method loops through each
     * role section and parses the role's name, permission node, and level. It then creates a new
     * {@link GuildRole} object and adds it to the list of roles.
     *
     * In addition, the method also sets the permissions for each role based on the values within the role's
     * permissions section. The permissions section should contain a boolean value for each of the
     * {@link GuildRolePerm} values.
     */
    private void loadRoles() {
        final YamlConfiguration conf = YamlConfiguration.loadConfiguration(new File(guildsPlugin.getDataFolder(), "roles.yml"));
        final ConfigurationSection roleSec = conf.getConfigurationSection("roles");

        for (String s : roleSec.getKeys(false)) {
            final String path = s + ".permissions.";
            final String name = roleSec.getString(s + ".name");
            final String perm = roleSec.getString(s + ".permission-node");
            final int level = Integer.parseInt(s);

            final GuildRole role = new GuildRole(name, perm, level);

            for (GuildRolePerm rolePerm : GuildRolePerm.values()) {
                final String valuePath = path + rolePermissionKey(rolePerm);
                if (roleSec.getBoolean(valuePath)) {
                    role.addPerm(rolePerm);
                }
            }
            this.roles.add(role);
        }
    }

    /**
     * Derives the {@code roles.yml} key suffix for a single role permission.
     *
     * <p>Lowercases with {@link Locale#ROOT} rather than the default locale: on a Turkish-locale JVM
     * {@code toLowerCase()} turns {@code "I"} into a dotless {@code "\u0131"}, so {@code INITIATE_WAR}
     * was looked up as {@code roles.0.permissions.\u0131n\u0131tate-war}. No such key exists, so the
     * permission was silently never granted to any role. {@code /guild war accept|challenge|deny}
     * then rejected every player with an invalid-permission error and the defender list came back
     * empty. The plugin ships a {@code tr-TR.yml}, so Turkish servers are a supported audience.
     *
     * @param rolePerm the permission to derive a key for
     * @return the lowercased, dash-separated key suffix, for example {@code initiate-war}
     */
    static String rolePermissionKey(@NotNull final GuildRolePerm rolePerm) {
        return rolePerm.name().replace("_", "-").toLowerCase(Locale.ROOT);
    }

    /**
     * Load all guild tiers from the tiers.yml file and populate the [tiers] list with the data.
     */
    private void loadTiers() {
        final YamlConfiguration conf = YamlConfiguration.loadConfiguration(new File(guildsPlugin.getDataFolder(), "tiers.yml"));
        final ConfigurationSection tierSec = conf.getConfigurationSection("tiers.list");

        for (String key : tierSec.getKeys(false)) {
            tiers.add(GuildTier.builder()
                    .level(tierSec.getInt(key + ".level"))
                    .name(tierSec.getString(key + ".name"))
                    .cost(tierSec.getDouble(key + ".cost", 1000))
                    .maxMembers(tierSec.getInt(key + ".max-members", 10))
                    .vaultAmount(tierSec.getInt(key + ".vault-amount", 1))
                    .mobXpMultiplier(tierSec.getDouble(key + ".mob-xp-multiplier", 1.0))
                    .damageMultiplier(tierSec.getDouble(key + ".damage-multiplier", 1.0))
                    .maxBankBalance(tierSec.getDouble(key + ".max-bank-balance", 10000))
                    .membersToRankup(tierSec.getInt(key + ".members-to-rankup", 5))
                    .maxAllies(tierSec.getInt(key + ".max-allies", 10))
                    .useBuffs(tierSec.getBoolean(key + ".use-buffs", true))
                    .permissions(tierSec.getStringList(key + ".permissions"))
                    .build());
        }

        warnAboutSuspiciousTiers();
    }

    /**
     * Warns about a tier ladder that is likely a typo. Deliberately does not prevent the plugin
     * from starting: an owner with an odd ladder should still get a working server, and refusing
     * to load would be a worse outcome than the problem being reported.
     */
    private void warnAboutSuspiciousTiers() {
        if (tiers.isEmpty()) {
            LoggingUtils.severe("No guild tiers were loaded from tiers.yml. Every guild will be treated as being at the top tier.");
            return;
        }

        final Set<Integer> levels = tiers.stream().map(GuildTier::getLevel).collect(Collectors.toSet());
        if (levels.size() != tiers.size()) {
            LoggingUtils.severe("tiers.yml contains more than one tier with the same level: "
                    + tiers.stream().map(GuildTier::getLevel).collect(Collectors.toList())
                    + ". Guilds upgrade to the first tier loaded for a level, so the others are unreachable. "
                    + "Give every tier a distinct level.");
        }
    }

    /**
     * Saves the data of all guilds to the database.
     *
     * This method saves the data of all guilds to the database, including their vault cache. The method iterates through
     * the `guilds` list and calls the `saveVaultCache` method for each guild to save their vault cache. After that, the
     * `saveGuilds` method of the database's `GuildAdapter` is called to save all guilds to the database.
     *
     * @throws IOException if an I/O error occurs during the save process.
     */
    public void saveData() throws IOException {
        guildsPlugin.getDatabase().getGuildAdapter().saveGuildRecords(captureSerializedGuilds());
    }

    /** Captures each guild, including its Bukkit vault inventories, on the caller's thread. */
    public Map<String, String> captureSerializedGuilds() {
        Map<String, String> records = new LinkedHashMap<>();
        for (Guild guild : guilds.values()) {
            records.put(guild.getId().toString(), captureSerializedGuild(guild));
        }
        return records;
    }

    /** Serializes one guild after copying its cached Bukkit inventories into the stored format. */
    public String captureSerializedGuild(@NotNull Guild guild) {
        saveVaultCache(guild);
        return Guilds.getGson().toJson(guild, Guild.class);
    }


    /**
     * Adds the specified [guild] to the list of guilds.
     *
     * @param guild the guild being added
     * @throws NullPointerException if the specified [guild] is null
     */
    public void addGuild(@NotNull Guild guild) {
        guilds.put(guild.getId(), guild);
        createVaultCache(guild);
    }

    /**
     * Removes a [guild] from the list and deletes it from the database.
     *
     * @param guild the guild to remove
     */
    public void removeGuild(@NotNull Guild guild) {
        vaults.remove(guild);
        guild.getMembers().forEach(member -> {
            removeFromMemberCache(member.getUuid());
            removeFromChat(member.getUuid());
        });
        guilds.remove(guild.getId());

        guildsPlugin.enqueueGuildDelete(guild.getId().toString());
    }

    /**
     * Retrieves a [guild] by its name.
     *
     * @param name the name of the guild to retrieve
     * @return the guild with the given name, or {@code null} if no such guild exists
     */
    @Nullable public Guild getGuild(@NotNull String name) {
        return guilds.values().stream().filter(guild -> ACFBukkitUtil.removeColors(guild.getName()).equals(name)).findFirst().orElse(null);
    }

    /**
     * Retrieve the guild of an offline player.
     *
     * @param p the offline player whose guild is being retrieved.
     * @return the guild object of the player, or null if the player is not in a guild.
     */
    @Nullable public Guild getGuild(@NotNull OfflinePlayer p) {
        return getGuildByPlayerId(p.getUniqueId());
    }

    /**
     * Returns the guild object corresponding to the given UUID.
     *
     * @param uuid the UUID of the guild to retrieve
     * @return the guild object with the given UUID, or null if no guild with the given UUID is found
     */
    @Nullable public Guild getGuild(@NotNull UUID uuid) {
        return guilds.get(uuid);
    }

    /**
     * Get the guild that a player belongs to by their UUID.
     *
     * @param uuid the UUID of the player
     * @return the guild the player is a member of, or null if the player is not in a guild
     */
    @Nullable public Guild getGuildByPlayerId(@NotNull final UUID uuid) {
        final UUID guildID = memberCache.get(uuid);
        return guildID == null ? null : guilds.get(guildID);
    }

    /**
     * Retrieves the guild that has a matching invite code.
     *
     * @param code the invite code being checked
     * @return the guild that the code belongs to, or null if no such guild exists
     */
    @Nullable public Guild getGuildByCode(@NotNull String code) {
        return guilds.values().stream().filter(guild -> guild.hasInviteCode(code)).findFirst().orElse(null);
    }

    /**
     * Get an instance of the guild member object via their uuid
     *
     * @param uuid the uuid of the player
     * @return the guild member object of the player or null
     */
    @Nullable public GuildMember getGuildMember(@NotNull final UUID uuid) {
        final Guild guild = getGuildByPlayerId(uuid);
        return guild == null ? null : guild.getMember(uuid);
    }

    /**
     * Get a guild's name by it's IDd
     *
     * @param uuid the input ID
     * @return the output guild
     */
    @Nullable public String getNameById(@NotNull UUID uuid) {
        final Guild guild = getGuild(uuid);
        return guild == null ? null : ACFBukkitUtil.removeColors(guild.getName());
    }

    /**
     * Retrieve a GuildTier object by level.
     *
     * @param level the level of the tier
     * @return the GuildTier object if found, or null if not found.
     */
    @Nullable public GuildTier getGuildTier(int level) {
        return tiers.stream().filter(tier -> tier.getLevel() == level).findFirst().orElse(null);
    }

    /**
     * Retrieve a guild role by level
     *
     * @param level the level of the role
     * @return the role object if found
     */
    @Nullable public GuildRole getGuildRole(int level) {
        return roles.stream().filter(guildRole -> guildRole.getLevel() == level).findFirst().orElse(null);
    }

    /**
     * Adds an ally to both guilds
     *
     * @param guild       the guild to ally
     * @param targetGuild the other guild to ally
     */
    public void addAlly(Guild guild, Guild targetGuild) {
        guild.addAlly(targetGuild);
        targetGuild.addAlly(guild);
        removePendingAlly(guild, targetGuild);
    }

    /**
     * Simple method to check if two guilds are allies
     *
     * @param guild  the first guild
     * @param target the second guild
     * @return allies or not
     */
    public boolean isAlly(Guild guild, Guild target) {
        return guild.getAllies().contains(target.getId());
    }

    /**
     * Check if two players are allies.
     *
     * @param player the first player
     * @param target the second player
     * @return true if the players are allies, false otherwise
     */
    public boolean isAlly(Player player, Player target) {
        Guild pGuild = getGuild(player);
        Guild tGuild = getGuild(target);
        if (pGuild == null || tGuild == null)
            return false;
        return pGuild.getAllies().contains(tGuild.getId());
    }

    /**
     * Check if two players are in the same guild or not.
     *
     * @param player the first player to check.
     * @param target the second player to check.
     * @return true if both players are in the same guild, false otherwise.
     */
    public boolean isSameGuild(@NotNull final Player player, @NotNull final Player target) {
        final Guild playerGuild = getGuild(player);
        final Guild targetGuild = getGuild(target);
        if (playerGuild == null || targetGuild == null) {
            return false;
        }
        return playerGuild.getId().equals(targetGuild.getId());
    }

    /**
     * Compare two guilds to see if they are the same.
     *
     * @param g1 the first guild to compare
     * @param g2 the second guild to compare
     * @return true if the two guilds have the same ID, false otherwise
     */
    public boolean isSameGuild(@NotNull final Guild g1, @NotNull final Guild g2) {
        return g1.getId().equals(g2.getId());
    }


    /**
     * Removes an ally of a guild.
     *
     * @param guild the guild whose ally is being removed
     * @param targetGuild the ally guild being removed
     */
    public void removeAlly(@NotNull final Guild guild, @NotNull final Guild targetGuild) {
        guild.removeAlly(targetGuild);
        targetGuild.removeAlly(guild);
    }

    /**
     * Adds a pending ally
     *
     * @param guild       the first pending guild
     * @param targetGuild the second pending guild
     */
    public void addPendingAlly(Guild guild, Guild targetGuild) {
        guild.addPendingAlly(targetGuild);
        targetGuild.addPendingAlly(guild);
    }

    /**
     * Removes a pending ally
     *
     * @param guild       the first pending guild
     * @param targetGuild the second pending guild
     */
    public void removePendingAlly(Guild guild, Guild targetGuild) {
        guild.removePendingAlly(targetGuild);
        targetGuild.removePendingAlly(guild);
    }

    /**
     * Returns the amount of guilds existing
     *
     * @return an integer of size.
     */
    public int getGuildsSize() {
        return guilds.size();
    }

    /**
     * Returns the highest tier level configured in tiers.yml.
     *
     * <p>This used to return {@code tiers.size()}, the number of tiers. The two are only equal
     * while the levels happen to be numbered 1..N, so the old value disagreed with
     * {@link #getGuildTier(int)} the moment an owner deleted or renumbered a tier.
     *
     * @return the highest configured tier level, or 0 if no tiers are loaded
     */
    public int getMaxTierLevel() {
        return tiers.stream().mapToInt(GuildTier::getLevel).max().orElse(0);
    }

    /**
     * Returns the tier a guild would move to next, or null when it is already at the top.
     *
     * <p>The next tier is the lowest tier <em>above</em> the guild's current level, not the tier
     * numbered exactly one higher. That keeps a ladder with a gap in it usable: with levels
     * 1, 2, 4 and 5 a guild on 2 moves to 4. It also means {@link #upgradeTier(Guild)} can no
     * longer be handed a level that does not exist and store null.
     *
     * @param guild the guild to check
     * @return the tier above the guild's current one, or null if there is none
     */
    @Nullable public GuildTier getNextGuildTier(@NotNull Guild guild) {
        return nextTierAbove(tiers, guild.getTier().getLevel());
    }

    /**
     * Finds the lowest tier above the given level.
     *
     * @param tiers the configured tiers
     * @param currentLevel the level to look above
     * @return the next tier, or null if the level is already the highest
     */
    @Nullable static GuildTier nextTierAbove(@NotNull List<GuildTier> tiers, int currentLevel) {
        return tiers.stream()
                .filter(tier -> tier.getLevel() > currentLevel)
                .min((a, b) -> Integer.compare(a.getLevel(), b.getLevel()))
                .orElse(null);
    }

    /**
     * Checks if a guild has reached the maximum tier level.
     *
     * <p>Derived from {@link #getNextGuildTier(Guild)} so this and the upgrade path can never
     * disagree about whether a guild may upgrade.
     *
     * @param guild the guild to check
     * @return true if the guild has reached the maximum tier level, false otherwise
     */
    public boolean isMaxTier(Guild guild) {
        return getNextGuildTier(guild) == null;
    }

    /**
     * Retrieves the lowest role in the guild hierarchy.
     *
     * @return the lowest role in the hierarchy
     */
    public GuildRole getLowestGuildRole() {
        return roles.get(roles.size() - 1);
    }

    /**
     * Returns the lowest guild tier.
     *
     * @return The lowest guild tier object.
     */
    public GuildTier getLowestGuildTier() {
        return tiers.get(0);
    }

    /**
     * Upgrades the tier of a guild to the next tier above its current one.
     *
     * <p>Refuses and logs when the guild is already at the top. This previously did
     * {@code getGuildTier(level + 1)}, which returns null whenever that exact level is absent, and
     * then assigned the null to the guild. Gson omits null fields, so the tier vanished from the
     * saved JSON and the guild could not be loaded again.
     *
     * @param guild the guild whose tier will be upgraded
     */
    public void upgradeTier(Guild guild) {
        final GuildTier next = getNextGuildTier(guild);
        if (next == null) {
            LoggingUtils.warn("Guild " + guild.getId() + " is already at the highest tier (level "
                    + guild.getTier().getLevel() + "). The upgrade was ignored.");
            return;
        }
        guild.setTier(next);
    }

    /**
     * Returns a list of the names of all the guilds that an offline player has been invited to.
     *
     * @param player the offline player
     * @return a list of the names of the invited guilds, or an empty list if the player has not been invited to any guilds
     */
    public List<String> getInvitedGuilds(OfflinePlayer player) {
        return guilds.values().stream().filter(guild -> guild.getInvitedMembers().contains(player.getUniqueId())).map(Guild::getName).map(ACFBukkitUtil::removeColors).collect(Collectors.toList());
    }

    /**
     * Returns a string list of the name of all guilds on the server
     *
     * @return a string list of guild names
     */
    public List<String> getGuildNames() {
        return guilds.values().stream().map(Guild::getName).map(ACFBukkitUtil::removeColors).collect(Collectors.toList());
    }

    /**
     * Creates a cache of the vaults of a guild
     *
     * @param guild the guild for which to create the cache
     */
    private void createVaultCache(@NotNull final Guild guild) {
        final List<Inventory> vaults = new ArrayList<>();
        if (guild.getVaults() == null) {
            return;
        }
        // Deserialize the vaults and add them to the list
        guild.getVaults().forEach(v -> {
            try {
                Inventory vault = Serialization.deserializeInventory(v, settingsManager);
                if (vault == null) {
                    LoggingUtils.warn("Unable to deserialize a vault inventory for guild " + guild.getId() + ". The invalid vault entry will be skipped.");
                    return;
                }
                vaults.add(vault);
            } catch (InvalidConfigurationException e) {
                LoggingUtils.warn("Unable to deserialize a vault inventory for guild " + guild.getId() + ". The invalid vault entry will be skipped.", e);
            }
        });
        // Add the guild's vaults to the cache
        this.vaults.put(guild, vaults);
    }

    /**
     * Save the cached inventories of the vaults belonging to a guild.
     *
     * @param guild The guild whose vaults are being saved.
     */
    private void saveVaultCache(@NotNull final Guild guild) {
        final List<String> vaults = new ArrayList<>();
        if (guild.getVaults() == null) return;
        // Serialize the inventory objects in the cache and add them to a list.
        this.vaults.get(guild).forEach(v -> vaults.add(Serialization.serializeInventory(v)));
        if (vaults.size() != guild.getVaults().size()) {
            LoggingUtils.warn("Not every vault inventory of guild " + guild.getId() + " could be serialized. The stored vaults will be left untouched to avoid losing items.");
            return;
        }
        // Set the serialized inventory data to the guild's vaults list.
        guild.setVaults(vaults);
    }

    /**
     * Get the inventory of a specified guild vault.
     *
     * @param guild The guild which owns the vault.
     * @param vault The number of the vault to be opened.
     * @return The inventory of the specified guild vault.
     */
    public Inventory getGuildVault(Guild guild, int vault) {
        return vaults.get(guild).get(vault - 1);
    }

    /**
     * Checks if a player is a spy.
     *
     * @param player the player being checked
     * @return {@code true} if the player is a spy, {@code false} otherwise
     */
    public boolean isSpy(@NotNull final Player player) {
        return spies.contains(player);
    }

    /**
     * Add a player to the list of spies.
     * A spy is a player who is able to see messages and events from all guilds, regardless of their membership status.
     *
     * @param manager the PaperCommandManager instance to use for sending feedback to the player
     * @param player the player being added as a spy
     */
    private void addSpy(PaperCommandManager manager, Player player) {
        spies.add(player);
        manager.getCommandIssuer(player).sendInfo(Messages.ADMIN__SPY_ON);
    }

    /**
     * Removes a player from the list of spies.
     *
     * @param manager the PaperCommandManager instance
     * @param player the player being removed from the list of spies
     */
    public void removeSpy(PaperCommandManager manager, Player player) {
        spies.remove(player);
        manager.getCommandIssuer(player).sendInfo(Messages.ADMIN__SPY_OFF);
    }

    /**
     * Toggles the spy mode of a player, which allows them to spy on guild chats.
     *
     * @param manager the command manager for sending messages to the player
     * @param player the player whose spy mode is being toggled
     */
    public void toggleSpy(PaperCommandManager manager, Player player) {
        if (isSpy(player)) {
            removeSpy(manager, player);
        } else {
            addSpy(manager, player);
        }
    }

    /**
     * Removes a player from the list of spies and the chat map when they log out of the server.
     *
     * @param player the player being removed
     */
    public void chatLogout(Player player) {
        spies.remove(player);
        guildsPlugin.getChatListener().getPlayerChatMap().remove(player.getUniqueId());
    }

    /**
     * Clear both lists
     */
    public void chatLogout() {
        spies.clear();
        guildsPlugin.getChatListener().getPlayerChatMap().clear();
    }

    /**
     * Checks if a player has any pending guild invites and sends them a message with the list of guilds they have been invited to.
     *
     * @param manager the command manager
     * @param player  the player to check for invites
     */
    public void checkInvites(PaperCommandManager manager, Player player) {
        List<String> list = getInvitedGuilds(player);

        if (list.isEmpty()) {
            manager.getCommandIssuer(player).sendInfo(Messages.ERROR__NO_PENDING_INVITES);
            return;
        }

        manager.getCommandIssuer(player).sendInfo(Messages.PENDING__INVITES, "{number}", String.valueOf(list.size()), "{guilds}", String.join(",", list));
    }

    /**
     * Checks whether a guild satisfies the member requirement to upgrade to the next tier.
     *
     * @param guild the guild to be checked
     * @return true if the guild's member count is less than the required amount for the current tier, false otherwise
     */
    public boolean memberCheck(Guild guild) {
        GuildTier tier = guild.getTier();
        return tier.getMembersToRankup() != 0 && guild.getMembers().size() < tier.getMembersToRankup();
    }

    /**
     * Check if the input name for a guild is valid.
     *
     * @param name            the name input to be checked
     * @param settingsManager the settings manager to retrieve name requirements from
     * @return true if the name is valid, false otherwise
     */
    public boolean nameCheck(String name, SettingsManager settingsManager) {
        String regex = settingsManager.getProperty(GuildSettings.NAME_REQUIREMENTS);
        if (!settingsManager.getProperty(GuildSettings.INCLUDE_COLOR_CODES)) {
            // Remove color codes if they are not allowed
            String tmp = StringUtils.color(name);
            return ChatColor.stripColor(tmp).matches(regex);
        }
        return name.matches(regex);
    }

    /**
     * Checks if a prefix is valid or not based on guild settings.
     *
     * @param name the prefix to be checked
     * @param settingsManager the guild settings manager
     * @return true if the prefix is valid, false otherwise
     */
    public boolean prefixCheck(String name, SettingsManager settingsManager) {
        String regex = settingsManager.getProperty(GuildSettings.PREFIX_REQUIREMENTS);
        if (!settingsManager.getProperty(GuildSettings.INCLUDE_COLOR_CODES)) {
            String tmp = StringUtils.color(name);
            return ChatColor.stripColor(tmp).matches(regex);
        }
        return name.matches(regex);
    }

    /**
     * Check if a word is in the blacklist or not
     *
     * @param name            name to check
     * @param settingsManager settings manager
     * @return blacklisted or not
     */
    public boolean blacklistCheck(String name, SettingsManager settingsManager) {
        if (settingsManager.getProperty(GuildSettings.BLACKLIST_SENSITIVE))
            return settingsManager.getProperty(GuildSettings.BLACKLIST_WORDS).stream().anyMatch(s -> name.contains(s.toLowerCase(Locale.ROOT)));
        else
            return settingsManager.getProperty(GuildSettings.BLACKLIST_WORDS).stream().anyMatch(s -> s.equalsIgnoreCase(name));
    }

    /**
     * Check if a guild has a specific vault unlocked
     *
     * @param vault the vault being opened
     * @param guild the guild opening the vault
     * @return if they can open it or not
     */
    public boolean hasVaultUnlocked(int vault, Guild guild) {
        return vault <= getGuildTier(guild.getTier().getLevel()).getVaultAmount();
    }

    /**
     * Method to create new vault
     *
     * @param settingsManager settings manager
     * @return new vault
     */
    public Inventory createNewVault(SettingsManager settingsManager) {
        return Bukkit.createInventory(null, 54, StringUtils.color(settingsManager.getProperty(GuildVaultSettings.VAULT_NAME)));
    }

    /**
     * Get a list of the online members that can invite people
     *
     * @param guild the guild to check
     * @return list of online members
     */
    public List<Player> getOnlineInviters(Guild guild) {
        List<Player> inviters = new ArrayList<>();
        for (GuildMember member : guild.getMembers()) {
            if (!member.getRole().hasPerm(GuildRolePerm.INVITE)) continue;
            Player player = Bukkit.getPlayer(member.getUuid());
            if (player != null) inviters.add(player);
        }
        return inviters;
    }

    /**
     * Simple method to inform all online inviters that someone wants to join
     *
     * @param guild          guild to be requested
     * @param commandManager command manager
     * @param player         player requesting
     */
    public void pingOnlineInviters(Guild guild, PaperCommandManager commandManager, Player player) {
        getOnlineInviters(guild).forEach(m -> commandManager.getCommandIssuer(m).sendInfo(Messages.REQUEST__INCOMING_REQUEST, "{player}", player.getName()));
    }

    /**
     * Create a guild upgrade ticket
     *
     * @param settingsManager the settings manager
     * @param amount          the amount of tickets to give
     * @return the guild upgrade ticket
     */
    public ItemStack getUpgradeTicket(SettingsManager settingsManager, int amount) {
        ItemBuilder builder = new ItemBuilder(resolveTicketMaterial(settingsManager));
        builder.setAmount(amount);
        builder.setName(StringUtils.color(settingsManager.getProperty(TicketSettings.TICKET_NAME)));
        builder.setLore(settingsManager.getProperty(TicketSettings.TICKET_LORE).stream().map(StringUtils::color).collect(Collectors.toList()));
        return builder.build();
    }

    /**
     * Check the guild ticket itemstack
     *
     * @param settingsManager settings manager
     * @return the itemstack
     */
    public ItemStack matchTicket(SettingsManager settingsManager) {
        ItemBuilder builder = new ItemBuilder(resolveTicketMaterial(settingsManager));
        builder.setAmount(1);
        builder.setName(StringUtils.color(settingsManager.getProperty(TicketSettings.TICKET_NAME)));
        builder.setLore(settingsManager.getProperty(TicketSettings.TICKET_LORE).stream().map(StringUtils::color).collect(Collectors.toList()));
        return builder.build();
    }

    /**
     * Resolve the configured ticket material safely across Bukkit versions.
     *
     * @param settingsManager settings manager
     * @return configured material or PAPER if invalid
     */
    private Material resolveTicketMaterial(SettingsManager settingsManager) {
        final String rawMaterial = settingsManager.getProperty(TicketSettings.TICKET_MATERIAL);
        if (rawMaterial != null && !rawMaterial.trim().isEmpty()) {
            final Optional<XMaterial> matchedMaterial = XMaterial.matchXMaterial(rawMaterial.trim());

            if (matchedMaterial.isPresent()) {
                final Material material = matchedMaterial.get().get();
                if (material != null && new ItemStack(material).getItemMeta() != null) {
                    return material;
                }
            }
        }

        LoggingUtils.warn("Invalid or non-item ticket material configured at tickets.material: '" + rawMaterial + "'. Falling back to PAPER.");
        return Material.PAPER;
    }

    /**
     * Simple method to check if a guild is full or not
     *
     * @return full or not
     */
    public boolean checkIfFull(Guild guild) {
        return guild.getSize() >= getGuildTier(guild.getTier().getLevel()).getMaxMembers();
    }

    /**
     * Removes a set of permissions from a player
     * @param permission vault permissions
     * @param offlinePlayer the player to modify
     * @param nodes the permission nodes to remove
     */
    public void removePerms(final Permission permission, final OfflinePlayer offlinePlayer, final List<String> nodes) {
        if (settingsManager.getProperty(PluginSettings.RUN_VAULT_ASYNC)) {
            Guilds.newSharedChain(VAULT_PERM_CHAIN).async(() -> removePermsNow(permission, offlinePlayer, nodes)).execute();
        } else {
            removePermsNow(permission, offlinePlayer, nodes);
        }
    }

    /**
     * Adds a set of permissions to a player
     * @param permission vault permissions
     * @param offlinePlayer the player to modify
     * @param nodes the permission nodes to add
     */
    public void addPerms(final Permission permission, final OfflinePlayer offlinePlayer, final List<String> nodes) {
        if (settingsManager.getProperty(PluginSettings.RUN_VAULT_ASYNC)) {
            Guilds.newSharedChain(VAULT_PERM_CHAIN).async(() -> addPermsNow(permission, offlinePlayer, nodes)).execute();
        } else {
            addPermsNow(permission, offlinePlayer, nodes);
        }
    }

    /**
     * The body of {@link #removePerms}, with the dispatch to the executor already done.
     *
     * <p>Kept separate so {@link #applyTierPerms} can run several writes for one player in a single
     * task, in a known order, rather than handing each one to the executor on its own.
     *
     * @param permission vault permissions
     * @param offlinePlayer the player to modify
     * @param nodes the permission nodes to remove
     */
    private static void removePermsNow(final Permission permission, final OfflinePlayer offlinePlayer, final List<String> nodes) {
        for (final String node : nodes) {
            if (!node.equals("")) {
                permission.playerRemove(null, offlinePlayer, node);
            }
        }
    }

    /**
     * The body of {@link #addPerms}, with the dispatch to the executor already done.
     *
     * @param permission vault permissions
     * @param offlinePlayer the player to modify
     * @param nodes the permission nodes to add
     */
    private static void addPermsNow(final Permission permission, final OfflinePlayer offlinePlayer, final List<String> nodes) {
        for (final String node : nodes) {
            if (!node.equals("")) {
                permission.playerAdd(null, offlinePlayer, node);
            }
        }
    }

    /**
     * Moves every member of a guild from the permissions of the tier it is leaving to the
     * permissions of the tier it has just moved onto.
     *
     * <p>This is what the upgrade paths use, and it replaces two calls that used to sit either side
     * of {@link #upgradeTier(Guild)}: {@link #removeGuildPermsFromAll} for the old tier, then
     * {@link #addGuildPermsToAll} for the new one. Both of those go through {@link #addPerms} and
     * {@link #removePerms}, which hand the work to a shared executor while
     * {@code settings.run-vault-async} is on — and it is on by default. Nothing ordered the two
     * dispatches, so the removal could land after the addition and leave the guild without a node
     * the new tier grants. Every tier in the shipped {@code tiers.yml} grants the same placeholder
     * node, so an upgrade from one to the other revoked that node and then re-granted it: a guild
     * master who had just upgraded was refused the very commands the new tier was meant to open,
     * and had to be handed the node through LuckPerms before they worked again.
     *
     * <p>Both halves now run inside one chain, per member, revoke before grant, so the last write
     * to a node is always the grant. The tier being moved onto is read straight off the guild, which
     * is what the old grant call already had in hand, rather than looked up again by level.
     *
     * @param permission vault permissions
     * @param guild the guild whose members to move over
     * @param from the tier the guild is leaving
     */
    public void applyTierPerms(final Permission permission, final Guild guild, final GuildTier from) {
        final List<String> revoke = from.getPermissions();
        final List<String> grant = guild.getTier().getPermissions();
        if (revoke.isEmpty() && grant.isEmpty()) {
            return;
        }
        final List<OfflinePlayer> members = guild.getAllAsPlayers();
        if (settingsManager.getProperty(PluginSettings.RUN_VAULT_ASYNC)) {
            Guilds.newSharedChain(VAULT_PERM_CHAIN).async(() -> members.forEach(member -> applyTierPermsTo(permission, member, revoke, grant))).execute();
        } else {
            members.forEach(member -> applyTierPermsTo(permission, member, revoke, grant));
        }
    }

    /**
     * Revokes the old tier's nodes and then grants the new tier's, for one member, in that order.
     *
     * <p>Order is the whole point: a node both tiers grant is removed and then re-granted, so
     * reversing these two calls drops it.
     *
     * @param permission vault permissions
     * @param member the member to move the permissions of
     * @param revoke the nodes the tier being left granted
     * @param grant the nodes the tier being moved onto grants
     */
    static void applyTierPermsTo(final Permission permission, final OfflinePlayer member, final List<String> revoke, final List<String> grant) {
        removePermsNow(permission, member, revoke);
        addPermsNow(permission, member, grant);
    }

    /**
     * Add guild perms to a specific player
     * @param permission vault permissions
     * @param player the player to modify
     */
    public void addGuildPerms(final Permission permission, final OfflinePlayer player) {
        final Guild guild = getGuild(player);
        if (guild == null) {
            return;
        }
        final GuildTier tier = getGuildTier(guild.getTier().getLevel());
        if (tier.getPermissions().isEmpty()) {
            return;
        }
        addPerms(permission, player, tier.getPermissions());
    }

    /**
     * Remove guild perms from a specific player
     * @param permission vault permissions
     * @param player the player to modify
     */
    public void removeGuildPerms(final Permission permission, final OfflinePlayer player) {
        final Guild guild = getGuild(player);
        if (guild == null) {
            return;
        }
        final GuildTier tier = getGuildTier(guild.getTier().getLevel());
        if (tier.getPermissions().isEmpty()) {
            return;
        }
        removePerms(permission, player, tier.getPermissions());
    }

    /**
     * Adds a role perm to a player
     * @param permission vault permissions
     * @param player the player to modify
     */
    public void addRolePerm(final Permission permission, final OfflinePlayer player) {
        final Guild guild = getGuild(player);
        if (guild == null) {
            return;
        }
        final GuildMember member = guild.getMember(player.getUniqueId());
        final GuildRole role = member.getRole();
        addPerms(permission, player, Collections.singletonList(role.getNode()));
    }

    /**
     * Removes a role perm from a player
     * @param permission vault permissions
     * @param player the player to modify
     */
    public void removeRolePerm(final Permission permission, final OfflinePlayer player) {
        final Guild guild = getGuild(player);
        if (guild == null) {
            return;
        }
        final GuildMember member = guild.getMember(player.getUniqueId());
        final GuildRole role = member.getRole();
        removePerms(permission, player, Collections.singletonList(role.getNode()));
    }

    /**
     * Add all guild permissions to all players in the guild
     * @param permission vault permissions
     * @param guild the guild to modify
     */
    public void addGuildPermsToAll(final Permission permission, final Guild guild) {
        final GuildTier tier = getGuildTier(guild.getTier().getLevel());
        if (tier.getPermissions().isEmpty()) {
            return;
        }
        for (final OfflinePlayer player : guild.getAllAsPlayers()) {
            addPerms(permission, player, tier.getPermissions());
        }
    }

    /**
     * Remove all guild permissions from all players in the guild
     * @param permission vault permissions
     * @param guild the guild to modify
     */
    public void removeGuildPermsFromAll(final Permission permission, final Guild guild) {
        final GuildTier tier = getGuildTier(guild.getTier().getLevel());
        if (tier.getPermissions().isEmpty()) {
            return;
        }
        for (final OfflinePlayer player : guild.getAllAsPlayers()) {
            removePerms(permission, player, tier.getPermissions());
        }
    }

    /**
     * Remove the role permission from all members when the guild is disbanded
     * @param permission the permission to remove
     * @param guild the guild to remove the perms from
     */
    public void removeRolePermsFromAll(final Permission permission, final Guild guild) {
        for (final OfflinePlayer player : guild.getAllAsPlayers()) {
            final GuildRole role = guild.getMember(player.getUniqueId()).getRole();
            removePerms(permission, player, Collections.singletonList(role.getNode()));
        }
    }

    /**
     * Handle inviting player when redeeming a code
     *
     * @param manager command manager
     * @param player  the player redeeming the code
     * @param guild   the guild they are trying to join
     * @param code    the code being redeemed
     */
    public void handleInvite(PaperCommandManager manager, Player player, Guild guild, GuildCode code) {
        if (code.getUses() <= 0)
            ACFUtil.sneaky(new ExpectationNotMet(Messages.CODES__OUT));

        // Same join path as accepting an invite: the event fires before the code is consumed,
        // so a cancelling listener neither joins the player nor eats a use.
        final GuildJoinEvent event = new GuildJoinEvent(player, guild);
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled()) return;

        // A listener may have changed state while handling the event. Re-derive the conditions
        // redemption relied on before a use is consumed, so a revoked or exhausted code, a
        // deleted or filled guild, or a player placed in another guild cannot join anyway.
        if (getGuild(guild.getId()) != guild)
            ACFUtil.sneaky(new ExpectationNotMet(Messages.ERROR__GUILD_NO_EXIST));
        if (getGuild(player) != null)
            ACFUtil.sneaky(new ExpectationNotMet(Messages.ERROR__ALREADY_IN_GUILD));
        if (checkIfFull(guild))
            ACFUtil.sneaky(new ExpectationNotMet(Messages.ACCEPT__GUILD_FULL));
        if (guild.getCode(code.getId()) != code)
            ACFUtil.sneaky(new ExpectationNotMet(Messages.CODES__INVALID_CODE));
        if (code.getUses() <= 0)
            ACFUtil.sneaky(new ExpectationNotMet(Messages.CODES__OUT));

        code.addRedeemer(player);

        guild.addMember(player, this);
        addToMemberCache(player.getUniqueId(), guild.getId());
        addGuildPerms(guildsPlugin.getPermissions(), player);
        addRolePerm(guildsPlugin.getPermissions(), player);

        if (ClaimUtils.isEnabled(settingsManager)) {
            WorldGuardWrapper wrapper = WorldGuardWrapper.getInstance();
            ClaimUtils.getGuildClaim(wrapper, guild).ifPresent(region -> ClaimUtils.addMember(region, player));
        }

        manager.getCommandIssuer(player).sendInfo(Messages.CODES__JOINED, "{guild}", guild.getName());
        guild.sendMessage(manager, Messages.CODES__GUILD_MESSAGE, "{player}", player.getName(), "{creator}", PlayerUtils.getPlayerName(code.getCreator()));
    }

    /**
     * Handle sending code list message to prevent DRY
     *
     * @param commandManager command manager
     * @param player         player to send list to
     * @param codes          list of codes
     */
    public void handleCodeList(PaperCommandManager commandManager, Player player, List<GuildCode> codes) {
        codes.forEach(c -> commandManager.getCommandIssuer(player).sendInfo(Messages.CODES__LIST_ITEM,
                "{code}", c.getId(),
                "{amount}", String.valueOf(c.getUses()),
                "{creator}", PlayerUtils.getPlayerName(c.getCreator())));
    }

    /**
     * Remove a guild from all other guilds allies or pending allies when deleted
     *
     * @param guild the guild to check
     */
    public void removeAlliesOnDelete(Guild guild) {
        List<Guild> guildSnapshot = snapshotGuilds();
        guildSnapshot.forEach(g -> g.getPendingAllies().removeIf(x -> x.equals(guild.getId())));
        guildSnapshot.forEach(g -> g.getAllies().removeIf(x -> x.equals(guild.getId())));
    }

    /**
     * Notify all allies of a guild that's being deleted.
     *
     * @param guild          the guild being deleted
     * @param commandManager the command manager
     */
    public void notifyAllies(Guild guild, PaperCommandManager commandManager) {
        // A stored ally id with no live guild (legacy or corrupt data) is skipped, never
        // dereferenced: an NPE here would abort the deletion flows that call this before
        // removeGuild, leaving a half-deleted guild behind.
        guild.getAllies().forEach(id -> {
            final Guild allyGuild = getGuild(id);
            if (allyGuild != null) {
                allyGuild.sendMessage(commandManager, Messages.DELETE__NOTIFY_ALLIES, "{guild}", guild.getName());
            }
        });
    }

    /**
     * Get a list of all public guilds on the server
     *
     * @return list of public guilds
     */
    public List<String> getPublicGuilds() {
        return guilds.values().stream().filter(g -> !g.isPrivate()).map(Guild::getName).collect(Collectors.toList());
    }

    /**
     * Get a total list of all joinable guilds to a player
     *
     * @param player the player to check
     * @return list of all guilds
     */
    public List<String> getJoinableGuild(Player player) {
        return Stream.concat(getInvitedGuilds(player).stream(),
                getPublicGuilds().stream())
                .map(ACFBukkitUtil::removeColors)
                .distinct()
                .collect(Collectors.toList());
    }

    /**
     * Check if a guild name already exists
     *
     * @param name name to check
     * @return exists or not
     */
    public boolean checkGuildNames(String name) {
        return guilds.values().stream().anyMatch(g -> g.getName().equalsIgnoreCase(name));
    }

    /**
     * Handles sending guild chat messages to the proper locations
     *
     * <p>Must be called on the main thread. Resolves players through {@code Bukkit.getPlayer}, calls
     * {@code Player#getDisplayName} and PlaceholderAPI, and iterates the spy list, which the main
     * thread mutates. {@code ChatListener} hops across for exactly this reason.
     *
     * @param guild   the guild of the player
     * @param player  the player sending the message
     * @param message the message the player is sending
     */
    public void handleGuildChat(final Guild guild, final Player player, final String message) {
        final String chatFormat = settingsManager.getProperty(GuildSettings.GUILD_CHAT_FORMAT);
        final String spyFormat = settingsManager.getProperty(GuildSettings.SPY_CHAT_FORMAT);
        final boolean logChat = settingsManager.getProperty(GuildSettings.LOG_GUILD_CHAT);

        guild.sendMessage(chatGenerator(guild, player, chatFormat, message));
        if (spies.isEmpty() && !logChat) return;

        final String formattedSpyMessage = chatGenerator(guild, player, spyFormat, message);
        for (final Player spy : spies) {
            spy.sendMessage(formattedSpyMessage);
        }
        if (logChat) LoggingUtils.info(formattedSpyMessage);
    }

    /**
     * Handles sending a chat message to all allies of a guild
     *
     * <p>Must be called on the main thread, for the same reasons as {@link #handleGuildChat}.
     *
     * @param guild   the guild sending the message
     * @param player  the player sending the message
     * @param message the message the player is sending
     */
    public void handleAllyChat(final Guild guild, final Player player, final String message) {
        final String chatFormat = settingsManager.getProperty(GuildSettings.ALLY_CHAT_FORMAT);
        final String spyFormat = settingsManager.getProperty(GuildSettings.SPY_CHAT_FORMAT);
        final boolean logChat = settingsManager.getProperty(GuildSettings.LOG_ALLY_CHAT);

        final String formattedChatMessage = chatGenerator(guild, player, chatFormat, message);
        guild.sendMessage(formattedChatMessage);
        for (final UUID ally : guild.getAllies()) {
            final Guild alliedGuild = getGuild(ally);
            if (alliedGuild == null) continue;
            alliedGuild.sendMessage(formattedChatMessage);
        }
        if (spies.isEmpty() && !logChat) return;

        final String formattedSpyMessage = chatGenerator(guild, player, spyFormat, message);
        for (final Player spy : spies) {
            spy.sendMessage(formattedSpyMessage);
        }
        if (logChat) LoggingUtils.info(formattedSpyMessage);
    }

    /**
     * Helper method to process guild chat input and apply replacements for output
     *
     * @param guild   the guild of the player
     * @param player  the player sending the message
     * @param format  the format of the chat
     * @param content the content of the chat
     * @return processes  chat message
     */
    String chatGenerator(final Guild guild, final Player player, final String format, final String content) {
        final GuildRole playerRole = getGuildRole(guild.getMember(player.getUniqueId()).getRole().getLevel());
        return GuildChatFormatter.format(format, playerRole.getName(), player.getName(), player.getDisplayName(),
                guild.getName(), content,
                hasPapi() ? original -> me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(player, original) : null);
    }

    /**
     * Get the formatted placeholder that uses brackets
     *
     * @param player the player to check
     * @return formatted placeholder
     */
    public String getFormattedPlaceholder(Player player) {
        String leftBracket = settingsManager.getProperty(GuildSettings.FORMAT_BRACKET_LEFT);
        String content = settingsManager.getProperty(GuildSettings.FORMAT_CONTENT);
        String noGuild = settingsManager.getProperty(GuildSettings.FORMAT_NO_GUILD);
        String rightBracket = settingsManager.getProperty(GuildSettings.FORMAT_BRACKET_RIGHT);

        StringBuilder sb = new StringBuilder();
        sb.append(leftBracket).append(content).append(rightBracket);

        String combined = sb.toString();

        Guild guild = getGuild(player);
        if (guild == null) {
            return noGuild;
        }
        return StringUtils.color(combined.replace("{name}", guild.getName()).replace("{prefix}", guild.getPrefix()));
    }

    /**
     * Remove a player from the chat list
     *
     * @param uuid the uuid of the player
     */
    public void removeFromChat(final UUID uuid) {
        guildsPlugin.getChatListener().getPlayerChatMap().remove(uuid);
    }

    /**
     * Add a player to the member cache
     *
     * @param player the player to add
     * @param guild the guild that the player is in
     */
    public void addToMemberCache(final UUID player, final UUID guild) {
        memberCache.put(player, guild);
    }

    /**
     * Remove a player from the member cache
     *
     * @param player the player to remove
     */
    public void removeFromMemberCache(final UUID player) {
        memberCache.remove(player);
    }

    public Guilds getGuildsPlugin() {
        return this.guildsPlugin;
    }

    /** Returns the mutable guild map; callers iterating its views must synchronize on the map. */
    public Map<UUID, Guild> getGuilds() {
        return this.guilds;
    }

    /** Returns a stable copy of the current guild values for safe iteration. */
    public List<Guild> snapshotGuilds() {
        synchronized (guilds) {
            return new ArrayList<>(guilds.values());
        }
    }

    public List<Guild> getTopWins() {
        synchronized (guilds) {
            return rankingCache.topWins();
        }
    }

    public List<Guild> getTopLosses() {
        synchronized (guilds) {
            return rankingCache.topLosses();
        }
    }

    public List<Guild> getTopWlr() {
        synchronized (guilds) {
            return rankingCache.topWlr();
        }
    }

    public List<Player> getSpies() {
        return this.spies;
    }

    public List<GuildTier> getTiers() {
        return this.tiers;
    }

    public List<GuildRole> getRoles() {
        return this.roles;
    }

    public Map<Guild, List<Inventory>> getVaults() {
        return this.vaults;
    }

    public List<Player> getOpened() {
        return this.opened;
    }

    public boolean isMigrating() {
        return migrating;
    }

    public void setMigrating(boolean migrating) {
        this.migrating = migrating;
    }

    public Map<UUID, String> getLookupCache() {
        return lookupCache;
    }

    public boolean hasPapi() {
        return papi;
    }

    public void setPapi(boolean papi) {
        this.papi = papi;
    }
}
