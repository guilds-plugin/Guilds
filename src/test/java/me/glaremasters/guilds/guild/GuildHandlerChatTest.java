package me.glaremasters.guilds.guild;

import ch.jalu.configme.SettingsManager;
import me.glaremasters.guilds.configuration.sections.GuildSettings;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GuildHandlerChatTest {

    @Test
    void skipsSpyFormattingWhenThereAreNoSpiesAndLoggingIsDisabled() {
        final RecordingHandler handler = handler(false);
        final Guild guild = mock(Guild.class);

        handler.handleGuildChat(guild, mock(Player.class), "hello");

        assertEquals(List.of("guild"), handler.formats);
    }

    @Test
    void formatsSpyChatOnceAndRoutesItToEachSpy() {
        final RecordingHandler handler = handler(false);
        final Guild guild = mock(Guild.class);
        final Player sender = mock(Player.class);
        final Player spy1 = mock(Player.class);
        final Player spy2 = mock(Player.class);
        handler.getSpies().addAll(List.of(spy1, spy2));
        handler.handleGuildChat(guild, sender, "hello");

        assertEquals(List.of("guild", "spy"), handler.formats);
        org.mockito.Mockito.verify(guild).sendMessage("guild:hello");
        org.mockito.Mockito.verify(spy1).sendMessage("spy:hello");
        org.mockito.Mockito.verify(spy2).sendMessage("spy:hello");
    }

    @Test
    void formatsAndLogsSpyChatWhenLoggingIsEnabledWithoutSpies() {
        final RecordingHandler handler = handler(true);
        final Guild guild = mock(Guild.class);
        final CapturingLog capture = new CapturingLog();
        final Logger logger = Logger.getLogger("Guilds");
        logger.addHandler(capture);
        try {
            handler.handleGuildChat(guild, mock(Player.class), "hello");
        } finally {
            logger.removeHandler(capture);
        }

        assertEquals(List.of("guild", "spy"), handler.formats);
        assertEquals(List.of("spy:hello"), capture.messages);
    }

    @Test
    void formatsAllyMessageOnceForGuildsAndSpyMessageOnceForSpyAndLog() {
        final RecordingHandler handler = handler(true);
        final Guild guild = mock(Guild.class);
        final Guild ally = mock(Guild.class);
        final UUID allyId = UUID.randomUUID();
        when(guild.getAllies()).thenReturn(List.of(allyId));
        handler.getGuilds().put(allyId, ally);
        final Player spy = mock(Player.class);
        handler.getSpies().add(spy);
        final CapturingLog capture = new CapturingLog();
        final Logger logger = Logger.getLogger("Guilds");
        logger.addHandler(capture);
        try {
            handler.handleAllyChat(guild, mock(Player.class), "hello");
        } finally {
            logger.removeHandler(capture);
        }

        assertEquals(List.of("guild", "spy"), handler.formats);
        org.mockito.Mockito.verify(guild).sendMessage("guild:hello");
        org.mockito.Mockito.verify(ally).sendMessage("guild:hello");
        org.mockito.Mockito.verify(spy).sendMessage("spy:hello");
        assertEquals(List.of("spy:hello"), capture.messages);
    }

    @Test
    void placeholderExpansionRunsOnceOnlyWhenConfigured() {
        final AtomicInteger calls = new AtomicInteger();
        final UnaryOperator<String> expansion = message -> {
            calls.incrementAndGet();
            return message.replace("{token}", "value");
        };

        assertEquals("§6Guild: hello {token}", GuildChatFormatter.format(
                "&6{guild}: {message} {token}", "Member", "Player", "Display", "Guild", "hello", null));
        assertEquals("§6Guild: hello value", GuildChatFormatter.format(
                "&6{guild}: {message} {token}", "Member", "Player", "Display", "Guild", "hello", expansion));
        assertEquals(1, calls.get());
    }

    private static RecordingHandler handler(final boolean log) {
        final SettingsManager settings = mock(SettingsManager.class);
        when(settings.getProperty(GuildSettings.GUILD_CHAT_FORMAT)).thenReturn("guild");
        when(settings.getProperty(GuildSettings.ALLY_CHAT_FORMAT)).thenReturn("guild");
        when(settings.getProperty(GuildSettings.SPY_CHAT_FORMAT)).thenReturn("spy");
        when(settings.getProperty(GuildSettings.LOG_GUILD_CHAT)).thenReturn(log);
        when(settings.getProperty(GuildSettings.LOG_ALLY_CHAT)).thenReturn(log);
        return new RecordingHandler(settings);
    }

    private static final class RecordingHandler extends GuildHandler {
        private final List<String> formats = new java.util.ArrayList<>();

        private RecordingHandler(final SettingsManager settings) {
            super(settings);
        }

        @Override
        String chatGenerator(final Guild guild, final Player player, final String format, final String content) {
            formats.add(format);
            return format + ":" + content;
        }
    }

    private static final class CapturingLog extends Handler {
        private final List<String> messages = new java.util.ArrayList<>();

        @Override
        public void publish(final LogRecord record) {
            messages.add(record.getMessage());
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }
}
