package me.glaremasters.guilds.guild;

import ch.jalu.configme.SettingsManager;
import co.aikar.commands.BukkitCommandIssuer;
import co.aikar.commands.PaperCommandManager;
import me.glaremasters.guilds.configuration.sections.GuildSettings;
import me.glaremasters.guilds.messages.Messages;
import org.bukkit.Bukkit;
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

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

/**
 * Covers ally fan-out tolerating a stored ally id with no live guild (legacy or corrupt data):
 * the missing entry is skipped, delivery and deletion notification still reach the valid
 * allies after it, and the stored list is left untouched.
 */
class GuildHandlerMissingAllyTest {

    private MockedStatic<Bukkit> bukkit;
    private RecordingHandler handler;
    private Guild doomed;
    private UUID missingId;
    private Player playerA;
    private Player playerB;
    private BukkitCommandIssuer issuerA;
    private BukkitCommandIssuer issuerB;

    private static final class RecordingHandler extends GuildHandler {
        private RecordingHandler(final SettingsManager settings) {
            super(settings);
        }

        @Override
        String chatGenerator(final Guild guild, final Player player, final String format, final String content) {
            return format + ":" + content;
        }
    }

    private Guild guildWithOnlineMember(String name, Player player) {
        final GuildMember member = new GuildMember(player.getUniqueId(), new GuildRole("Member", "guilds.roles.member", 3));
        return Guild.builder()
                .id(UUID.randomUUID())
                .name(name)
                .prefix("")
                .members(new ArrayList<>(List.of(member)))
                .build();
    }

    @BeforeEach
    void setUp() {
        bukkit = Mockito.mockStatic(Bukkit.class);

        final SettingsManager settings = Mockito.mock(SettingsManager.class);
        when(settings.getProperty(GuildSettings.ALLY_CHAT_FORMAT)).thenReturn("guild");
        when(settings.getProperty(GuildSettings.SPY_CHAT_FORMAT)).thenReturn("spy");
        when(settings.getProperty(GuildSettings.LOG_ALLY_CHAT)).thenReturn(false);
        handler = new RecordingHandler(settings);

        missingId = UUID.randomUUID();

        playerA = Mockito.mock(Player.class);
        Mockito.when(playerA.getUniqueId()).thenReturn(UUID.randomUUID());
        playerB = Mockito.mock(Player.class);
        Mockito.when(playerB.getUniqueId()).thenReturn(UUID.randomUUID());

        final Guild allyA = guildWithOnlineMember("AllyA", playerA);
        final Guild allyB = guildWithOnlineMember("AllyB", playerB);
        handler.getGuilds().put(allyA.getId(), allyA);
        handler.getGuilds().put(allyB.getId(), allyB);

        doomed = Guild.builder()
                .id(UUID.randomUUID())
                .name("Doomed")
                .prefix("")
                .members(new ArrayList<>())
                .allies(new ArrayList<>(List.of(allyA.getId(), missingId, allyB.getId())))
                .build();

        bukkit.when(() -> Bukkit.getPlayer(playerA.getUniqueId())).thenReturn(playerA);
        bukkit.when(() -> Bukkit.getPlayer(playerB.getUniqueId())).thenReturn(playerB);

        issuerA = Mockito.mock(BukkitCommandIssuer.class);
        issuerB = Mockito.mock(BukkitCommandIssuer.class);
    }

    @AfterEach
    void tearDown() {
        bukkit.close();
    }

    @Test
    @DisplayName("notifyAllies skips a missing guild and still notifies the remaining allies")
    void notifyAlliesSkipsMissing() {
        final PaperCommandManager manager = Mockito.mock(PaperCommandManager.class);
        when(manager.getCommandIssuer(playerA)).thenReturn(issuerA);
        when(manager.getCommandIssuer(playerB)).thenReturn(issuerB);

        assertDoesNotThrow(() -> handler.notifyAllies(doomed, manager));

        Mockito.verify(issuerA).sendInfo(Mockito.eq(Messages.DELETE__NOTIFY_ALLIES), Mockito.any(String[].class));
        Mockito.verify(issuerB).sendInfo(Mockito.eq(Messages.DELETE__NOTIFY_ALLIES), Mockito.any(String[].class));
        assertEquals(List.of(doomed.getAllies().get(0), missingId, doomed.getAllies().get(2)), doomed.getAllies(),
                "the stored ally list must be left untouched");
        assertEquals(3, doomed.getAllies().size());
    }

    @Test
    @DisplayName("ally chat skips a missing guild and still delivers to the remaining allies")
    void handleAllyChatSkipsMissing() {
        assertDoesNotThrow(() -> handler.handleAllyChat(doomed, Mockito.mock(Player.class), "hello"));

        Mockito.verify(playerA).sendMessage("guild:hello");
        Mockito.verify(playerB).sendMessage("guild:hello");
        assertEquals(3, doomed.getAllies().size(), "the stored ally list must be left untouched");
    }
}
