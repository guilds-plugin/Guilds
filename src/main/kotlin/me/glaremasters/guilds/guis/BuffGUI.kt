package me.glaremasters.guilds.guis

import ch.jalu.configme.SettingsManager
import co.aikar.commands.PaperCommandManager
import com.cryptomorin.xseries.XPotion
import dev.triumphteam.gui.guis.GuiItem
import dev.triumphteam.gui.guis.PaginatedGui
import me.glaremasters.guilds.api.events.GuildBuffEvent
import me.glaremasters.guilds.conf.GuildBuffSettings
import me.glaremasters.guilds.conf.objects.GuildBuff
import me.glaremasters.guilds.cooldowns.Cooldown
import me.glaremasters.guilds.cooldowns.CooldownHandler
import me.glaremasters.guilds.exte.addBottom
import me.glaremasters.guilds.guild.Guild
import me.glaremasters.guilds.guild.GuildHandler
import me.glaremasters.guilds.guild.GuildRolePerm
import me.glaremasters.guilds.messages.Messages
import me.glaremasters.guilds.utils.EconomyUtils
import me.glaremasters.guilds.utils.GuiUtils
import me.glaremasters.guilds.utils.LoggingUtils
import me.glaremasters.guilds.utils.StringUtils
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.potion.PotionEffect
import java.util.concurrent.TimeUnit

class BuffGUI(private val buffConfig: SettingsManager, private val cooldownHandler: CooldownHandler, private val guildHandler: GuildHandler?) {

    // Compatibility constructor from before the guild handler was needed for click-time
    // revalidation. Without a handler the registered-guild identity check is skipped, but
    // membership, role permission, tier and live-config checks still run against the guild.
    constructor(buffConfig: SettingsManager, cooldownHandler: CooldownHandler) : this(buffConfig, cooldownHandler, null)

    fun get(player: Player, guild: Guild, manager: PaperCommandManager): PaginatedGui {
        val name = buffConfig.getProperty(GuildBuffSettings.GUI_NAME)
        val gui = PaginatedGui( 6, 45, StringUtils.color(name))

        gui.setDefaultClickAction { event ->
            event.isCancelled = true
        }

        setBuffItem(gui, player, guild, manager)
        addBottom(gui)
        createButtons(gui)

        return gui
    }

    private fun createButtons(gui: PaginatedGui) {
        val nav = buffConfig.getProperty(GuildBuffSettings.NAVIGATION) ?: return

        val next = GuiItem(GuiUtils.createItem(nav.next.material, nav.next.name, emptyList()))
        next.setAction {
            gui.next()
        }

        val back = GuiItem(GuiUtils.createItem(nav.previous.material, nav.previous.name, emptyList()))
        back.setAction {
            gui.previous()
        }

        gui.setItem(6, 9, next)
        gui.setItem(6, 1, back)
    }

    private fun setBuffItem(gui: PaginatedGui, player: Player, guild: Guild, manager: PaperCommandManager) {
        val buffs = buffConfig.getProperty(GuildBuffSettings.BUFFS) ?: return
        val cooldownName = Cooldown.Type.Buffs.name
        buffs.forEach { buff ->
            val access = player.hasPermission(buff.permission)
            val item = if (access) GuiUtils.createItem(buff.unlocked.material, buff.unlocked.name, buff.unlocked.lore) else GuiUtils.createItem(buff.locked.material, buff.locked.name, buff.locked.lore)
            val guiItem = GuiItem(item)
            guiItem.setAction { event ->
                event.isCancelled = true

                val current = validatePurchase(buff, player, guild, manager) ?: return@setAction

                // Fired only after every validation passes, with a copy the purchase never
                // reads back: listeners can veto, but mutating event.buff cannot rewrite the
                // shared configuration or change this purchase's price, effects or commands.
                val buffEvent = GuildBuffEvent(player, guild, copyOf(current))
                Bukkit.getPluginManager().callEvent(buffEvent)

                if (buffEvent.isCancelled) {
                    return@setAction
                }

                // A listener may have spent the balance, revoked access or changed the guild
                // while handling the event, so eligibility is re-derived before charging.
                val validated = validatePurchase(buff, player, guild, manager) ?: return@setAction

                guild.balance -= validated.price
                getBuffEffects(validated.effects).forEach { effect ->
                    guild.addPotion(effect)
                }
                cooldownHandler.addCooldown(guild, cooldownName, buffConfig.getProperty(GuildBuffSettings.COOLDOWN), TimeUnit.SECONDS)
                runCommands(validated.clicker.enabled, validated.clicker.commands, listOf(player), player, validated)
                runCommands(validated.guild.enabled, validated.guild.commands, guild.onlineAsPlayers, player, validated)
            }
            gui.addItem(guiItem)
        }
    }

