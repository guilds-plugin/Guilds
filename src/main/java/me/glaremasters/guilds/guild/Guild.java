package me.glaremasters.guilds.guild;

import ch.jalu.configme.SettingsManager;
import co.aikar.commands.CommandManager;
import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.configuration.sections.GuildListSettings;
import me.glaremasters.guilds.messages.Messages;
import me.glaremasters.guilds.utils.LoggingUtils;
import me.glaremasters.guilds.utils.PlayerUtils;
import me.glaremasters.guilds.utils.RoleUtils;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

public class Guild {

    public Guild(UUID id) {
        this.id = id;
    }

    public Guild(UUID id, String name, String prefix, String motd, GuildMember guildMaster, GuildHome home, GuildSkull guildSkull, Status status, GuildTier tier, GuildScore guildScore, double balance, List<GuildMember> members, List<UUID> invitedMembers, List<UUID> allies, List<UUID> pendingAllies, List<GuildCode> codes, List<String> vaults, long lastDefended) {
        this.id = id;
        this.name = name;
        this.prefix = prefix;
        this.motd = motd;
        this.guildMaster = guildMaster;
        this.home = home;
        this.guildSkull = guildSkull;
        this.status = status;
        this.tier = tier;
        this.guildScore = guildScore;
        this.balance = balance;
        this.members = members;
        this.invitedMembers = invitedMembers;
        this.allies = allies;
        this.pendingAllies = pendingAllies;
        this.codes = codes;
        this.vaults = vaults;
        this.lastDefended = lastDefended;
    }

    public static GuildBuilder builder() {
        return new GuildBuilder();
    }

    public void setName(String name) {
        this.name = name;
    }

    public void setPrefix(String prefix) {
        this.prefix = prefix;
    }

    public void setMotd(String motd) {
        this.motd = motd;
    }

    public void setGuildMaster(GuildMember guildMaster) {
        this.guildMaster = guildMaster;
    }

    public void setHome(GuildHome home) {
        this.home = home;
    }

    public void setGuildSkull(GuildSkull guildSkull) {
        this.guildSkull = guildSkull;
    }

    public void setStatus(Status status) {
        this.status = status;
    }

    public void setTier(GuildTier tier) {
        this.tier = tier;
    }

    public void setGuildScore(GuildScore guildScore) {
        this.guildScore = guildScore;
    }

    public void setBalance(double balance) {
        this.balance = balance;
    }

    public void setMembers(List<GuildMember> members) {
        this.members = members;
    }

    public void setInvitedMembers(List<UUID> invitedMembers) {
        this.invitedMembers = invitedMembers;
    }

    public void setAllies(List<UUID> allies) {
        this.allies = allies;
    }

    public void setPendingAllies(List<UUID> pendingAllies) {
        this.pendingAllies = pendingAllies;
    }

    public void setCodes(List<GuildCode> codes) {
        this.codes = codes;
    }

    public void setVaults(List<String> vaults) {
        this.vaults = vaults;
    }

    public void setLastDefended(long lastDefended) {
        this.lastDefended = lastDefended;
    }

    public long getCreationDate() {
        return creationDate;
    }

    public void setCreationDate(long creationDate) {
        this.creationDate = creationDate;
    }

    public enum Status {
        Public("Public"),
        Private("Private");

        Status(String s) {
        }
    }

    private final UUID id;
    private String name, prefix, motd;
    private GuildMember guildMaster;

    private GuildHome home;
    private GuildSkull guildSkull;
    private Status status;
    private GuildTier tier;
    private GuildScore guildScore;
    private double balance;

    private List<GuildMember> members;

    private List<UUID> invitedMembers;
    private List<UUID> allies;
    private List<UUID> pendingAllies;

    private List<GuildCode> codes;

    private List<String> vaults;

    private long lastDefended;
    private long creationDate;

    /**
     * Get a member in the guild
     * @param uuid the uuid of the member
     * @return the member which was found
     */
    public GuildMember getMember(UUID uuid) {
        return members.stream().filter(m -> m.getUuid().equals(uuid)).findFirst().orElse(null);
    }

