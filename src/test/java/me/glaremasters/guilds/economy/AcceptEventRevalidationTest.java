package me.glaremasters.guilds.economy;

import ch.jalu.configme.SettingsManager;
import co.aikar.commands.CommandIssuer;
import co.aikar.commands.CommandManager;
import me.glaremasters.guilds.api.events.GuildJoinEvent;
import me.glaremasters.guilds.commands.member.CommandAccept;
import me.glaremasters.guilds.cooldowns.CooldownHandler;
import me.glaremasters.guilds.exceptions.ExpectationNotMet;
import me.glaremasters.guilds.guild.Guild;
import me.glaremasters.guilds.guild.GuildHandler;
import me.glaremasters.guilds.guild.GuildMember;
import me.glaremasters.guilds.guild.GuildRole;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Covers invitation acceptance revalidating after {@code GuildJoinEvent}. The checks for guild
 * presence, capacity and invitation ran before the event, and nothing ran after it, so a
 * listener that deleted or filled the guild, placed the player in another guild, or revoked the
 * invite during the event still produced a membership. Each case mutates state from inside the
 * event and asserts the accept then refuses before touching the roster or the member cache.
 */
class AcceptEventRevalidationTest {

    private Player player;
    private final UUID playerId = UUID.randomUUID();
    private AcfCommandContext context;
    private GuildHandler guildHandler;
    private Guild guild;
    private final boolean[] deleted = {false};
    private final boolean[] full = {false};
    private final boolean[] placedElsewhere = {false};

    @BeforeEach
    void setUp() {
        player = Mockito.mock(Player.class);
        Mockito.when(player.getUniqueId()).thenReturn(playerId);
        Mockito.when(player.getName()).thenReturn("Tester");

        final CommandIssuer issuer = Mockito.mock(CommandIssuer.class);
        final CommandManager manager = Mockito.mock(CommandManager.class);
        Mockito.when(manager.getCommandIssuer(player)).thenReturn(issuer);
        context = new AcfCommandContext(manager, issuer);

        guildHandler = Mockito.mock(GuildHandler.class);
        Mockito.when(guildHandler.getGuild(Mockito.any(UUID.class)))
                .thenAnswer(invocation -> deleted[0] ? null : guild);
        Mockito.when(guildHandler.getGuild(player))
                .thenAnswer(invocation -> placedElsewhere[0] ? Mockito.mock(Guild.class) : null);
        Mockito.when(guildHandler.checkIfFull(Mockito.any())).thenAnswer(invocation -> full[0]);

        final GuildMember master = new GuildMember(UUID.randomUUID(), new GuildRole("GuildMaster", "guilds.roles.master", 0));
        guild = Guild.builder()
                .id(UUID.randomUUID())
                .name("TestGuild")
                .prefix("")
                .status(Guild.Status.Public)
                .members(new ArrayList<>(List.of(master)))
                .invitedMembers(new ArrayList<>())
                .build();
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    private void acceptWithMutation(Runnable mutation) {
        final PluginManager pluginManager = Mockito.mock(PluginManager.class);
        Mockito.doAnswer(invocation -> {
            mutation.run();
            return null;
        }).when(pluginManager).callEvent(Mockito.any(GuildJoinEvent.class));

        final CommandAccept command = new CommandAccept();
        command.setGuildHandler(guildHandler);
        command.setPermission(Mockito.mock(Permission.class));
        command.setSettingsManager(Mockito.mock(SettingsManager.class));
        command.setCooldownHandler(Mockito.mock(CooldownHandler.class));

        try (MockedStatic<Bukkit> bukkit = Mockito.mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);
            assertThrows(ExpectationNotMet.class, () -> command.accept(player, guild));
        }

        assertEquals(1, guild.getMembers().size(), "a refused accept must not add a member");
        assertNull(guild.getMember(playerId));
        Mockito.verify(guildHandler, Mockito.never()).addToMemberCache(Mockito.any(), Mockito.any());
    }

    @Test
    @DisplayName("a guild deleted during the join event refuses the accept")
    void guildDeletedDuringEventIsRefused() {
        acceptWithMutation(() -> deleted[0] = true);
    }

    @Test
    @DisplayName("a guild filled during the join event refuses the accept")
    void guildFilledDuringEventIsRefused() {
        acceptWithMutation(() -> full[0] = true);
    }

    @Test
    @DisplayName("a player placed in another guild during the join event refuses the accept")
    void playerPlacedElsewhereDuringEventIsRefused() {
        acceptWithMutation(() -> placedElsewhere[0] = true);
    }

    @Test
    @DisplayName("an invite revoked during the join event refuses the accept for a private guild")
    void inviteRevokedDuringEventIsRefused() {
        guild.setStatus(Guild.Status.Private);
        guild.getInvitedMembers().add(playerId);

        acceptWithMutation(() -> guild.removeInvitedMember(playerId));
    }
}
