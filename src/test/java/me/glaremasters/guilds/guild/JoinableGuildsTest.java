package me.glaremasters.guilds.guild;

import ch.jalu.configme.SettingsManager;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Covers join-completion name lists: colour codes stripped so suggestions resolve through the
 * guild-name resolver, duplicates collapsed, and invited guilds keeping their leading order.
 */
class JoinableGuildsTest {

    private Guild guildNamed(String name, Guild.Status status, List<UUID> invited) {
        return Guild.builder()
                .id(UUID.randomUUID())
                .name(name)
                .prefix("")
                .status(status)
                .members(new ArrayList<>())
                .invitedMembers(new ArrayList<>(invited))
                .build();
    }

    @Test
    @DisplayName("joinable guilds are deduplicated, colour-stripped and invited-first")
    void joinableGuildsAreDedupedStrippedAndOrdered() {
        final GuildHandler handler = new GuildHandler(Mockito.mock(SettingsManager.class));
        final UUID playerId = UUID.randomUUID();
        final Player player = Mockito.mock(Player.class);
        Mockito.when(player.getUniqueId()).thenReturn(playerId);

        final Guild invitedPublic = guildNamed("§aAlpha", Guild.Status.Public, List.of(playerId));
        final Guild plainPublic = guildNamed("Beta", Guild.Status.Public, List.of());
        final Guild invitedPrivate = guildNamed("§cGamma", Guild.Status.Private, List.of(playerId));
        handler.getGuilds().put(invitedPublic.getId(), invitedPublic);
        handler.getGuilds().put(plainPublic.getId(), plainPublic);
        handler.getGuilds().put(invitedPrivate.getId(), invitedPrivate);

        // Roster iteration order is unspecified, so only the grouping is pinned: invited guilds
        // (each once, stripped) come before the remaining public guild.
        final List<String> joinable = handler.getJoinableGuild(player);
        assertEquals(3, joinable.size(), "the invited public guild must appear once, not twice");
        assertEquals(java.util.Set.of("Alpha", "Gamma"), java.util.Set.copyOf(joinable.subList(0, 2)));
        assertEquals("Beta", joinable.get(2));
        assertEquals(java.util.Set.of("Alpha", "Gamma"), java.util.Set.copyOf(handler.getInvitedGuilds(player)),
                "invited suggestions must be resolvable names without colour codes");
    }
}