    /**
     * Re-derives purchase eligibility from current state and returns the live buff to buy, or
     * null when the purchase must not proceed. Denial messages are sent for the cases that had
     * them before (permission, cooldown, bank funds); membership, tier loss, a removed or
     * repriced buff and an invalid configured price abort silently.
     */
    private fun validatePurchase(displayed: GuildBuff, player: Player, guild: Guild, manager: PaperCommandManager): GuildBuff? {
        if (guildHandler != null && guildHandler.getGuild(guild.id) !== guild) {
            return null
        }
        if (guild.tier?.isUseBuffs != true || !guild.memberHasPermission(player, GuildRolePerm.ACTIVATE_BUFF)) {
            return null
        }

        val current = buffConfig.getProperty(GuildBuffSettings.BUFFS)?.firstOrNull { it.identifier == displayed.identifier } ?: return null

        if (!current.price.isFinite() || current.price < 0) {
            LoggingUtils.warn("Ignoring buff purchase for '${current.identifier}': configured price ${current.price} is negative or not finite.")
            return null
        }
        // The price on screen no longer matches live config (a reload changed it since this
        // GUI was built): refuse rather than charge a price the buyer never saw.
        if (current.price != displayed.price) {
            return null
        }

        if (!player.hasPermission(current.permission)) {
            manager.getCommandIssuer(player).sendInfo(Messages.ERROR__BUFF_NO_PERMISSION)
            return null
        }

        val cooldownName = Cooldown.Type.Buffs.name
        if (cooldownHandler.hasCooldown(cooldownName, guild.id)) {
            manager.getCommandIssuer(player).sendInfo(Messages.ERROR__BUFF_COOLDOWN, "{amount}", cooldownHandler.getRemaining(cooldownName, guild.id).toString())
            return null
        }
        if (!EconomyUtils.hasEnough(guild.balance, current.price)) {
            manager.getCommandIssuer(player).sendInfo(Messages.BANK__NOT_ENOUGH_BANK)
            return null
        }
        if (!buffConfig.getProperty(GuildBuffSettings.BUFF_STACKING) && !player.activePotionEffects.isEmpty()) {
            return null
        }

        return current
    }

    private fun copyOf(buff: GuildBuff): GuildBuff = buff.copy(
        locked = buff.locked.copy(lore = buff.locked.lore.toList()),
        unlocked = buff.unlocked.copy(lore = buff.unlocked.lore.toList()),
        effects = buff.effects.toList(),
        clicker = buff.clicker.copy(commands = buff.clicker.commands.toList()),
        guild = buff.guild.copy(commands = buff.guild.commands.toList())
    )

    private fun getBuffEffects(effects: List<String>): Set<PotionEffect> {
        val potions = mutableSetOf<PotionEffect>()
        effects.forEach { rawEffect ->
            val split = rawEffect.split(";").map { it.trim() }
            if (split.size != 3 || split[0].isEmpty() || split[1].isEmpty() || split[2].isEmpty()) {
                LoggingUtils.warn("Invalid guild buff effect configured at guild-buffs.buffs.effects: '$rawEffect'. Expected EFFECT_TYPE;AMPLIFICATION;LENGTH. Skipping effect.")
                return@forEach
            }

            val type = XPotion.of(split[0]).orElse(null)?.potionEffectType
            if (type == null) {
                LoggingUtils.warn("Invalid guild buff potion effect configured at guild-buffs.buffs.effects: '${split[0]}'. Skipping effect.")
                return@forEach
            }

            val amp = split[1].toIntOrNull()
            val length = split[2].toIntOrNull()
            if (amp == null || amp < 0 || length == null || length <= 0 || length > Int.MAX_VALUE / 20) {
                LoggingUtils.warn("Invalid guild buff duration/amplifier configured at guild-buffs.buffs.effects: '$rawEffect'. Skipping effect.")
                return@forEach
            }

            potions.add(PotionEffect(type, length * 20, amp))
        }
        return potions
    }

    private fun runCommands(run: Boolean, commands: List<String>, players: List<Player>, buyer: Player, buff: GuildBuff) {
        if (!run) {
            return
        }
        players.forEach { player ->
            commands.forEach {
                val update = it.replace("{player}", player.name).replace("{buyer}", buyer.name).replace("{buff_name}", buff.unlocked.name)
                Bukkit.getServer().dispatchCommand(Bukkit.getConsoleSender(), update)
            }
        }
    }
}
