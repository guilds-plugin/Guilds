package me.glaremasters.guilds.listeners

import ch.jalu.configme.SettingsManager
import me.glaremasters.guilds.Guilds
import me.glaremasters.guilds.configuration.sections.GuildSettings
import me.glaremasters.guilds.guild.GuildHandler
import me.glaremasters.guilds.messages.Messages
import net.milkbowl.vault.permission.Permission
import org.bukkit.Bukkit
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerRespawnEvent

class PlayerListener(private val guilds: Guilds, private val settingsManager: SettingsManager, private val guildHandler: GuildHandler, private val permission: Permission) : Listener {

    @EventHandler
    fun PlayerJoinEvent.onMOTD() {
        val guild = guildHandler.getGuild(player) ?: return
        val motd = guild.motd ?: return

        if (!settingsManager.getProperty(GuildSettings.MOTD_ON_LOGIN)) {
            return
        }
        Bukkit.getScheduler().runTaskLater(guilds, Runnable {
            // Revalidated at delivery time: five seconds is long enough to leave, be kicked,
            // have the guild deleted or have the MOTD changed, and none of those should deliver
            // the MOTD captured at join to a player who is no longer in that guild.
            if (!player.isOnline) return@Runnable
            val current = guildHandler.getGuild(player) ?: return@Runnable
            if (current.id != guild.id) return@Runnable
            val motd = current.motd ?: return@Runnable
            guilds.commandManager.getCommandIssuer(player).sendInfo(Messages.MOTD__MOTD, "{motd}", motd)
        }, 100L)
    }

    @EventHandler
    fun PlayerJoinEvent.onLastLoginUpdate() {
        val guild = guildHandler.getGuild(player) ?: return
        val member = guild.getMember(player.uniqueId)

        if (member.joinDate == 0L) {
            member.joinDate = System.currentTimeMillis()
        }

        member.lastLogin = System.currentTimeMillis()
    }

    @EventHandler
    fun PlayerJoinEvent.onUpdateSkullCheck() {
        val guild = guildHandler.getGuild(player) ?: return

        if (!guild.isMaster(player)) {
            return
        }

        guild.updateGuildSkull(player, settingsManager)
    }

    @EventHandler
    fun PlayerJoinEvent.onPermCheck() {
        guildHandler.addGuildPerms(permission, player)
        guildHandler.addRolePerm(permission, player)
    }

    @EventHandler
    fun PlayerQuitEvent.onQuit() {
        // Pending confirmations are session-scoped: retry rights (e.g. topping up the bank
        // and confirming an upgrade again) end at disconnect, and a stale action must not
        // stay confirmable after relogging into a changed guild state.
        guilds.actionHandler.removeAction(player)
    }

    @EventHandler
    fun PlayerRespawnEvent.onRespawn() {
        val guild = guildHandler.getGuild(player) ?: return
        val home = guild.home ?: return

        if (!settingsManager.getProperty(GuildSettings.RESPAWN_AT_HOME)) {
            return
        }

        // A home in an unloaded, deleted or renamed world resolves to a null-world location;
        // assigning it would break the respawn. Leave the default spawn in that case.
        val loc = home.asLocation
        if (loc.world != null) {
            respawnLocation = loc
        }
    }
}
