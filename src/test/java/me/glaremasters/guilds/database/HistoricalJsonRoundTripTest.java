package me.glaremasters.guilds.database;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.database.guild.provider.GuildJsonProvider;
import me.glaremasters.guilds.guild.Guild;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class HistoricalJsonRoundTripTest {
    @TempDir
    Path tempDir;

    @Test
    void releasedGuildJsonRetainsPersistedFieldsAfterReadWriteRead() throws Exception {
        Field gsonField = Guilds.class.getDeclaredField("gson");
        gsonField.setAccessible(true);
        Gson previous = (Gson) gsonField.get(null);
        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        gsonField.set(null, gson);
        try {
            Path directory = Files.createDirectory(tempDir.resolve("data"));
            Path fixture = directory.resolve("7fa2eb11-2a98-4e50-9e7f-3a123a7b7451.json");
            try (InputStream input = getClass().getResourceAsStream("/compat/3.5.7.3-guild.json")) {
                assertNotNull(input, "historical schema fixture should be available");
                Files.copy(input, fixture, StandardCopyOption.REPLACE_EXISTING);
            }

            GuildJsonProvider provider = new GuildJsonProvider(directory.toFile());
            Guild firstRead = provider.getGuild(null, "7fa2eb11-2a98-4e50-9e7f-3a123a7b7451");
            assertEquals("LegacyGuild", firstRead.getName());
            assertEquals(1, firstRead.getMembers().size());
            assertEquals(1, firstRead.getVaults().size());
            provider.updateGuild(null, firstRead.getId().toString(), gson.toJson(firstRead, Guild.class));

            Guild secondRead = provider.getGuild(null, firstRead.getId().toString());
            assertEquals(firstRead.getId(), secondRead.getId());
            assertEquals(firstRead.getName(), secondRead.getName());
            assertEquals(firstRead.getPrefix(), secondRead.getPrefix());
            assertEquals(firstRead.getMotd(), secondRead.getMotd());
            assertEquals(firstRead.getGuildMaster().getUuid(), secondRead.getGuildMaster().getUuid());
            assertEquals(firstRead.getMembers().get(0).getRole().getLevel(), secondRead.getMembers().get(0).getRole().getLevel());
            assertEquals(firstRead.getInvitedMembers(), secondRead.getInvitedMembers());
            assertEquals(firstRead.getVaults(), secondRead.getVaults());
            assertEquals(firstRead.getCreationDate(), secondRead.getCreationDate());
        } finally {
            gsonField.set(null, previous);
        }
    }
}
