package me.glaremasters.guilds.guild;

import ch.jalu.configme.SettingsManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Covers the leaf alliance helpers deduplicating by guild id, removal purging every occurrence
 * (including duplicates already present in saved data), and name lookup tolerating a missing
 * guild instead of throwing.
 */
class GuildAllyTest {

    private static Guild guildWith(List<UUID> allies, List<UUID> pending) {
        return Guild.builder()
                .id(UUID.randomUUID())
                .name("TestGuild")
                .prefix("")
                .members(new ArrayList<>())
                .allies(allies)
                .pendingAllies(pending)
                .build();
    }

    @Test
    @DisplayName("adding the same ally twice stores it once")
    void addAllyDeduplicates() {
        final Guild guild = guildWith(new ArrayList<>(), new ArrayList<>());
        final Guild ally = guildWith(new ArrayList<>(), new ArrayList<>());

        guild.addAlly(ally);
        guild.addAlly(ally);

        assertEquals(List.of(ally.getId()), guild.getAllies());
    }

    @Test
    @DisplayName("adding the same pending ally twice stores it once")
    void addPendingAllyDeduplicates() {
        final Guild guild = guildWith(new ArrayList<>(), new ArrayList<>());
        final Guild ally = guildWith(new ArrayList<>(), new ArrayList<>());

        guild.addPendingAlly(ally);
        guild.addPendingAlly(ally);

        assertEquals(List.of(ally.getId()), guild.getPendingAllies());
    }

    @Test
    @DisplayName("removing an ally purges every stored occurrence")
    void removeAllyPurgesDuplicates() {
        final Guild ally = guildWith(new ArrayList<>(), new ArrayList<>());
        final Guild guild = guildWith(new ArrayList<>(List.of(ally.getId(), ally.getId())), new ArrayList<>());

        guild.removeAlly(ally);

        assertEquals(List.of(), guild.getAllies());
    }

    @Test
    @DisplayName("removing a pending ally purges every stored occurrence")
    void removePendingAllyPurgesDuplicates() {
        final Guild ally = guildWith(new ArrayList<>(), new ArrayList<>());
        final Guild guild = guildWith(new ArrayList<>(), new ArrayList<>(List.of(ally.getId(), ally.getId())));

        guild.removePendingAlly(ally);

        assertEquals(List.of(), guild.getPendingAllies());
    }

    @Test
    @DisplayName("looking up a missing guild by id returns null instead of throwing")
    void getNameByIdForMissingGuildIsNull() {
        final GuildHandler handler = new GuildHandler(Mockito.mock(SettingsManager.class));

        assertNull(handler.getNameById(UUID.randomUUID()));
    }
}
