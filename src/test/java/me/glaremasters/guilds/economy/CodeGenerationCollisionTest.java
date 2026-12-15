package me.glaremasters.guilds.economy;

import ch.jalu.configme.SettingsManager;
import co.aikar.commands.CommandIssuer;
import co.aikar.commands.CommandManager;
import me.glaremasters.guilds.commands.codes.CommandCode;
import me.glaremasters.guilds.configuration.sections.CodeSettings;
import me.glaremasters.guilds.exceptions.ExpectationNotMet;
import me.glaremasters.guilds.guild.Guild;
import me.glaremasters.guilds.guild.GuildCode;
import me.glaremasters.guilds.guild.GuildHandler;
import me.glaremasters.guilds.utils.StringUtils;
import org.bukkit.entity.Player;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers invite code creation colliding with an existing code. Codes are stored per guild but
 * redeemed by a server-wide first match, so a duplicate in another guild aliases the two:
 * redeeming it joins and consumes in whichever guild is found first. Creation used to generate
 * once and append unchecked.
 */
class CodeGenerationCollisionTest {

    private Player player;
    private AcfCommandContext context;
    private GuildHandler guildHandler;
    private SettingsManager settingsManager;
    private Guild guild;
    private Guild otherGuild;

    @BeforeEach
    void setUp() {
        player = Mockito.mock(Player.class);
        Mockito.when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        Mockito.when(player.getName()).thenReturn("Tester");

        final CommandIssuer issuer = Mockito.mock(CommandIssuer.class);
        final CommandManager manager = Mockito.mock(CommandManager.class);
        Mockito.when(manager.getCommandIssuer(player)).thenReturn(issuer);
        context = new AcfCommandContext(manager, issuer);

        settingsManager = Mockito.mock(SettingsManager.class);
        Mockito.when(settingsManager.getProperty(CodeSettings.CODE_LENGTH)).thenReturn(7);
        Mockito.when(settingsManager.getProperty(CodeSettings.ACTIVE_CODE_AMOUNT)).thenReturn(10);

        guildHandler = Mockito.mock(GuildHandler.class);
        Mockito.when(guildHandler.getGuildByCode(Mockito.anyString()))
                .thenAnswer(invocation -> "TAKEN12".equals(invocation.getArgument(0)) ? otherGuild : null);

        guild = Guild.builder()
                .id(UUID.randomUUID())
                .name("TestGuild")
                .prefix("")
                .members(new ArrayList<>())
                .codes(new ArrayList<>())
                .build();
        otherGuild = Guild.builder()
                .id(UUID.randomUUID())
                .name("OtherGuild")
                .prefix("")
                .members(new ArrayList<>())
                .codes(new ArrayList<>(List.of(new GuildCode("TAKEN12", 2, UUID.randomUUID(), new ArrayList<>()))))
                .build();
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    private CommandCode command() {
        final CommandCode command = new CommandCode();
        command.setGuildHandler(guildHandler);
        command.setSettingsManager(settingsManager);
        return command;
    }

    @Test
    @DisplayName("a generated code colliding with another guild is regenerated until unique")
    void collidingCodesAreRegenerated() {
        try (MockedStatic<StringUtils> strings = Mockito.mockStatic(StringUtils.class)) {
            strings.when(() -> StringUtils.generateString(7)).thenReturn("TAKEN12", "TAKEN12", "FRESH99");

            command().create(player, guild, 1);
        }

        assertEquals(1, guild.getCodes().size());
        assertEquals("FRESH99", guild.getCodes().get(0).getId(), "only the unique generated code should be stored");
        assertEquals(1, otherGuild.getCodes().size(), "the other guild's codes should be untouched");
        assertEquals("TAKEN12", otherGuild.getCodes().get(0).getId());
    }

    @Test
    @DisplayName("a generator that always collides fails after bounded attempts and stores nothing")
    void alwaysCollidingGenerationFails() {
        try (MockedStatic<StringUtils> strings = Mockito.mockStatic(StringUtils.class)) {
            strings.when(() -> StringUtils.generateString(7)).thenReturn("TAKEN12");

            assertThrows(ExpectationNotMet.class, () -> command().create(player, guild, 1));
        }

        assertTrue(guild.getCodes().isEmpty(), "a failed generation must not store a duplicate code");
    }
}
