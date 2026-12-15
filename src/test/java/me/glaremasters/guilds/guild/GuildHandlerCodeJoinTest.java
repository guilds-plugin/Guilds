package me.glaremasters.guilds.guild;

import ch.jalu.configme.SettingsManager;
import me.glaremasters.guilds.api.events.GuildJoinEvent;
import me.glaremasters.guilds.exceptions.ExpectationNotMet;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers code redemption going through the normal join path: a cancelled {@link GuildJoinEvent}
 * must leave the code, the roster and the member cache exactly as they were, because the event
 * fires before a use is consumed.
 */
class GuildHandlerCodeJoinTest {

    @Test
    @DisplayName("a cancelled join event consumes no code use and adds no member")
    void cancelledJoinEventLeavesEverythingUnchanged() {
        final GuildHandler handler = new GuildHandler(Mockito.mock(SettingsManager.class));
        final Guild guild = new Guild(UUID.randomUUID());
        final GuildMember master = new GuildMember(UUID.randomUUID(), new GuildRole("GuildMaster", "guilds.roles.master", 0));
        guild.setMembers(new ArrayList<>(List.of(master)));
        handler.getGuilds().put(guild.getId(), guild);

        final UUID joinerId = UUID.randomUUID();
        final Player joiner = Mockito.mock(Player.class);
        Mockito.when(joiner.getUniqueId()).thenReturn(joinerId);
        Mockito.when(joiner.getName()).thenReturn("Joiner");

        final GuildCode code = new GuildCode("ABC1234", 2, UUID.randomUUID(), new ArrayList<>());

        final PluginManager pluginManager = Mockito.mock(PluginManager.class);
        final List<GuildJoinEvent> seen = new ArrayList<>();
        Mockito.doAnswer(invocation -> {
            final GuildJoinEvent event = invocation.getArgument(0);
            seen.add(event);
            event.setCancelled(true);
            return null;
        }).when(pluginManager).callEvent(Mockito.any(GuildJoinEvent.class));

        try (MockedStatic<Bukkit> bukkit = Mockito.mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);
            handler.handleInvite(null, joiner, guild, code);
        }

        assertEquals(1, seen.size(), "the join event should have fired exactly once");
        assertSame(joiner, seen.get(0).getPlayer());
        assertSame(guild, seen.get(0).getGuild());

        assertEquals(2, code.getUses(), "a cancelled join must not eat a code use");
        assertTrue(code.getRedeemers().isEmpty(), "a cancelled join must not record a redeemer");

