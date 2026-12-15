package me.glaremasters.guilds.economy;

import ch.jalu.configme.SettingsManager;
import co.aikar.commands.CommandIssuer;
import co.aikar.commands.CommandManager;
import me.glaremasters.guilds.commands.admin.member.CommandAdminAddPlayer;
import me.glaremasters.guilds.configuration.sections.HooksSettings;
import me.glaremasters.guilds.guild.Guild;
import me.glaremasters.guilds.guild.GuildHandler;
import me.glaremasters.guilds.guild.GuildRole;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.codemc.worldguardwrapper.WorldGuardWrapper;
import org.codemc.worldguardwrapper.region.IWrappedDomain;
import org.codemc.worldguardwrapper.region.IWrappedRegion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Covers the WorldGuard claim membership of an admin-added player. The normal join paths add the
 * joiner to the claim; the admin path added the guild member, cache and permissions but never
 * touched the claim, and the removal side already kicked from claims, so the asymmetry left
 * admin-added players outside their own guild claim permanently. The target here is offline,
 * which admin add-player allows.
 */
class AdminAddClaimMembershipTest {

    private final UUID targetId = UUID.randomUUID();
    private AcfCommandContext context;
    private CommandIssuer issuer;
    private GuildHandler guildHandler;
    private SettingsManager settingsManager;
    private OfflinePlayer target;
    private Guild guild;

    @BeforeEach
    void setUp() {
        issuer = Mockito.mock(CommandIssuer.class);
        final CommandManager manager = Mockito.mock(CommandManager.class);
        Mockito.when(manager.getCommandIssuer(Mockito.any(OfflinePlayer.class))).thenReturn(issuer);
        context = new AcfCommandContext(manager, issuer);

        guildHandler = Mockito.mock(GuildHandler.class);
        Mockito.when(guildHandler.getLowestGuildRole()).thenReturn(new GuildRole("Member", "guilds.roles.member", 9));

        settingsManager = Mockito.mock(SettingsManager.class);

        target = Mockito.mock(OfflinePlayer.class);
        Mockito.when(target.getUniqueId()).thenReturn(targetId);
        Mockito.when(target.getName()).thenReturn("Target");
        Mockito.when(target.hasPlayedBefore()).thenReturn(true);
        Mockito.when(target.isOnline()).thenReturn(false);

        guild = Guild.builder()
                .id(UUID.randomUUID())
                .name("TestGuild")
                .prefix("")
                .members(new ArrayList<>())
                .invitedMembers(new ArrayList<>())
                .build();
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    private CommandAdminAddPlayer command() {
        final CommandAdminAddPlayer command = new CommandAdminAddPlayer();
        command.setGuildHandler(guildHandler);
        command.setSettingsManager(settingsManager);
        command.setPermission(Mockito.mock(Permission.class));
        return command;
    }

    @Test
    @DisplayName("an offline admin-added player is put on the guild claim members")
    void offlineTargetIsAddedToClaim() {
        Mockito.when(settingsManager.getProperty(HooksSettings.WORLDGUARD)).thenReturn(true);

        final World claimWorld = Mockito.mock(World.class);
        final IWrappedDomain members = Mockito.mock(IWrappedDomain.class);
        final IWrappedRegion region = Mockito.mock(IWrappedRegion.class);
        Mockito.when(region.getMembers()).thenReturn(members);

        final WorldGuardWrapper wrapper = Mockito.mock(WorldGuardWrapper.class);
        Mockito.when(wrapper.getRegion(claimWorld, guild.getId().toString())).thenReturn(Optional.of(region));

        try (MockedStatic<Bukkit> bukkit = Mockito.mockStatic(Bukkit.class);
             MockedStatic<WorldGuardWrapper> wrapped = Mockito.mockStatic(WorldGuardWrapper.class)) {
            bukkit.when(() -> Bukkit.getOfflinePlayer("Target")).thenReturn(target);
            bukkit.when(Bukkit::getWorlds).thenReturn(List.of(claimWorld));
            wrapped.when(WorldGuardWrapper::getInstance).thenReturn(wrapper);

            command().add(issuer, guild, "Target");
        }

        assertNotNull(guild.getMember(targetId), "the target should be a guild member");
        Mockito.verify(members).addPlayer(targetId);
    }

    @Test
    @DisplayName("with the WorldGuard hook disabled the admin add does not touch WorldGuard")
    void disabledHookSkipsClaim() {
        Mockito.when(settingsManager.getProperty(HooksSettings.WORLDGUARD)).thenReturn(false);

        final WorldGuardWrapper wrapper = Mockito.mock(WorldGuardWrapper.class);

        try (MockedStatic<Bukkit> bukkit = Mockito.mockStatic(Bukkit.class);
             MockedStatic<WorldGuardWrapper> wrapped = Mockito.mockStatic(WorldGuardWrapper.class)) {
            bukkit.when(() -> Bukkit.getOfflinePlayer("Target")).thenReturn(target);
            wrapped.when(WorldGuardWrapper::getInstance).thenReturn(wrapper);

            command().add(issuer, guild, "Target");
        }

        assertNotNull(guild.getMember(targetId), "the target should still be a guild member");
        Mockito.verifyNoInteractions(wrapper);
    }
}
