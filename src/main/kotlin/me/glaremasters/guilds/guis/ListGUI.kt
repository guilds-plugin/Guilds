package me.glaremasters.guilds.guis

import ch.jalu.configme.SettingsManager
import co.aikar.commands.ACFBukkitUtil
import dev.triumphteam.gui.guis.GuiItem
import dev.triumphteam.gui.guis.PaginatedGui
import me.glaremasters.guilds.Guilds
import me.glaremasters.guilds.configuration.sections.GuildInfoSettings
import me.glaremasters.guilds.configuration.sections.GuildListSettings
import me.glaremasters.guilds.exte.addBottom
import me.glaremasters.guilds.guild.Guild
import me.glaremasters.guilds.guild.GuildHandler
import me.glaremasters.guilds.guild.GuildSkull
import me.glaremasters.guilds.messages.Messages
import me.glaremasters.guilds.utils.EconomyUtils
import me.glaremasters.guilds.utils.GuiUtils
import me.glaremasters.guilds.utils.MessageUtils
import me.glaremasters.guilds.utils.StringUtils
import org.bukkit.entity.Player
import java.text.SimpleDateFormat
import java.util.*
import kotlin.Comparator
import kotlin.collections.ArrayList

/**
 * The guild master's display name, for use in a lore or name placeholder.
 *
 * Both the stored [me.glaremasters.guilds.guild.GuildMember] and the resolved
 * [org.bukkit.OfflinePlayer] expose a nullable name, so dereferencing it here used to throw and
 * take the whole `/guilds list` GUI down for every player whenever a single guild had an
 * unresolvable master.
 *
 * Shared with the placeholder expansion, which resolves the master's name for `%guilds_master%`.
 *
 * @return the master's name, or `"Master"` when it cannot be resolved
 */
internal fun Guild.guildMasterName(): String = this.guildMaster?.name ?: "Master"

class ListGUI(private val guilds: Guilds, private val settingsManager: SettingsManager, private val guildHandler: GuildHandler) {

    fun get(player: Player): PaginatedGui {
            val name = settingsManager.getProperty(GuildListSettings.GUILD_LIST_NAME)
            val gui = PaginatedGui(6, 45, StringUtils.color(name))

            gui.setDefaultClickAction { event ->
                event.isCancelled = true
            }

            createListItems(gui, player)
            addBottom(gui)
            createButtons(gui)

            return gui
        }

    private fun createButtons(gui: PaginatedGui) {
        val next = GuiItem(GuiUtils.createItem(settingsManager.getProperty(GuildListSettings.GUILD_LIST_NEXT_PAGE_ITEM), settingsManager.getProperty(GuildListSettings.GUILD_LIST_NEXT_PAGE_ITEM_NAME), emptyList()))
        next.setAction {
            gui.next()
        }

        val back = GuiItem(GuiUtils.createItem(settingsManager.getProperty(GuildListSettings.GUILD_LIST_PREVIOUS_PAGE_ITEM), settingsManager.getProperty(GuildListSettings.GUILD_LIST_PREVIOUS_PAGE_ITEM_NAME), emptyList()))
        back.setAction {
            gui.previous()
        }

        gui.setItem(6, 9, next)
        gui.setItem(6, 1, back)
    }

    private fun createListItems(gui: PaginatedGui, player: Player) {
        val unknownDate = MessageUtils.asString(player, guilds.commandManager, Messages.GUI__UNKNOWN_DATE)
        val guilds = guildHandler.guilds.values.toMutableList()

        // Locale.ROOT: on a Turkish-locale JVM the default locale uppercases "i" to "İ" and misses
        // the match below.
        when (settingsManager.getProperty(GuildListSettings.GUILD_LIST_SORT).uppercase(Locale.ROOT)) {
            "TIER" -> guilds.sortWith(Comparator.comparingInt { g: Guild -> g.tier.level }.reversed())
            "MEMBERS" -> guilds.sortWith(Comparator.comparingInt { g: Guild -> g.members.size }.reversed())
            "BALANCE" -> guilds.sortWith(Comparator.comparingDouble { obj: Guild -> obj.balance }.reversed())
            "WINS" -> guilds.sortWith(Comparator.comparingInt { g: Guild -> g.guildScore.wins }.reversed())
            "NAME" -> guilds.sortWith(Comparator.comparing { obj: Guild -> ACFBukkitUtil.removeColors(obj.name).lowercase(Locale.ROOT) })
            "AGE" -> guilds.sortWith(Comparator.comparingLong { obj: Guild -> obj.creationDate })
            "LOADED" -> {
            }
        }

        guilds.forEach { guild ->
            gui.addItem(setListItem(guild, player, unknownDate))
        }
    }