    /**
     * Get the itemstack of the guild skull
     * @return itemstack of skull
     */
    public ItemStack getSkull() {
        return guildSkull.createSkull();
    }


    /**
     * Add player to a guild
     * @param player the player being added
     * @param guildHandler guild handler
     */
    public void addMember(OfflinePlayer player, GuildHandler guildHandler) {
        if (getMember(player.getUniqueId()) != null) return;
        GuildMember member = new GuildMember(player.getUniqueId(), guildHandler.getLowestGuildRole());
        removeInvitedMember(member.getUuid());
        members.add(member);
        long now = System.currentTimeMillis();
        member.setJoinDate(now);
        // An admin can add an offline player by hand. Recording a login that never happened
        // would show a fictitious last-login date, so only an online join counts as one.
        if (player.isOnline()) {
            member.setLastLogin(now);
        }
    }

    /**
     * Invite a member by guild code
     * @param guildMember
     */
    public void addMemberByCode(GuildMember guildMember) {
        if (guildMember == null || getMember(guildMember.getUuid()) != null) return;
        // The join is happening now, so a zero join date is stamped. Last login is not: this
        // method has no login to record, and the next real login stamps it.
        if (guildMember.getJoinDate() == 0) guildMember.setJoinDate(System.currentTimeMillis());
        members.add(guildMember);
    }

    /**
     * Remove a member by their GuildMember object
     *
     * <p>Refuses to remove the guild master. {@code guildMaster} is a bare UUID field that nothing
     * here keeps in sync, so removing the master used to leave it pointing at somebody who was no
     * longer a member. {@link #getGuildMaster()} then returned null, every later read of it threw,
     * and {@link #tryTransferGuildAdmin} refused forever — so an admin could never hand the guild to
     * anyone else. Transfer ownership first, or remove the guild.
     *
     * @param guildMember the guildmember to remove
     * @return true if the member was removed, false if they are the guild master
     */
    public boolean removeMember(GuildMember guildMember) {
        if (guildMember == null) {
            return false;
        }

        if (guildMaster != null && guildMember.getUuid().equals(guildMaster.getUuid())) {
            LoggingUtils.severe("Refused to remove the guild master (" + guildMember.getUuid()
                    + ") from " + getName() + ". Transfer the guild first, or remove the guild itself.");
            return false;
        }

        GuildMember existing = getMember(guildMember.getUuid());
        return existing != null && members.remove(existing);
    }

    /**
     * Remove a member using it's OfflinePlayer object
     * @param player the OfflinePlayer to remove
     * @return true if the member was removed, false if they are the guild master
     */
    public boolean removeMember(OfflinePlayer player){
        return removeMember(getMember(player.getUniqueId()));
    }

    /**
     * Removes an ally's id from the list
     * @param guild the guild to remove
     */
    public void removeAlly(Guild guild) {
        getAllies().removeIf(id -> id.equals(guild.getId()));
    }

    /**
     * Add an ally's id to the list
     * @param guild the guild to add
     */
    public void addAlly(Guild guild) {
        if (!getAllies().contains(guild.getId())) getAllies().add(guild.getId());
    }

    /**
     * Simple method to check if a guild has allies
     * @return if they have allies or not
     */
    public boolean hasAllies() {
        return !allies.isEmpty();
    }

    /**
     * Check if a guild has pending allies
     * @return if a guild has pending allies or not
     */
    public boolean hasPendingAllies() {
        return !pendingAllies.isEmpty();
    }

    /**
     * Adds a pending ally's id to the list
     * @param guild the guild to add
     */
    public void addPendingAlly(Guild guild) {
        if (!getPendingAllies().contains(guild.getId())) getPendingAllies().add(guild.getId());
    }

    /**
     * Check if an ally request is pending from another guild
     * @param guild the guild to check
     * @return if they have a pending invite
     */
    public boolean isAllyPending(Guild guild) {
        return pendingAllies.contains(guild.getId());
    }

    /**
     * Removes a pending ally's id from the list
     * @param guild the guild to remove
     */
    public void removePendingAlly(Guild guild) {
        getPendingAllies().removeIf(id -> id.equals(guild.getId()));
    }

