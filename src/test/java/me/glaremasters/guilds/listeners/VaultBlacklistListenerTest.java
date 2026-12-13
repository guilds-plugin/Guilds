package me.glaremasters.guilds.listeners;

import ch.jalu.configme.SettingsManager;
import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.configuration.sections.GuildVaultSettings;
import me.glaremasters.guilds.guild.GuildHandler;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class VaultBlacklistListenerTest {

    @Test
    void matchesColoredLoreByCaseSensitiveSubstring() {
        assertTrue(VaultBlacklistListener.containsBlacklistedLore(
                Arrays.asList("Safe text", "&cForbidden item"), Collections.singletonList("bidden")));
    }

    @Test
    void ignoresEmptyEntriesAndPreservesCaseSensitiveComparison() {
        assertFalse(VaultBlacklistListener.containsBlacklistedLore(
                Collections.singletonList("Forbidden item"), Arrays.asList("", "FORBIDDEN")));
    }

    @Test
    void scansEveryBlacklistEntryAndLoreLine() {
        assertTrue(VaultBlacklistListener.containsBlacklistedLore(
                Arrays.asList("First line", "Second blocked line"), Arrays.asList("missing", "blocked")));
    }

    @Test
    void noMatchLeavesLoreAllowed() {
        assertFalse(VaultBlacklistListener.containsBlacklistedLore(
                Arrays.asList("First line", "Second line"), Arrays.asList("blocked", "forbidden")));
    }

    @Test
    void readsItemMetaAndLoreOnceWhileCheckingTheEvent() {
        final Guilds guilds = mock(Guilds.class);
        final GuildHandler guildHandler = mock(GuildHandler.class);
        final SettingsManager settings = mock(SettingsManager.class);
        final Player player = mock(Player.class);
        final ItemStack item = mock(ItemStack.class);
        final ItemMeta itemMeta = mock(ItemMeta.class);
        final InventoryClickEvent event = mock(InventoryClickEvent.class);
        when(guildHandler.getOpened()).thenReturn(Collections.singletonList(player));
        when(settings.getProperty(GuildVaultSettings.BLACKLIST_MATERIALS)).thenReturn(Collections.emptyList());
        when(settings.getProperty(GuildVaultSettings.BLACKLIST_NAMES)).thenReturn(Collections.emptyList());
        when(settings.getProperty(GuildVaultSettings.BLACKLIST_LORES)).thenReturn(Collections.emptyList());
        when(event.isCancelled()).thenReturn(false);
        when(event.getWhoClicked()).thenReturn(player);
        when(event.getClick()).thenReturn(ClickType.LEFT);
        when(event.getCurrentItem()).thenReturn(item);
        when(item.getType()).thenReturn(Material.STONE);
        when(item.hasItemMeta()).thenReturn(true);
        when(item.getItemMeta()).thenReturn(itemMeta);
        when(itemMeta.hasDisplayName()).thenReturn(false);
        when(itemMeta.hasLore()).thenReturn(true);
        when(itemMeta.getLore()).thenReturn(Collections.singletonList("Lore"));

        new VaultBlacklistListener(guilds, guildHandler, settings).onItemClick(event);

        verify(item).getItemMeta();
        verify(itemMeta).getLore();
    }
}
