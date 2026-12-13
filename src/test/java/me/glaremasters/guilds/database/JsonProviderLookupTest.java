package me.glaremasters.guilds.database;

import me.glaremasters.guilds.database.arenas.provider.ArenaJsonProvider;
import me.glaremasters.guilds.database.challenges.provider.ChallengeJsonProvider;
import me.glaremasters.guilds.database.guild.provider.GuildJsonProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonProviderLookupTest {
    @TempDir
    Path tempDir;

    @Test
    void eachProviderFindsCanonicalAndLegacyFileNames() throws IOException {
        Path guilds = Files.createDirectory(tempDir.resolve("guilds"));
        Path arenas = Files.createDirectory(tempDir.resolve("arenas"));
        Path challenges = Files.createDirectory(tempDir.resolve("challenges"));
        Files.createFile(guilds.resolve("canonical.json"));
        Files.createFile(arenas.resolve("legacy.backup"));
        Files.createFile(challenges.resolve("canonical.json"));

        assertTrue(new GuildJsonProvider(guilds.toFile()).guildExists(null, "canonical"));
        assertTrue(new ArenaJsonProvider(arenas.toFile()).arenaExists(null, "legacy"));
        assertTrue(new ChallengeJsonProvider(challenges.toFile()).challengeExists(null, "canonical"));
    }

    @Test
    void guildCreateStillTreatsLegacyBasenameAsExisting() throws IOException {
        Path guilds = Files.createDirectory(tempDir.resolve("guilds"));
        Files.createFile(guilds.resolve("existing.backup"));
        GuildJsonProvider provider = new GuildJsonProvider(guilds.toFile());

        provider.createGuild(null, "existing", "{}");

        assertFalse(Files.exists(guilds.resolve("existing.json")));
    }
}
