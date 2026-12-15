package me.glaremasters.guilds.guis

import ch.jalu.configme.SettingsManager
import co.aikar.commands.ACFBukkitUtil
import co.aikar.commands.PaperCommandManager
import dev.triumphteam.gui.guis.Gui
import dev.triumphteam.gui.guis.GuiItem
import me.glaremasters.guilds.Guilds
import me.glaremasters.guilds.configuration.sections.CooldownSettings
import me.glaremasters.guilds.configuration.sections.GuildInfoSettings
import me.glaremasters.guilds.cooldowns.Cooldown
import me.glaremasters.guilds.cooldowns.CooldownHandler
import me.glaremasters.guilds.exte.addBackground
import me.glaremasters.guilds.guild.Guild
import me.glaremasters.guilds.guild.GuildHandler
import me.glaremasters.guilds.guild.GuildRolePerm
import me.glaremasters.guilds.messages.Messages
import me.glaremasters.guilds.utils.EconomyUtils
import me.glaremasters.guilds.utils.GuiUtils
import me.glaremasters.guilds.utils.StringUtils
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import java.util.concurrent.TimeUnit

class InfoGUI(private val guilds: Guilds, private val settingsManager: SettingsManager, private val guildHandler: GuildHandler, private val cooldownHandler: CooldownHandler, private val manager: PaperCommandManager) {

    fun get(guild: Guild, player: Player): Gui {
        val name = settingsManager.getProperty(GuildInfoSettings.GUI_NAME).replace("{name}", guild.name).replace("{prefix}", guild.prefix)
        val gui = Gui(3, StringUtils.color(name))

        gui.setDefaultClickAction {
            it.isCancelled = true
        }

        addItems(gui, guild, player)
        addBackground(gui)
        return gui
    }

    // The registered instance only: a stale GUI for a deleted guild still lists its old
    // members, and membership alone would let its home button teleport after deletion.
    private fun isMember(guild: Guild, player: Player): Boolean =
        guildHandler.getGuild(guild.id) === guild && guild.getMember(player.uniqueId) != null

    private fun addItems(gui: Gui, guild: Guild, player: Player) {
        val member = isMember(guild, player)
        val tier = guildHandler.getGuildTier(guild.tier.level)!!

        val statusMaterial = if (guild.isPrivate) settingsManager.getProperty(GuildInfoSettings.STATUS_MATERIAL_PRIVATE) else settingsManager.getProperty(GuildInfoSettings.STATUS_MATERIAL_PUBLIC)
        val statusString = if (guild.isPrivate) settingsManager.getProperty(GuildInfoSettings.STATUS_PRIVATE) else settingsManager.getProperty(GuildInfoSettings.STATUS_PUBLIC)
        val home = if (guild.home == null) settingsManager.getProperty(GuildInfoSettings.HOME_EMPTY) else ACFBukkitUtil.blockLocationToString(guild.home.asLocation)
        val motd = if (guild.motd == null) "" else guild.motd

        generateItem(gui, settingsManager.getProperty(GuildInfoSettings.TIER_DISPLAY), settingsManager.getProperty(GuildInfoSettings.TIER_MATERIAL), settingsManager.getProperty(GuildInfoSettings.TIER_NAME), settingsManager.getProperty(GuildInfoSettings.TIER_LORE).map { l -> l.replace("{tier}", tier.name) }, 2, 3)
        generateItem(gui, settingsManager.getProperty(GuildInfoSettings.BANK_DISPLAY), settingsManager.getProperty(GuildInfoSettings.BANK_MATERIAL), settingsManager.getProperty(GuildInfoSettings.BANK_NAME), settingsManager.getProperty(GuildInfoSettings.BANK_LORE).map { l -> l.replace("{current}", EconomyUtils.format(guild.balance)).replace("{max}", EconomyUtils.format(tier.maxBankBalance)) }, 2, 4)
        generateMembersItem(gui, guild, player)
        generateItem(gui, settingsManager.getProperty(GuildInfoSettings.STATUS_DISPLAY), statusMaterial, settingsManager.getProperty(GuildInfoSettings.STATUS_NAME), settingsManager.getProperty(GuildInfoSettings.STATUS_LORE).map { l -> l.replace("{status}", statusString) }, 2, 6)
        // Non-members see only the public information already shown in the guild list (name,
        // status, tier, bank, member count). Home coordinates, the MOTD and vault access are
        // member-only; the MOTD was never public on any existing surface, private guild or not.
        if (member) {
            generateHomeItem(gui, guild, player, home)
            generateVaultItem(gui, guild, player)
            generateItem(gui, settingsManager.getProperty(GuildInfoSettings.MOTD_DISPLAY), settingsManager.getProperty(GuildInfoSettings.MOTD_MATERIAL), settingsManager.getProperty(GuildInfoSettings.MOTD_NAME), settingsManager.getProperty(GuildInfoSettings.MOTD_LORE).map { l -> l.replace("{motd}", motd) }, 1, 5)
        }
    }

    private fun generateItem(gui: Gui, add: Boolean, material: String, name: String, lore: List<String>, x: Int, y: Int) {
        if (!add) {
            return
        }
        val item = GuiItem(GuiUtils.createItem(material, name, lore))
        item.setAction { event ->
            event.isCancelled = true
        }
        gui.setItem(x, y, item)
    }