    /**
     * Invites a member to this guild.
     *
     * @param uuid the UUID of the player.
     */
    public void inviteMember(UUID uuid) {
        if (invitedMembers.contains(uuid)) return;
        invitedMembers.add(uuid);
    }

    /**
     * Create a simple method to check if invited
     * @param player the player being checked
     * @return invited or not
     */
    public boolean checkIfInvited(Player player) {
        return invitedMembers.contains(player.getUniqueId());
    }

    /**
     * Removes an invited member
     *
     * @param uuid the member to remove from the invites.
     */
    public void removeInvitedMember(UUID uuid) {
        invitedMembers.remove(uuid);
    }

    /**
     * Get the amount of members
     * @return size of members list.
     */
    public int getSize() {
        return members.size();
    }

    /**
     * Returns amount of online members
     *
     * @return a List of online members
     */
    public List<GuildMember> getOnlineMembers() {
        return members.stream().filter(GuildMember::isOnline).collect(Collectors.toList());
    }

    /**
     * Get all online members as players
     * @return list of players
     */
    public List<Player> getOnlineAsPlayers() {
        List<Player> online = new ArrayList<>();
        for (GuildMember member : members) {
            Player player = Bukkit.getPlayer(member.getUuid());
            if (player != null) online.add(player);
        }
        return online;
    }

    /**
     * Get all online members as UUID
     * @return list of UUIDs
     */
    public List<UUID> getOnlineAsUUIDs() {
        List<UUID> online = new ArrayList<>();
        for (GuildMember member : members) {
            if (member.isOnline()) online.add(member.getUuid());
        }
        return online;
    }

    /**
     * Get all players as a list
     * @return list of players
     */
    public List<OfflinePlayer> getAllAsPlayers() {
        return members.stream().map(GuildMember::getAsOfflinePlayer).collect(Collectors.toList());
    }

    /**
     * Check if a guild has a code
     * @param code the code being checked
     * @return if the guild has it or not
     */
    public boolean hasInviteCode(String code) {
        return codes.stream().anyMatch(c -> c.getId().equals(code));
    }

    /**
     * Get a guild code object by the id
     * @param code the code looking for
     * @return the guild code object
     */
    public GuildCode getCode(String code) {
        return codes.stream().filter(c -> c.getId().equals(code)).findFirst().orElse(null);
    }

    /**
     * Get a list of active codes
     * @return list of active codes
     */
    public List<GuildCode> getActiveCodes() {
        return codes.stream().filter(c -> c.getUses() > 0).collect(Collectors.toList());
    }

    /**
     * Add a new code to a guild
     * @param code the code being added
     * @param uses the amount of uses it has
     * @param creator the creator of the code
     */
    public void addCode(String code, int uses, Player creator) {
        codes.add(new GuildCode(code, uses, creator.getUniqueId(), new ArrayList<>()));
    }

    /**
     * Remove a code from a Guild if it exists
     * @param code the code being checked
     */
    public void removeCode(String code) {
        codes.removeIf(s -> s.getId().equals(code));
    }

    /**
     * Checks if they can make another code
     * @param amount the max amount
     * @return if they can make it or not
     */
    public boolean getActiveCheck(int amount) {
        return (getActiveCodes().size() >= amount);
    }

    /**
     * Get all the redeemers of a code
     * @param code the code being checked
     * @return a list of all redeemers for a code
     */
    public String getRedeemers(String code) {
        GuildCode gc = getCode(code);
        if (gc.getRedeemers().isEmpty()) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        gc.getRedeemers().forEach(r -> builder.append(PlayerUtils.getPlayerName(r) + ", "));
        builder.setLength(builder.length() - 2);
        return builder.toString();
    }

    /**
     * Send a message to the guild
     * @param manager get the manager to send custom messages
     * @param key the message to send
     * @param replacements any args we need to handle
     */
    public void sendMessage(CommandManager manager, Messages key, String... replacements) {
        for (GuildMember member : members) {
            final Player player = Bukkit.getPlayer(member.getUuid());
            if (player != null) {
                manager.getCommandIssuer(player).sendInfo(key, replacements);
            }
        }
    }

