package me.glaremasters.guilds.guild;

import ch.jalu.configme.SettingsManager;
import co.aikar.commands.BukkitCommandIssuer;
import co.aikar.commands.PaperCommandManager;
import me.glaremasters.guilds.messages.Messages;
import me.glaremasters.guilds.utils.PlayerUtils;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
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
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Covers the names shown for an invite code creator and its redeemers. Codes store UUIDs only,
 * and {@link OfflinePlayer#getName()} returns null when a UUID cannot be resolved to a cached
 * name. Passing that null into a message showed a blank creator, and the redeemer list joined
 * with a literal "null". Both players here are offline; one resolves to a name and one does not.
 */
class CodeDisplayNameTest {

    private final UUID unresolvableId = UUID.randomUUID();
    private final UUID knownId = UUID.randomUUID();
    private MockedStatic<Bukkit> bukkit;

    @BeforeEach
    void setUp() {
        final OfflinePlayer unresolvable = Mockito.mock(OfflinePlayer.class);
        Mockito.when(unresolvable.getName()).thenReturn(null);
        Mockito.when(unresolvable.isOnline()).thenReturn(false);

        final OfflinePlayer known = Mockito.mock(OfflinePlayer.class);
        Mockito.when(known.getName()).thenReturn("KnownRedeemer");
        Mockito.when(known.isOnline()).thenReturn(false);

        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(() -> Bukkit.getOfflinePlayer(unresolvableId)).thenReturn(unresolvable);
        bukkit.when(() -> Bukkit.getOfflinePlayer(knownId)).thenReturn(known);
        bukkit.when(() -> Bukkit.getPlayer(unresolvableId)).thenReturn(null);
        bukkit.when(() -> Bukkit.getPlayer(knownId)).thenReturn(null);
    }

    @AfterEach
    void tearDown() {
        bukkit.close();
    }

    @Test
    @DisplayName("an offline player who resolves keeps their name")
    void resolvableOfflineNameIsUsed() {
        assertEquals("KnownRedeemer", PlayerUtils.getPlayerName(knownId));
    }

    @Test
    @DisplayName("an unresolvable player falls back to their UUID instead of null")
    void unresolvableNameFallsBackToUuid() {
        assertEquals(unresolvableId.toString(), PlayerUtils.getPlayerName(unresolvableId));
    }

    @Test
    @DisplayName("the redeemer list shows the fallback and never a literal null")
    void redeemerListUsesFallback() {
        final GuildCode code = new GuildCode("ABC1234", 2, knownId, new ArrayList<>(List.of(unresolvableId, knownId)));
        final Guild guild = new Guild(UUID.randomUUID());
        guild.setCodes(new ArrayList<>(List.of(code)));

        final String redeemers = guild.getRedeemers("ABC1234");

        assertEquals(unresolvableId + ", KnownRedeemer", redeemers);
        assertFalse(redeemers.contains("null"), "an unresolvable redeemer must not render as the text null");
    }

    @Test
    @DisplayName("the code list shows the UUID fallback for an unresolvable creator")
    void codeListCreatorUsesFallback() {
        final Player player = Mockito.mock(Player.class);
        final BukkitCommandIssuer issuer = Mockito.mock(BukkitCommandIssuer.class);
        final PaperCommandManager manager = Mockito.mock(PaperCommandManager.class);
        Mockito.when(manager.getCommandIssuer(player)).thenReturn(issuer);

        final GuildHandler handler = new GuildHandler(Mockito.mock(SettingsManager.class));
        final GuildCode code = new GuildCode("ABC1234", 2, unresolvableId, new ArrayList<>());
        handler.handleCodeList(manager, player, List.of(code));

        Mockito.verify(issuer).sendInfo(Messages.CODES__LIST_ITEM,
                "{code}", "ABC1234",
                "{amount}", "2",
                "{creator}", unresolvableId.toString());
    }

    @Test
    @DisplayName("the code list shows the real name for a resolvable offline creator")
    void codeListCreatorUsesRealName() {
        final Player player = Mockito.mock(Player.class);
        final BukkitCommandIssuer issuer = Mockito.mock(BukkitCommandIssuer.class);
        final PaperCommandManager manager = Mockito.mock(PaperCommandManager.class);
        Mockito.when(manager.getCommandIssuer(player)).thenReturn(issuer);

        final GuildHandler handler = new GuildHandler(Mockito.mock(SettingsManager.class));
        final GuildCode code = new GuildCode("ABC1234", 2, knownId, new ArrayList<>());
        handler.handleCodeList(manager, player, List.of(code));

        Mockito.verify(issuer).sendInfo(Messages.CODES__LIST_ITEM,
                "{code}", "ABC1234",
                "{amount}", "2",
                "{creator}", "KnownRedeemer");
    }
}
