package me.glaremasters.guilds.guild;

import ch.jalu.configme.SettingsManager;
import me.glaremasters.guilds.configuration.sections.GuildSettings;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers {@link GuildHandler#blacklistCheck}. With case sensitivity on, the proposed name must
 * contain a blacklisted word. The comparison used to run the other way round, so a name that
 * merely contained a blacklisted word passed while a substring of one was refused.
 */
class GuildHandlerBlacklistTest {

    private static SettingsManager settings(final boolean caseSensitive) {
        final SettingsManager settings = Mockito.mock(SettingsManager.class);
        Mockito.when(settings.getProperty(GuildSettings.BLACKLIST_SENSITIVE)).thenReturn(caseSensitive);
        Mockito.when(settings.getProperty(GuildSettings.BLACKLIST_WORDS)).thenReturn(List.of("crap", "ass", "stupid"));
        return settings;
    }

    private static GuildHandler handler(final SettingsManager settings) {
        return new GuildHandler(settings);
    }

    @Test
    @DisplayName("case sensitive: a name containing a blacklisted word is rejected")
    void sensitiveNameContainingWordIsRejected() {
        final SettingsManager settings = settings(true);
        assertTrue(handler(settings).blacklistCheck("crapguild", settings));
    }

    @Test
    @DisplayName("case sensitive: a substring of a blacklisted word is allowed")
    void sensitiveSubstringOfWordIsAllowed() {
        final SettingsManager settings = settings(true);
        assertFalse(handler(settings).blacklistCheck("cr", settings));
    }

    @Test
    @DisplayName("case sensitive: the exact blacklisted word is rejected")
    void sensitiveExactWordIsRejected() {
        final SettingsManager settings = settings(true);
        assertTrue(handler(settings).blacklistCheck("crap", settings));
    }

    @Test
    @DisplayName("case insensitive: only an exact match ignoring case is rejected")
    void insensitiveEqualsIgnoringCaseOnly() {
        final SettingsManager settings = settings(false);
        final GuildHandler handler = handler(settings);
        assertTrue(handler.blacklistCheck("CRAP", settings));
        assertFalse(handler.blacklistCheck("crapguild", settings));
        assertFalse(handler.blacklistCheck("cr", settings));
    }
}
