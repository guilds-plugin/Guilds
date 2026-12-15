package me.glaremasters.guilds.commands.management

import ch.jalu.configme.SettingsManager
import co.aikar.commands.BaseCommand
import co.aikar.commands.annotation.CommandAlias
import co.aikar.commands.annotation.CommandPermission
import co.aikar.commands.annotation.Conditions
import co.aikar.commands.annotation.Dependency
import co.aikar.commands.annotation.Description
import co.aikar.commands.annotation.Subcommand
import co.aikar.commands.annotation.Syntax
import me.glaremasters.guilds.Guilds
import me.glaremasters.guilds.actions.ActionHandler
import me.glaremasters.guilds.actions.ConfirmAction
import me.glaremasters.guilds.api.events.GuildUpgradeEvent
import me.glaremasters.guilds.configuration.sections.PluginSettings
import me.glaremasters.guilds.configuration.sections.TierSettings
import me.glaremasters.guilds.exceptions.ExpectationNotMet
import me.glaremasters.guilds.exceptions.InvalidPermissionException
import me.glaremasters.guilds.guild.Guild
import me.glaremasters.guilds.guild.GuildHandler
import me.glaremasters.guilds.messages.Messages
import me.glaremasters.guilds.utils.Constants
import me.glaremasters.guilds.utils.EconomyUtils
import me.glaremasters.guilds.utils.LoggingUtils
import net.milkbowl.vault.permission.Permission
import org.bukkit.Bukkit
import org.bukkit.entity.Player

@CommandAlias("%guilds")
internal class CommandUpgrade : BaseCommand() {
    @Dependency
    lateinit var guilds: Guilds
    @Dependency
    lateinit var guildHandler: GuildHandler
    @Dependency
    lateinit var actionHandler: ActionHandler
    @Dependency
    lateinit var settingsManager: SettingsManager
    @Dependency
    lateinit var permission: Permission

    @Subcommand("upgrade")
    @Description("{@@descriptions.upgrade}")
    @CommandPermission(Constants.BASE_PERM + "upgrade")
    @Syntax("")
    fun upgrade(player: Player, @Conditions("perm:perm=UPGRADE_GUILD|NotMigrating") guild: Guild) {
        // Resolving the target tier up front is what makes this safe: the old
        // getGuildTier(level + 1)!! threw whenever that exact level was absent from tiers.yml.
        val next = guildHandler.getNextGuildTier(guild) ?: throw ExpectationNotMet(Messages.UPGRADE__TIER_MAX)
        val cost = next.cost

        if (!EconomyUtils.isValidPrice(cost)) {
            LoggingUtils.warn("Refusing guild upgrade for guild ${guild.id}: configured cost $cost for tier ${next.level} is negative or not finite.")
            throw ExpectationNotMet(Messages.ERROR__INVALID_PRICE)
        }

        if (guildHandler.memberCheck(guild)) {
            throw ExpectationNotMet(Messages.UPGRADE__NOT_ENOUGH_MEMBERS, "{amount}", guild.tier.membersToRankup.toString())
        }

        if (!EconomyUtils.hasEnough(guild.balance, cost)) {
            throw ExpectationNotMet(Messages.UPGRADE__NOT_ENOUGH_MONEY, "{needed}", EconomyUtils.format(cost - guild.balance))
        }

        currentCommandIssuer.sendInfo(Messages.UPGRADE__MONEY_WARNING, "{amount}", EconomyUtils.format(cost))
        actionHandler.addAction(player, object : ConfirmAction {
            override fun accept() {
                // Revalidated at confirmation, and again after the event before charging:
                // identity, permission, the target tier and the member requirement are all
                // re-derived from current state. A tier that changed under the frozen prompt
                // (another upgrade landed first), or that a listener changed while handling
                // the event, aborts instead of charging the old cost for a different tier.
                // Funds and members stay retryable before the event (deposit or recruit, then
                // confirm again); after the event every failure is terminal, because the
                // event has already been fired for this confirmation.
                fun validate(afterEvent: Boolean) {
                    fun fail(message: Messages, recoverable: Boolean = false, vararg replacements: String): Nothing {
                        if (afterEvent || !recoverable) {
                            actionHandler.removeAction(player)
                        }
                        throw ExpectationNotMet(message, *replacements)
                    }

                    if (guildHandler.isMigrating) {
                        fail(Messages.ERROR__MIGRATING)
                    }
                    if (guildHandler.getGuild(guild.id) !== guild) {
                        fail(Messages.ERROR__GUILD_NO_EXIST)
                    }
                    if (!guild.memberHasPermission(player, "UPGRADE_GUILD")) {
                        actionHandler.removeAction(player)
                        throw InvalidPermissionException()
                    }
                    val currentNext = guildHandler.getNextGuildTier(guild)
                        ?: fail(Messages.UPGRADE__TIER_MAX)
                    if (currentNext.level != next.level || currentNext.cost != cost) {
                        fail(Messages.ERROR__ACTION_STALE)
                    }
                    if (guildHandler.memberCheck(guild)) {
                        fail(Messages.UPGRADE__NOT_ENOUGH_MEMBERS, true, "{amount}", guild.tier.membersToRankup.toString())
                    }
                    if (!EconomyUtils.hasEnough(guild.balance, cost)) {
                        fail(Messages.UPGRADE__NOT_ENOUGH_MONEY, true, "{needed}", EconomyUtils.format(cost - guild.balance))
                    }
                }

                validate(false)

                val event = GuildUpgradeEvent(player, guild, next)
                Bukkit.getPluginManager().callEvent(event)

                if (event.isCancelled) {
                    actionHandler.removeAction(player)
                    return
                }

                validate(true)

                guild.balance = guild.balance - cost

                // The old tier's permissions have to be captured before the move, and handed to
                // applyTierPerms together with the new tier's: removing and granting them as two
                // calls either side of upgradeTier let the removal land after the grant.
                val previousTier = guild.tier
                guildHandler.upgradeTier(guild)
                guildHandler.applyTierPerms(permission, guild, previousTier)
                currentCommandIssuer.sendInfo(Messages.UPGRADE__SUCCESS)

                actionHandler.removeAction(player)
            }

            override fun decline() {
                currentCommandIssuer.sendInfo(Messages.UPGRADE__CANCEL)
                actionHandler.removeAction(player)
            }
        })
    }
}
