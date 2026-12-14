package me.glaremasters.guilds.economy;

import ch.jalu.configme.SettingsManager;
import co.aikar.commands.CommandIssuer;
import co.aikar.commands.CommandManager;
import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.actions.ActionHandler;
import me.glaremasters.guilds.actions.ConfirmAction;
import me.glaremasters.guilds.commands.admin.manage.CommandAdminRemove;
import me.glaremasters.guilds.commands.management.CommandDelete;
import me.glaremasters.guilds.commands.management.CommandUpgrade;
import me.glaremasters.guilds.commands.member.CommandLeave;
import me.glaremasters.guilds.configuration.sections.CooldownSettings;
import me.glaremasters.guilds.cooldowns.CooldownHandler;
import me.glaremasters.guilds.exceptions.ExpectationNotMet;
import me.glaremasters.guilds.exceptions.InvalidPermissionException;
import me.glaremasters.guilds.guild.Guild;
import me.glaremasters.guilds.guild.GuildHandler;
import me.glaremasters.guilds.guild.GuildMember;
import me.glaremasters.guilds.guild.GuildRole;
import me.glaremasters.guilds.guild.GuildRolePerm;
import me.glaremasters.guilds.guild.GuildTier;
import me.glaremasters.guilds.utils.Constants;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Covers pending confirmations revalidating at confirm time, not just at prompt time.
 *
 * <p>Between the prompt and {@code /guild confirm} the player can be demoted, kicked or
 * promoted, the guild can be deleted, another officer can upgrade first, and an admin can lose
 * the admin permission. Terminal revalidation failures clear the pending action and throw
 * before any event fires or any state changes; recoverable upgrade failures (funds, member
 * count) keep the pending action so the player can fix the problem and confirm again.
 * The harness mirrors {@link EconomyTransactionTest}: real domain objects, mocked handlers,
 * the prompt driven through the real command method.
 */
class ConfirmActionRevalidationTest {

    private Player player;
    private final UUID playerId = UUID.randomUUID();
    private AcfCommandContext context;
    private ActionHandler actionHandler;
    private GuildHandler guildHandler;
    private SettingsManager settingsManager;
    private Permission permission;

