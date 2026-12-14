package me.glaremasters.guilds.commands.gui

import co.aikar.commands.BaseCommand
import co.aikar.commands.InvalidCommandArgument
import co.aikar.commands.annotation.CommandAlias
import co.aikar.commands.annotation.CommandCompletion
import co.aikar.commands.annotation.CommandPermission
import co.aikar.commands.annotation.Conditions
import co.aikar.commands.annotation.Dependency
import co.aikar.commands.annotation.Description
import co.aikar.commands.annotation.Optional
import co.aikar.commands.annotation.Subcommand
import co.aikar.commands.annotation.Syntax
import me.glaremasters.guilds.Guilds
import me.glaremasters.guilds.exceptions.ExpectationNotMet
import me.glaremasters.guilds.exceptions.InvalidTierException
import me.glaremasters.guilds.guild.Guild
import me.glaremasters.guilds.guild.GuildHandler
import me.glaremasters.guilds.messages.Messages
import me.glaremasters.guilds.utils.Constants
import org.bukkit.entity.Player

@CommandAlias("%guilds")
internal class CommandGUI : BaseCommand() {
    @Dependency
    lateinit var guilds: Guilds

    @Dependency
    lateinit var guildHandler: GuildHandler

    @Subcommand("buff")
    @Description("{@@descriptions.buff}")
    @Syntax("")
    @CommandPermission(Constants.BASE_PERM + "buff")
    fun buff(player: Player, @Conditions("perm:perm=ACTIVATE_BUFF") guild: Guild) {
        if (!guild.tier.isUseBuffs) {
            throw InvalidTierException()
        }

        guilds.guiHandler.buffs.get(player, guild, guilds.commandManager).open(player)
    }

    @Subcommand("info")
    @Description("{@@descriptions.info}")
    @Syntax("%optional %guild")
    @CommandPermission(Constants.BASE_PERM + "info")
    @CommandCompletion("@guilds")
    fun info(player: Player, @Optional guildName: String?) {
        // Resolved by hand rather than through the Guild context: the context either means the
        // sender's own guild or throws on a missing flag argument, and neither fits an optional
        // positional name. A guildless player can still view public information about a guild.
        // No @Values here (see #842): completion only, the handler answers with its own message.
        val guild = if (guildName == null) {
            guildHandler.getGuild(player) ?: throw InvalidCommandArgument(Messages.ERROR__NO_GUILD)
        } else {
            guildHandler.getGuild(guildName) ?: throw InvalidCommandArgument(Messages.ERROR__GUILD_NO_EXIST)
        }

        guilds.guiHandler.info.get(guild, player).open(player)
    }

    @Subcommand("list")
    @Description("{@@descriptions.list}")
    @Syntax("")
    @CommandPermission(Constants.BASE_PERM + "list")
    fun list(player: Player) {
        // Building the GUI touches inventories, item meta and skulls, none of which are safe off
        // the main thread. Every other GUI command builds sync; this one was the only exception.
        guilds.guiHandler.list.get(player).open(player)
    }

    @Subcommand("members")
    @Description("{@@descriptions.members}")
    @Syntax("")
    @CommandPermission(Constants.BASE_PERM + "members")
    fun members(player: Player, guild: Guild) {
        guilds.guiHandler.members.get(guild, player).open(player)
    }

    @Subcommand("vault")
    @Description("{@@descriptions.vault}")
    @CommandCompletion("@vaultAmount")
    @Syntax("%optional %vault-number")
    @CommandPermission(Constants.BASE_PERM + "vault")
    fun vault(player: Player, @Conditions("perm:perm=OPEN_VAULT") guild: Guild, @Optional vaultNumber: Int?) {
        if (vaultNumber == null) {
            guilds.guiHandler.vaults.get(guild, player).open(player)
            return
        }

        if (!guilds.guiHandler.vaults.open(guild, player, vaultNumber)) {
            throw ExpectationNotMet(Messages.VAULTS__MAXED)
        }
    }
}
