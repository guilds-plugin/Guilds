package me.glaremasters.guilds.listeners;

import ch.jalu.configme.SettingsManager;
import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.actions.ActionHandler;
import me.glaremasters.guilds.actions.ConfirmAction;
import me.glaremasters.guilds.guild.GuildHandler;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerQuitEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Covers pending confirmations being cleared when the player disconnects, so a stale action
 * cannot be confirmed after relogging into changed guild state, while actions of other
 * players are untouched.
 */
class PlayerListenerQuitTest {

    @Test
    @DisplayName("quitting clears only the quitting player's pending action")
    void quitClearsPendingAction() {
        final ActionHandler actionHandler = new ActionHandler();
        final Guilds guilds = Mockito.mock(Guilds.class);
        Mockito.when(guilds.getActionHandler()).thenReturn(actionHandler);

        final Player player = Mockito.mock(Player.class);
        final Player bystander = Mockito.mock(Player.class);
        final ConfirmAction action = Mockito.mock(ConfirmAction.class);
        actionHandler.addAction(player, action);
        actionHandler.addAction(bystander, Mockito.mock(ConfirmAction.class));
        assertNotNull(actionHandler.getAction(player));

        final PlayerListener listener = new PlayerListener(
                guilds,
                Mockito.mock(SettingsManager.class),
                Mockito.mock(GuildHandler.class),
                Mockito.mock(Permission.class));
        final PlayerQuitEvent event = Mockito.mock(PlayerQuitEvent.class);
        Mockito.when(event.getPlayer()).thenReturn(player);

        listener.onQuit(event);

        assertNull(actionHandler.getAction(player), "the quitting player's pending action must be cleared");
        assertNotNull(actionHandler.getAction(bystander), "other players' pending actions must survive");
    }
}