    @BeforeEach
    void setUp() {
        player = Mockito.mock(Player.class);
        Mockito.when(player.getUniqueId()).thenReturn(playerId);
        Mockito.when(player.getName()).thenReturn("Tester");

        final CommandIssuer issuer = Mockito.mock(CommandIssuer.class);
        final CommandManager manager = Mockito.mock(CommandManager.class);
        Mockito.when(manager.getCommandIssuer(player)).thenReturn(issuer);
        context = new AcfCommandContext(manager, issuer);

        actionHandler = new ActionHandler();
        guildHandler = Mockito.mock(GuildHandler.class);
        settingsManager = Mockito.mock(SettingsManager.class);
        permission = Mockito.mock(Permission.class);
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    private GuildRole roleWith(GuildRolePerm... perms) {
        final GuildRole role = new GuildRole("Role", "guilds.roles.test", 1);
        for (GuildRolePerm perm : perms) {
            role.addPerm(perm);
        }
        return role;
    }

    private Guild guildWith(GuildMember master, GuildMember... members) {
        final List<GuildMember> roster = new ArrayList<>();
        roster.add(master);
        roster.addAll(List.of(members));
        return Guild.builder()
                .id(UUID.randomUUID())
                .name("TestGuild")
                .prefix("")
                .balance(500.0)
                .tier(tier(1, 0.0))
                .guildMaster(master)
                .members(roster)
                .build();
    }

    private static GuildTier tier(int level, double cost) {
        return GuildTier.builder().level(level).name("Tier " + level).cost(cost).build();
    }

    private void stubRegistered(Guild guild) {
        Mockito.when(guildHandler.getGuild(guild.getId())).thenReturn(guild);
    }

    private ConfirmAction pending() {
        final ConfirmAction action = actionHandler.getAction(player);
        assertNotNull(action, "the command should have left a pending confirmation");
        return action;
    }

    @Test
    @DisplayName("deleting after demotion is refused and clears the pending action")
    void deleteAfterDemotionIsRefused() {
        final GuildRole masterRole = roleWith(GuildRolePerm.REMOVE_GUILD);
        final GuildMember master = new GuildMember(playerId, masterRole);
        final Guild guild = guildWith(master);
        stubRegistered(guild);

        final CommandDelete command = new CommandDelete();
        command.setGuilds(Mockito.mock(Guilds.class));
        command.setGuildHandler(guildHandler);
        command.setPermission(permission);
        command.setSettingsManager(settingsManager);
        command.setActionHandler(actionHandler);
        command.delete(player, guild);

        masterRole.removePerm(GuildRolePerm.REMOVE_GUILD);

        assertThrows(InvalidPermissionException.class, pending()::accept);
        Mockito.verify(guildHandler, Mockito.never()).removeGuild(Mockito.any());
        assertNull(actionHandler.getAction(player), "a terminal refusal must clear the pending action");
    }

    @Test
    @DisplayName("deleting an already-deleted guild is refused")
    void deleteAfterGuildDeletedIsRefused() {
        final GuildMember master = new GuildMember(playerId, roleWith(GuildRolePerm.REMOVE_GUILD));
        final Guild guild = guildWith(master);
        Mockito.when(guildHandler.getGuild(guild.getId())).thenReturn(null);

        final CommandDelete command = new CommandDelete();
        command.setGuilds(Mockito.mock(Guilds.class));
        command.setGuildHandler(guildHandler);
        command.setPermission(permission);
        command.setSettingsManager(settingsManager);
        command.setActionHandler(actionHandler);
        command.delete(player, guild);

        assertThrows(ExpectationNotMet.class, pending()::accept);
        Mockito.verify(guildHandler, Mockito.never()).removeGuild(Mockito.any());
        assertNull(actionHandler.getAction(player));
    }

    @Test
    @DisplayName("leaving after promotion to master does not delete the guild")
    void leaveAfterPromotionIsRefused() {
        final GuildMember master = new GuildMember(UUID.randomUUID(), roleWith());
        final GuildMember member = new GuildMember(playerId, roleWith());
        final Guild guild = guildWith(master, member);
        stubRegistered(guild);
        Mockito.when(settingsManager.getProperty(CooldownSettings.JOIN)).thenReturn(60);
        final CooldownHandler cooldownHandler = Mockito.mock(CooldownHandler.class);

        final CommandLeave command = new CommandLeave();
        command.setGuilds(Mockito.mock(Guilds.class));
        command.setGuildHandler(guildHandler);
        command.setActionHandler(actionHandler);
        command.setPermission(permission);
        command.setSettingsManager(settingsManager);
        command.setCooldownHandler(cooldownHandler);
        command.leave(player, guild);

        guild.setGuildMaster(member);

        assertThrows(ExpectationNotMet.class, pending()::accept);
        Mockito.verify(guildHandler, Mockito.never()).removeGuild(Mockito.any());
        Mockito.verify(cooldownHandler, Mockito.never()).addCooldown(Mockito.any(org.bukkit.OfflinePlayer.class), Mockito.any(), Mockito.anyInt(), Mockito.any());
        assertNull(actionHandler.getAction(player));
    }

    @Test
    @DisplayName("leaving after being kicked is refused without touching the member cache")
    void leaveAfterKickIsRefused() {
        final GuildMember master = new GuildMember(UUID.randomUUID(), roleWith());
        final GuildMember member = new GuildMember(playerId, roleWith());
        final Guild guild = guildWith(master, member);
        stubRegistered(guild);
        Mockito.when(settingsManager.getProperty(CooldownSettings.JOIN)).thenReturn(60);
        final CooldownHandler cooldownHandler = Mockito.mock(CooldownHandler.class);

        final CommandLeave command = new CommandLeave();
        command.setGuilds(Mockito.mock(Guilds.class));
        command.setGuildHandler(guildHandler);
        command.setActionHandler(actionHandler);
        command.setPermission(permission);
        command.setSettingsManager(settingsManager);
        command.setCooldownHandler(cooldownHandler);
        command.leave(player, guild);

        guild.getMembers().remove(member);

        assertThrows(ExpectationNotMet.class, pending()::accept);
        Mockito.verify(cooldownHandler, Mockito.never()).addCooldown(Mockito.any(org.bukkit.OfflinePlayer.class), Mockito.any(), Mockito.anyInt(), Mockito.any());
        Mockito.verify(guildHandler, Mockito.never()).removeFromMemberCache(Mockito.any());
        assertNull(actionHandler.getAction(player));
    }

    @Test
    @DisplayName("upgrading after another upgrade landed charges nothing")
    void upgradeAfterTierDriftIsRefused() {
        final GuildMember master = new GuildMember(playerId, roleWith(GuildRolePerm.UPGRADE_GUILD));
        final Guild guild = guildWith(master);
        stubRegistered(guild);
        Mockito.when(guildHandler.getNextGuildTier(guild)).thenReturn(tier(2, 100.0), tier(3, 200.0));

        final CommandUpgrade command = new CommandUpgrade();
        command.setGuilds(Mockito.mock(Guilds.class));
        command.setGuildHandler(guildHandler);
        command.setActionHandler(actionHandler);
        command.setSettingsManager(settingsManager);
        command.setPermission(permission);
        command.upgrade(player, guild);

        assertThrows(ExpectationNotMet.class, pending()::accept);
        assertEquals(500.0, guild.getBalance(), 0.001, "tier drift must not charge the old cost");
        Mockito.verify(guildHandler, Mockito.never()).upgradeTier(Mockito.any());
        assertNull(actionHandler.getAction(player));
    }

    @Test
    @DisplayName("an upgrade the bank cannot cover stays pending and succeeds on retry")
    void upgradeFundsFailureKeepsPendingForRetry() {
        final GuildMember master = new GuildMember(playerId, roleWith(GuildRolePerm.UPGRADE_GUILD));
        final Guild guild = guildWith(master);
        stubRegistered(guild);
        Mockito.when(guildHandler.getNextGuildTier(guild)).thenReturn(tier(2, 100.0));

        final CommandUpgrade command = new CommandUpgrade();
        command.setGuilds(Mockito.mock(Guilds.class));
        command.setGuildHandler(guildHandler);
        command.setActionHandler(actionHandler);
        command.setSettingsManager(settingsManager);
        command.setPermission(permission);
        command.upgrade(player, guild);

        guild.setBalance(50.0);
        assertThrows(ExpectationNotMet.class, pending()::accept);
        assertNotNull(actionHandler.getAction(player), "insufficient funds is recoverable and must keep the pending action");

        guild.setBalance(500.0);
        try (MockedStatic<Bukkit> bukkit = Mockito.mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getPluginManager).thenReturn(Mockito.mock(PluginManager.class));
            pending().accept();
        }

        assertEquals(400.0, guild.getBalance(), 0.001);
        Mockito.verify(guildHandler, Mockito.times(1)).upgradeTier(guild);
        assertNull(actionHandler.getAction(player));
    }