    /**
     * Send a message to the guild
     * @param message the message to send
     */
    public void sendMessage(String message) {
        getOnlineAsPlayers().forEach(m -> m.sendMessage(message));
    }

    /**
     * Toggle the status of a guild
     */
    public void toggleStatus() {
        if (status == Status.Private) {
            setStatus(Status.Public);
        } else {
            setStatus(Status.Private);
        }
    }

    /**
     * Super simple method to set a home's location to null
     */
    public void delHome() {
        setHome(null);
    }

    /**
     * Simple method to create a new guild home
     * @param player the player running the command
     */
    public void setNewHome(Player player) {
        Location l = player.getLocation();
        setHome(new GuildHome(l.getWorld().getName(), l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch()));
    }

    /**
     * Simple method to check if a guild is public or private
     * @return public or private
     */
    public boolean isPrivate() {
        return status == Status.Private;
    }

    /**
     * Simple method to check if the player in question is the guild master
     * @param player the player in question
     * @return master or not
     */
    public boolean isMaster(OfflinePlayer player) {
        return guildMaster.getUuid().equals(player.getUniqueId());
    }

    /**
     * Transfer the guild from one user to another
     * @param current the current guild master
     * @param newPlayer the new guild master
     * @param handler the handler to handle the transfer
     * @param permission the permission to check for
     */
    public void transferGuild(final OfflinePlayer current, final OfflinePlayer newPlayer, final GuildHandler handler,
                              final Permission permission) {
        // Get the current and new guild master
        final GuildMember currentGuildMaster = getMember(current.getUniqueId());
        final GuildMember newGuildMaster = getMember(newPlayer.getUniqueId());

        // Get the current master's guild role
        final GuildRole guildMasterRole = currentGuildMaster.getRole();

        // Remove old role perms from both players
        handler.removeRolePerm(permission, current);
        handler.removeRolePerm(permission, newPlayer);

        // Set current master to new master's role
        currentGuildMaster.setRole(newGuildMaster.getRole());

        // Set new master to current master role
        newGuildMaster.setRole(guildMasterRole);

        // Set updated role perms for both players
        handler.addRolePerm(permission, current);
        handler.addRolePerm(permission, newPlayer);

        // Set the guild master to the new player
        setGuildMaster(newGuildMaster);
    }


    /**
     * Administration method to move a guild to a new user
     *
     * <p>Refuses rather than half-applying, so a caller can tell the difference between a transfer
     * that happened and one that did not. Both destination roles are resolved before any permission
     * is touched: {@link GuildHandler#getGuildRole(int)} is nullable and these are hardcoded ladder
     * positions, so a {@code roles.yml} with a gap — master 0, officer 2, member 3, nothing at 1 —
     * used to store a null role here. Gson omits null fields, so the {@code role} key then vanished
     * from the saved guild and {@code loadGuilds} threw on the next boot.
     *
     * <p>Named for the {@code tryPromote}/{@code tryDemote} convention in {@link RoleUtils}: do
     * nothing and report false when the preconditions are not met.
     *
     * @param master the new leader of the guild
     * @param handler guild handler
     * @param permission vault permissions
     * @return true if the guild was transferred, false if it was left untouched
     */
    public boolean tryTransferGuildAdmin(final OfflinePlayer master, final GuildHandler handler, final Permission permission) {
        // Get the current and new guild master
        final GuildMember currentGuildMaster = getMember(getGuildMaster().getUuid());
        final GuildMember newGuildMaster = getMember(master.getUniqueId());

        // Bail out before touching permissions if either player is not a member of this guild
        if (currentGuildMaster == null || newGuildMaster == null) return false;

        // Get the current master's guild role
        final GuildRole guildMasterRole = currentGuildMaster.getRole();

        // Resolve both roles up front. Both are @Nullable and both are arithmetic on the ladder.
        final GuildRole demotedRole = handler.getGuildRole(guildMasterRole.getLevel() + 1);
        final GuildRole promotedRole = handler.getGuildRole(0);

        if (demotedRole == null || promotedRole == null) {
            LoggingUtils.severe("Refused to transfer " + getName() + ": roles.yml has no role at level "
                    + (guildMasterRole.getLevel() + 1) + " or at level 0, so the demoted or promoted"
                    + " member would be left with no role.");
            return false;
        }

        // Remove old role perms from both players
        handler.removeRolePerm(permission, currentGuildMaster.getAsOfflinePlayer());
        handler.removeRolePerm(permission, newGuildMaster.getAsOfflinePlayer());

        // Set current master to new master's role
        currentGuildMaster.setRole(demotedRole);

        // Set new master to current master role
        newGuildMaster.setRole(promotedRole);

        // Set updated role perms for both players
        handler.addRolePerm(permission, currentGuildMaster.getAsOfflinePlayer());
        handler.addRolePerm(permission, newGuildMaster.getAsOfflinePlayer());

        setGuildMaster(newGuildMaster);
        return true;
    }

