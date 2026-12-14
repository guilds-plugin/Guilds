package me.glaremasters.guilds.guild;

import ch.jalu.configme.SettingsManager;
import me.glaremasters.guilds.api.events.GuildJoinEvent;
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
}
