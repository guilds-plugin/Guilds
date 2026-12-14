package me.glaremasters.guilds.commands.management

import ch.jalu.configme.SettingsManager
import co.aikar.commands.BaseCommand
import co.aikar.commands.annotation.CommandAlias
import co.aikar.commands.annotation.CommandPermission
import co.aikar.commands.annotation.Conditions
import co.aikar.commands.annotation.Dependency
import co.aikar.commands.annotation.Description
import co.aikar.commands.annotation.Optional
import co.aikar.commands.annotation.Subcommand
import co.aikar.commands.annotation.Syntax
import java.util.UUID
import me.glaremasters.guilds.Guilds
import me.glaremasters.guilds.actions.ActionHandler
import me.glaremasters.guilds.actions.ConfirmAction
import me.glaremasters.guilds.api.events.GuildCreateEvent
import me.glaremasters.guilds.configuration.sections.CostSettings
import me.glaremasters.guilds.configuration.sections.GuildSettings
import me.glaremasters.guilds.configuration.sections.PluginSettings
import me.glaremasters.guilds.cooldowns.Cooldown
import me.glaremasters.guilds.cooldowns.CooldownHandler
import me.glaremasters.guilds.exceptions.ExpectationNotMet
import me.glaremasters.guilds.guild.Guild
import me.glaremasters.guilds.guild.GuildHandler
import me.glaremasters.guilds.guild.GuildMember
import me.glaremasters.guilds.messages.Messages
import me.glaremasters.guilds.utils.Constants
import me.glaremasters.guilds.utils.EconomyUtils
import me.glaremasters.guilds.utils.GuildInputValidator
import me.glaremasters.guilds.utils.StringUtils
import net.milkbowl.vault.economy.Economy
import net.milkbowl.vault.permission.Permission
import org.bukkit.Bukkit
import org.bukkit.entity.Player

@CommandAlias("%guilds")
internal class CommandCreate : BaseCommand() {
    @Dependency lateinit var guilds: Guilds
    @Dependency lateinit var guildHandler: GuildHandler
    @Dependency lateinit var settingsManager: SettingsManager
    @Dependency lateinit var actionHandler: ActionHandler
    @Dependency lateinit var economy: Economy
    @Dependency lateinit var permission: Permission
    @Dependency lateinit var cooldownHandler: CooldownHandler

    @Subcommand("create")
    @Description("{@@descriptions.create}")
    @CommandPermission(Constants.BASE_PERM + "create")
    @Syntax("%name %optional %prefix")
    @Conditions("NotMigrating")
    fun create(@Conditions("NoGuild") player: Player, name: String, @Optional prefix: String?) {
        val cooldown = Cooldown.Type.Join.name
        val id = player.uniqueId

        if (cooldownHandler.hasCooldown(cooldown, id)) {
            throw ExpectationNotMet(Messages.ACCEPT__COOLDOWN, "{amount}", cooldownHandler.getRemaining(cooldown, id).toString())
        }

        val cost = settingsManager.getProperty(CostSettings.CREATION)

        if (GuildInputValidator.isNameTaken(name, guildHandler.guilds.values)) {
            throw ExpectationNotMet(Messages.CREATE__GUILD_NAME_TAKEN)
        }

        if (settingsManager.getProperty(GuildSettings.BLACKLIST_TOGGLE) && guildHandler.blacklistCheck(name, settingsManager)) {
            throw ExpectationNotMet(Messages.ERROR__BLACKLIST)
        }

        if (!GuildInputValidator.isValidName(name, settingsManager)) {
            throw ExpectationNotMet(Messages.CREATE__REQUIREMENTS)
        }

        if (!settingsManager.getProperty(GuildSettings.DISABLE_PREFIX)) {
            if (prefix != null) {
                if (!GuildInputValidator.isValidPrefix(prefix, settingsManager)) {
                    throw ExpectationNotMet(Messages.CREATE__PREFIX_TOO_LONG)
                }
            } else {
                if (!GuildInputValidator.isValidPrefix(name, settingsManager)) {
                    throw ExpectationNotMet(Messages.CREATE__NAME_TOO_LONG)
                }
            }
        }

        if (!EconomyUtils.hasEnough(currentCommandManager, economy, player, cost)) {
            throw ExpectationNotMet(Messages.ERROR__NOT_ENOUGH_MONEY)
        }

        currentCommandIssuer.sendInfo(Messages.CREATE__WARNING, "{amount}", EconomyUtils.format(cost))
        actionHandler.addAction(player, object : ConfirmAction {
            override fun accept() {
                // Eligibility is rechecked at confirmation time, not just when the pending
                // creation was made: the player may have joined a guild since, and another
                // guild may have taken the name in between.
                if (guildHandler.getGuild(player) != null) {
                    throw ExpectationNotMet(Messages.ERROR__ALREADY_IN_GUILD)
                }

                if (GuildInputValidator.isNameTaken(name, guildHandler.guilds.values)) {
                    throw ExpectationNotMet(Messages.CREATE__GUILD_NAME_TAKEN)
                }

                if (settingsManager.getProperty(GuildSettings.BLACKLIST_TOGGLE) && guildHandler.blacklistCheck(name, settingsManager)) {
                    throw ExpectationNotMet(Messages.ERROR__BLACKLIST)
                }

                if (!EconomyUtils.hasEnough(currentCommandManager, economy, player, cost)) {
                    throw ExpectationNotMet(Messages.ERROR__NOT_ENOUGH_MONEY)
                }

                val gb = Guild.builder()
                gb.id(UUID.randomUUID())
                gb.name(StringUtils.color(name))

                if (!settingsManager.getProperty(GuildSettings.DISABLE_PREFIX)) {
                    if (prefix == null) gb.prefix(StringUtils.color(name)) else gb.prefix(StringUtils.color(prefix))
                } else {
                    gb.prefix("")
                }

                gb.status(Guild.Status.Private)
                val master = GuildMember(id, guildHandler.getGuildRole(0)!!)
                master.joinDate = System.currentTimeMillis()
                master.lastLogin = master.joinDate
                gb.guildMaster(master)

                val members = mutableListOf<GuildMember>()
                members.add(master)
                gb.members(members)
                gb.home(null)
                gb.balance(0.0)
                gb.tier(guildHandler.getGuildTier(1))

                gb.invitedMembers(arrayListOf())
                gb.allies(arrayListOf())
                gb.pendingAllies(arrayListOf())

                gb.vaults(arrayListOf())
                gb.codes(arrayListOf())

                val guild = gb.build()
                guild.creationDate = System.currentTimeMillis()

                val event = GuildCreateEvent(player, guild)
                Bukkit.getPluginManager().callEvent(event)

                if (event.isCancelled) {
                    actionHandler.removeAction(player)
                    return
                }

                if (cost > 0) {
                    val response = economy.withdrawPlayer(player, cost)
                    if (response == null || !response.transactionSuccess()) {
                        throw ExpectationNotMet(Messages.ERROR__NOT_ENOUGH_MONEY)
                    }
                }

                guildHandler.addGuild(guild)
                currentCommandIssuer.sendInfo(Messages.CREATE__SUCCESSFUL, "{guild}", guild.name)

                guildHandler.addToMemberCache(player.uniqueId, guild.id)
                guildHandler.addGuildPerms(permission, player)
                guildHandler.addRolePerm(permission, player)

                guild.updateGuildSkull(player, settingsManager)

                actionHandler.removeAction(player)
            }

            override fun decline() {
                currentCommandIssuer.sendInfo(Messages.CREATE__CANCELLED)
                actionHandler.removeAction(player)
            }
        })
    }
}