    @Test
    @DisplayName("deleting while a migration has begun is refused")
    void deleteAfterMigrationStartsIsRefused() {
        final GuildMember master = new GuildMember(playerId, roleWith(GuildRolePerm.REMOVE_GUILD));
        final Guild guild = guildWith(master);
        stubRegistered(guild);

        final CommandDelete command = new CommandDelete();
        command.setGuilds(Mockito.mock(Guilds.class));
        command.setGuildHandler(guildHandler);
        command.setPermission(permission);
        command.setSettingsManager(settingsManager);
        command.setActionHandler(actionHandler);
        command.delete(player, guild);

        Mockito.when(guildHandler.isMigrating()).thenReturn(true);

        assertThrows(ExpectationNotMet.class, pending()::accept);
        Mockito.verify(guildHandler, Mockito.never()).removeGuild(Mockito.any());
        assertNull(actionHandler.getAction(player));
    }

    @Test
    @DisplayName("an upgrade listener spending the balance aborts the charge")
    void upgradeListenerSpendAbortsCharge() {
        final GuildMember master = new GuildMember(playerId, roleWith(GuildRolePerm.UPGRADE_GUILD));
        final Guild guild = guildWith(master);
        stubRegistered(guild);
        Mockito.when(guildHandler.getNextGuildTier(guild)).thenReturn(tier(2, 100.0));

        final CommandUpgrade command = new CommandUpgrade();
        command.setGuilds(Mockito.mock(Guilds.class));
        command.setGuildHandler(guildHandler);
        command.setActionHandler(actionHandler);
        command.setSettingsManager(settingsManager);
        command.setPermission(permission);
        command.upgrade(player, guild);

        final PluginManager pluginManager = Mockito.mock(PluginManager.class);
        Mockito.doAnswer(invocation -> {
            guild.setBalance(0.0);
            return null;
        }).when(pluginManager).callEvent(Mockito.any());

        try (MockedStatic<Bukkit> bukkit = Mockito.mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);
            assertThrows(ExpectationNotMet.class, pending()::accept);
        }

        assertEquals(0.0, guild.getBalance(), 0.001, "the upgrade must not charge on top of the listener's spend");
        Mockito.verify(guildHandler, Mockito.never()).upgradeTier(Mockito.any());
        assertNull(actionHandler.getAction(player), "a post-event refusal is terminal, the event already fired");
    }

    @Test
    @DisplayName("admin removal after the admin permission was revoked is refused")
    void adminRemoveAfterPermissionRevokedIsRefused() {
        final GuildMember master = new GuildMember(UUID.randomUUID(), roleWith());
        final Guild guild = guildWith(master);
        stubRegistered(guild);
        Mockito.when(player.hasPermission(Constants.ADMIN_PERM)).thenReturn(false);

        final CommandAdminRemove command = new CommandAdminRemove();
        command.setGuilds(Mockito.mock(Guilds.class));
        command.setGuildHandler(guildHandler);
        command.setActionHandler(actionHandler);
        command.setSettingsManager(settingsManager);
        command.setPermission(permission);
        command.remove(player, guild);

        assertThrows(InvalidPermissionException.class, pending()::accept);
        Mockito.verify(guildHandler, Mockito.never()).removeGuild(Mockito.any());
        assertNull(actionHandler.getAction(player));
    }
}