    private fun setListItem(guild: Guild, player: Player, unknownDate: String): GuiItem {
        val defaultUrl = settingsManager.getProperty(GuildListSettings.GUILD_LIST_HEAD_DEFAULT_URL)
        val useDefaultUrl = settingsManager.getProperty(GuildListSettings.USE_DEFAULT_TEXTURE)

        val item = if (!useDefaultUrl && guild.guildSkull != null) {
            guild.guildSkull?.createSkull() ?: GuildSkull(defaultUrl).itemStack
        } else {
            GuildSkull(defaultUrl).itemStack
        }

        val meta = item.itemMeta
        var name = settingsManager.getProperty(GuildListSettings.GUILD_LIST_ITEM_NAME)

        name = StringUtils.color(name)
        name = name.replace("{player}", guild.guildMasterName())
        name = name.replace("{guild}", guild.name)

        meta?.setDisplayName(name)
        meta?.lore = updatedLore(guild, settingsManager.getProperty(GuildListSettings.GUILD_LIST_HEAD_LORE), unknownDate)

        item.itemMeta = meta

        val guiItem = GuiItem(item)

        guiItem.setAction { event ->
            event.isCancelled = true
            // Rechecked at click time by identity: this list snapshots the guild objects when
            // it is built, and a guild deleted (and possibly recreated under the same name)
            // while it sat open must not open the captured predecessor's member menu.
            if (guildHandler.getGuild(guild.id) !== guild) {
                return@setAction
            }
            guilds.guiHandler.members.get(guild, player).open(event.whoClicked)
        }

        return guiItem
    }

    /**
     * Update lore with replacements
     *
     * @param guild the guild being edited
     * @param lore the lore to change
     * @return updated lore
     */
    private fun updatedLore(guild: Guild, lore: List<String>, unknownDate: String): List<String> {
        val sdf = SimpleDateFormat(settingsManager.getProperty(GuildListSettings.GUI_TIME_FORMAT))
        val status = if (guild.isPrivate) settingsManager.getProperty(GuildInfoSettings.STATUS_PRIVATE) else settingsManager.getProperty(GuildInfoSettings.STATUS_PUBLIC)

        val tier = if (guild.tier != null) guild.tier.level.toString() else "1"
        val tierName = if (guild.tier != null) guild.tier.name else "Default"

        val updated: MutableList<String> = ArrayList()

        lore.forEach { line ->
            updated.add(StringUtils.color(line
                    .replace("{guild-name}", guild.name)
                    .replace("{guild-prefix}", guild.prefix)
                    .replace("{guild-master}", guild.guildMasterName())
                    .replace("{guild-status}", status)
                    .replace("{guild-tier}", tier)
                    .replace("{guild-balance}", EconomyUtils.format(guild.balance))
                    .replace("{guild-member-count}", guild.size.toString())
                    .replace("{guild-members-online}", guild.onlineMembers.size.toString())
                    .replace("{guild-challenge-wins}", guild.guildScore.wins.toString())
                    .replace("{guild-challenge-loses}", guild.guildScore.loses.toString())
                    .replace("{creation}", if (guild.creationDate > 0) sdf.format(guild.creationDate) else unknownDate)
                    .replace("{guild-tier-name}", tierName)))
        }

        return updated
    }
}