    /**
     * Administration method to move a guild to a new user
     *
     * @param master the new leader of the guild
     * @param handler guild handler
     * @param permission vault permissions
     * @deprecated use {@link #tryTransferGuildAdmin(OfflinePlayer, GuildHandler, Permission)}, which
     * reports whether the transfer happened. This method is {@code void} and cannot, so a caller
     * using it has no way to tell a completed transfer from a refused one. Kept so code written
     * against the old signature still compiles; it delegates and discards the result.
     */
    @Deprecated
    public void transferGuildAdmin(final OfflinePlayer master, final GuildHandler handler, final Permission permission) {
        tryTransferGuildAdmin(master, handler, permission);
    }

    /**
     * Determine if a player has role permission
     * @param player the player to check
     * @param perm the permission as a string to check
     * @return has permission or not
     */
    public boolean memberHasPermission(Player player, String perm) {
        return memberHasPermission(player, GuildRolePerm.valueOf(perm));
    }

    /**
     * Determine if a player has role permission
     * @param player the player to check
     * @param perm the permission as an enum value
     * @return has permission or not
     */
    public boolean memberHasPermission(Player player, GuildRolePerm perm) {
        GuildMember member = getMember(player.getUniqueId());
        if (member == null) return false;
        GuildRole role = member.getRole();
        return role.hasPerm(perm);
    }

    public void updateGuildSkull(Player player, SettingsManager settingsManager) {
        Guilds.newChain().async(() -> {
            try {
                guildSkull = new GuildSkull(player);
            } catch (Exception ex) {
                guildSkull = new GuildSkull(settingsManager.getProperty(GuildListSettings.GUILD_LIST_HEAD_DEFAULT_URL));
            }
        }).execute();
    }

    public void addPotion(PotionEffect effect) {
        getOnlineAsPlayers().forEach(p -> p.addPotionEffect(effect));
    }

    public UUID getId() {
        return this.id;
    }

    public String getName() {
        return this.name;
    }

    public String getPrefix() {
        return this.prefix;
    }

    public String getMotd() {
        return this.motd;
    }

    public GuildMember getGuildMaster() {
        return this.guildMaster;
    }

    public GuildHome getHome() {
        return this.home;
    }

    public GuildSkull getGuildSkull() {
        return this.guildSkull;
    }

    public Status getStatus() {
        return this.status;
    }

    public GuildTier getTier() {
        return this.tier;
    }

    public double getBalance() {
        return this.balance;
    }

    public List<GuildMember> getMembers() {
        if (this.members == null) {
            this.members = new ArrayList<>();
        }
        return this.members;
    }

    public List<UUID> getInvitedMembers() {
        if (this.invitedMembers == null) {
            this.invitedMembers = new ArrayList<>();
        }
        return this.invitedMembers;
    }

    public List<UUID> getAllies() {
        if (this.allies == null) {
            this.allies = new ArrayList<>();
        }
        return this.allies;
    }

    public List<UUID> getPendingAllies() {
        if (this.pendingAllies == null) {
            this.pendingAllies = new ArrayList<>();
        }
        return this.pendingAllies;
    }