        assertEquals(List.of(master), guild.getMembers(), "a cancelled join must not add a member");
        assertNull(guild.getMember(joinerId));
        assertNull(handler.getGuildByPlayerId(joinerId), "a cancelled join must not touch the member cache");
    }

    private static GuildHandler spyHandler(Guild guild) {
        // The test constructor loads no tiers, so checkIfFull cannot run for real. Stub it to
        // size against the live roster instead, which is also what the fill case exercises.
        final GuildHandler handler = Mockito.spy(new GuildHandler(Mockito.mock(SettingsManager.class)));
        handler.getGuilds().put(guild.getId(), guild);
        Mockito.doAnswer(invocation -> guild.getMembers().size() >= 2)
                .when(handler).checkIfFull(Mockito.any());
        return handler;
    }

    private static PluginManager mutatingPluginManager(Runnable mutation) {
        final PluginManager pluginManager = Mockito.mock(PluginManager.class);
        Mockito.doAnswer(invocation -> {
            mutation.run();
            return null;
        }).when(pluginManager).callEvent(Mockito.any(GuildJoinEvent.class));
        return pluginManager;
    }

    private static Player joiner(UUID id) {
        final Player joiner = Mockito.mock(Player.class);
        Mockito.when(joiner.getUniqueId()).thenReturn(id);
        Mockito.when(joiner.getName()).thenReturn("Joiner");
        return joiner;
    }

    private static Guild guildWithCode(GuildCode code) {
        final Guild guild = new Guild(UUID.randomUUID());
        final GuildMember master = new GuildMember(UUID.randomUUID(), new GuildRole("GuildMaster", "guilds.roles.master", 0));
        guild.setMembers(new ArrayList<>(List.of(master)));
        guild.setInvitedMembers(new ArrayList<>());
        guild.setCodes(new ArrayList<>(List.of(code)));
        return guild;
    }

    @Test
    @DisplayName("a guild deleted during the join event joins nobody and consumes no use")
    void guildDeletedDuringEventDoesNotJoin() {
        final GuildCode code = new GuildCode("ABC1234", 2, UUID.randomUUID(), new ArrayList<>());
        final Guild guild = guildWithCode(code);
        final GuildHandler handler = spyHandler(guild);
        final UUID joinerId = UUID.randomUUID();

        final PluginManager pluginManager = mutatingPluginManager(() -> handler.getGuilds().remove(guild.getId()));

        try (MockedStatic<Bukkit> bukkit = Mockito.mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);
            assertThrows(ExpectationNotMet.class, () -> handler.handleInvite(null, joiner(joinerId), guild, code));
        }

        assertEquals(2, code.getUses(), "a refused join must not eat a code use");
        assertTrue(code.getRedeemers().isEmpty(), "a refused join must not record a redeemer");
        assertEquals(1, guild.getMembers().size(), "a refused join must not add a member");
        assertNull(handler.getGuildByPlayerId(joinerId), "a refused join must not touch the member cache");
    }

    @Test
    @DisplayName("a code revoked during the join event joins nobody and consumes no use")
    void codeRevokedDuringEventDoesNotJoin() {
        final GuildCode code = new GuildCode("ABC1234", 2, UUID.randomUUID(), new ArrayList<>());
        final Guild guild = guildWithCode(code);
        final GuildHandler handler = spyHandler(guild);
        final UUID joinerId = UUID.randomUUID();

        final PluginManager pluginManager = mutatingPluginManager(() -> guild.removeCode(code.getId()));

        try (MockedStatic<Bukkit> bukkit = Mockito.mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);
            assertThrows(ExpectationNotMet.class, () -> handler.handleInvite(null, joiner(joinerId), guild, code));
        }

        assertEquals(2, code.getUses(), "a refused join must not eat a code use");
        assertTrue(code.getRedeemers().isEmpty(), "a refused join must not record a redeemer");
        assertEquals(1, guild.getMembers().size(), "a refused join must not add a member");
        assertNull(handler.getGuildByPlayerId(joinerId));
    }

    @Test
    @DisplayName("the last use consumed during the join event joins nobody and uses never go negative")
    void lastUseConsumedDuringEventDoesNotJoin() {
        final GuildCode code = new GuildCode("ABC1234", 1, UUID.randomUUID(), new ArrayList<>());
        final Guild guild = guildWithCode(code);
        final GuildHandler handler = spyHandler(guild);
        final UUID joinerId = UUID.randomUUID();
        final Player joiner = joiner(joinerId);

        final PluginManager pluginManager = mutatingPluginManager(() -> code.addRedeemer(joiner));

        try (MockedStatic<Bukkit> bukkit = Mockito.mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);
            assertThrows(ExpectationNotMet.class, () -> handler.handleInvite(null, joiner, guild, code));
        }

        assertEquals(0, code.getUses(), "the refused join must not drive uses negative");
        assertEquals(1, code.getRedeemers().size(), "only the listener redemption should be recorded");
        assertEquals(1, guild.getMembers().size(), "a refused join must not add a member");
        assertNull(handler.getGuildByPlayerId(joinerId));
    }

    @Test
    @DisplayName("a guild filled during the join event joins nobody and consumes no use")
    void guildFilledDuringEventDoesNotJoin() {
        final GuildCode code = new GuildCode("ABC1234", 2, UUID.randomUUID(), new ArrayList<>());
        final Guild guild = guildWithCode(code);
        final GuildHandler handler = spyHandler(guild);
        final UUID joinerId = UUID.randomUUID();
        final GuildRole role = new GuildRole("Member", "guilds.roles.member", 9);

        final PluginManager pluginManager = mutatingPluginManager(
                () -> guild.getMembers().add(new GuildMember(UUID.randomUUID(), role)));

        try (MockedStatic<Bukkit> bukkit = Mockito.mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);
            assertThrows(ExpectationNotMet.class, () -> handler.handleInvite(null, joiner(joinerId), guild, code));
        }

        assertEquals(2, code.getUses(), "a refused join must not eat a code use");
        assertTrue(code.getRedeemers().isEmpty(), "a refused join must not record a redeemer");
        assertNull(guild.getMember(joinerId), "a refused join must not add a member");
        assertNull(handler.getGuildByPlayerId(joinerId));
    }
}