    private fun generateMembersItem(gui: Gui, guild: Guild, player: Player) {
        if (!settingsManager.getProperty(GuildInfoSettings.MEMBERS_DISPLAY)) {
            return
        }
        val tier = guildHandler.getGuildTier(guild.tier.level)!!
        val item = GuiItem(GuiUtils.createItem(settingsManager.getProperty(GuildInfoSettings.MEMBERS_MATERIAL), settingsManager.getProperty(GuildInfoSettings.MEMBERS_NAME), settingsManager.getProperty(GuildInfoSettings.MEMBERS_LORE).map { l -> l.replace("{current}", guild.members.size.toString()).replace("{max}", tier.maxMembers.toString()).replace("{online}", guild.onlineMembers.size.toString()) }))
        item.setAction { event ->
            event.isCancelled = true
            // Same stale-GUI identity recheck as the home and vault buttons above.
            if (guildHandler.getGuild(guild.id) !== guild) {
                return@setAction
            }
            guilds.guiHandler.members.get(guild, player).open(event.whoClicked)
        }
        gui.setItem(2, 5, item)
    }

    private fun generateHomeItem(gui: Gui, guild: Guild, player: Player, home: String) {
        val cooldownName = Cooldown.Type.Home.name
        if (!settingsManager.getProperty(GuildInfoSettings.HOME_DISPLAY)) {
            return
        }
        val item = GuiItem(GuiUtils.createItem(settingsManager.getProperty(GuildInfoSettings.HOME_MATERIAL), settingsManager.getProperty(GuildInfoSettings.HOME_NAME), settingsManager.getProperty(GuildInfoSettings.HOME_LORE).map { l -> l.replace("{coords}", home) }))
        item.setAction { event ->
            event.isCancelled = true
            // Rechecked at click time: membership may have changed while this GUI sat open.
            // Before the cooldown check so a stale click does not consume one.
            if (!isMember(guild, player)) {
                return@setAction
            }
            if (cooldownHandler.hasCooldown(cooldownName, player.uniqueId)) {
                manager.getCommandIssuer(player).sendInfo(Messages.HOME__COOLDOWN, "{amount}", cooldownHandler.getRemaining(cooldownName, player.uniqueId).toString())
                return@setAction
            }
            if (!settingsManager.getProperty(GuildInfoSettings.HOME_TELEPORT)) {
                return@setAction
            }
            if (guild.home == null) {
                manager.getCommandIssuer(player).sendInfo(Messages.HOME__NO_HOME_SET)
                return@setAction
            }
            val uuid = player.uniqueId
            if (settingsManager.getProperty(CooldownSettings.WU_HOME_ENABLED) && !player.hasPermission("guilds.warmup.bypass")) {
                val initial = player.location
                val delay = settingsManager.getProperty(CooldownSettings.WU_HOME)
                manager.getCommandIssuer(player).sendInfo(Messages.HOME__WARMUP, "{amount}", delay.toString())
                Guilds.newChain<Any>().delay(delay, TimeUnit.SECONDS).sync {
                    val online = Bukkit.getPlayer(uuid) ?: return@sync
                    val issuer = guilds.commandManager.getCommandIssuer(online)

                    val current = guildHandler.getGuildByPlayerId(uuid)
                    if (current?.id != guild.id) {
                        issuer.sendInfo(Messages.HOME__CANCELLED)
                        return@sync
                    }

                    val freshHome = current.home
                    if (freshHome == null) {
                        issuer.sendInfo(Messages.HOME__NO_HOME_SET)
                        return@sync
                    }

                    val dest = freshHome.asLocation
                    val curr = online.location
                    if (curr.world != initial.world || initial.distance(curr) > 1) {
                        issuer.sendInfo(Messages.HOME__CANCELLED)
                    } else if (dest.world != null && online.teleport(dest)) {
                        issuer.sendInfo(Messages.HOME__TELEPORTED)
                    } else {
                        issuer.sendInfo(Messages.HOME__CANCELLED)
                    }
                }.execute()
            } else {
                val dest = guild.home.asLocation
                if (dest.world != null && player.teleport(dest)) {
                    manager.getCommandIssuer(player).sendInfo(Messages.HOME__TELEPORTED)
                } else {
                    manager.getCommandIssuer(player).sendInfo(Messages.HOME__CANCELLED)
                }
            }
            cooldownHandler.addCooldown(player, cooldownName, settingsManager.getProperty(CooldownSettings.HOME), TimeUnit.SECONDS)
        }
        gui.setItem(2, 7, item)
    }

    private fun generateVaultItem(gui: Gui, guild: Guild, player: Player) {
        if (!settingsManager.getProperty(GuildInfoSettings.VAULT_DISPLAY)) {
            return
        }
        val item = GuiItem(GuiUtils.createItem(settingsManager.getProperty(GuildInfoSettings.VAULT_MATERIAL), settingsManager.getProperty(GuildInfoSettings.VAULT_NAME), settingsManager.getProperty(GuildInfoSettings.VAULT_LORE)))
        item.setAction { event ->
            event.isCancelled = true
            if (!isMember(guild, player) || !guild.memberHasPermission(player, GuildRolePerm.OPEN_VAULT)) {
                return@setAction
            }
            guilds.guiHandler.vaults.get(guild, player).open(event.whoClicked)
        }
        gui.setItem(3, 5, item)
    }
}