    public GuildScore getGuildScore() {
        if (this.guildScore == null) {
            this.guildScore = new GuildScore();
        }
        return this.guildScore;
    }

    public List<GuildCode> getCodes() {
        if (this.codes == null) {
            this.codes = new ArrayList<>();
        }
        return this.codes;
    }

    public List<String> getVaults() {
        if (this.vaults == null) {
            this.vaults = new ArrayList<>();
        }
        return this.vaults;
    }

    public long getLastDefended() {
        return lastDefended;
    }

    public static class GuildBuilder {
        private UUID id;
        private String name;
        private String prefix;
        private String motd;
        private GuildMember guildMaster;
        private GuildHome home;
        private GuildSkull guildSkull;
        private Status status;
        private GuildTier tier;
        private GuildScore guildScore;
        private double balance;
        private List<GuildMember> members;
        private List<UUID> invitedMembers;
        private List<UUID> allies;
        private List<UUID> pendingAllies;
        private List<GuildCode> codes;
        private List<String> vaults;
        private long lastDefended;

        GuildBuilder() {
        }

        public Guild.GuildBuilder id(UUID id) {
            this.id = id;
            return this;
        }

        public Guild.GuildBuilder name(String name) {
            this.name = name;
            return this;
        }

        public Guild.GuildBuilder prefix(String prefix) {
            this.prefix = prefix;
            return this;
        }

        public Guild.GuildBuilder motd(String motd) {
            this.motd = motd;
            return this;
        }

        public Guild.GuildBuilder guildMaster(GuildMember guildMaster) {
            this.guildMaster = guildMaster;
            return this;
        }

        public Guild.GuildBuilder home(GuildHome home) {
            this.home = home;
            return this;
        }

        public Guild.GuildBuilder guildSkull(GuildSkull guildSkull) {
            this.guildSkull = guildSkull;
            return this;
        }

        public Guild.GuildBuilder status(Status status) {
            this.status = status;
            return this;
        }

        public Guild.GuildBuilder tier(GuildTier tier) {
            this.tier = tier;
            return this;
        }

        public Guild.GuildBuilder guildScore(GuildScore guildScore) {
            this.guildScore = guildScore;
            return this;
        }

        public Guild.GuildBuilder balance(double balance) {
            this.balance = balance;
            return this;
        }

        public Guild.GuildBuilder members(List<GuildMember> members) {
            this.members = members;
            return this;
        }

        public Guild.GuildBuilder invitedMembers(List<UUID> invitedMembers) {
            this.invitedMembers = invitedMembers;
            return this;
        }

        public Guild.GuildBuilder allies(List<UUID> allies) {
            this.allies = allies;
            return this;
        }

        public Guild.GuildBuilder pendingAllies(List<UUID> pendingAllies) {
            this.pendingAllies = pendingAllies;
            return this;
        }

        public Guild.GuildBuilder codes(List<GuildCode> codes) {
            this.codes = codes;
            return this;
        }

        public Guild.GuildBuilder vaults(List<String> vaults) {
            this.vaults = vaults;
            return this;
        }

        public Guild.GuildBuilder lastDefended(long lastDefended) {
            this.lastDefended = lastDefended;
            return this;
        }

        public Guild build() {
            return new Guild(id, name, prefix, motd, guildMaster, home, guildSkull, status, tier, guildScore, balance, members, invitedMembers, allies, pendingAllies, codes, vaults, lastDefended);
        }

        public String toString() {
            return "Guild.GuildBuilder(id=" + this.id + ", name=" + this.name + ", prefix=" + this.prefix + ", motd=" + this.motd + ", guildMaster=" + this.guildMaster + ", home=" + this.home + ", guildSkull=" + this.guildSkull + ", status=" + this.status + ", tier=" + this.tier + ", guildScore=" + this.guildScore + ", balance=" + this.balance + ", members=" + this.members + ", invitedMembers=" + this.invitedMembers + ", allies=" + this.allies + ", pendingAllies=" + this.pendingAllies + ", codes=" + this.codes + ", vaults=" + this.vaults + ", lastDefended=" + this.lastDefended + ")";
        }
    }
}
