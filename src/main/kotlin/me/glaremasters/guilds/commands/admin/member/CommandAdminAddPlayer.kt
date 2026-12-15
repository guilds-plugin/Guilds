package me.glaremasters.guilds.commands.admin.member

import ch.jalu.configme.SettingsManager
import co.aikar.commands.BaseCommand
import co.aikar.commands.CommandIssuer
import co.aikar.commands.annotation.CommandAlias
import co.aikar.commands.annotation.CommandCompletion
import co.aikar.commands.annotation.CommandPermission
import co.aikar.commands.annotation.Dependency
import co.aikar.commands.annotation.Description
import co.aikar.commands.annotation.Flags
import co.aikar.commands.annotation.Subcommand
import co.aikar.commands.annotation.Syntax
import me.glaremasters.guilds.Guilds
import me.glaremasters.guilds.exceptions.ExpectationNotMet
import me.glaremasters.guilds.guild.Guild
import me.glaremasters.guilds.guild.GuildHandler
import me.glaremasters.guilds.messages.Messages
import me.glaremasters.guilds.utils.ClaimUtils
import me.glaremasters.guilds.utils.Constants
import net.milkbowl.vault.permission.Permission
import org.bukkit.Bukkit
import org.codemc.worldguardwrapper.WorldGuardWrapper

@CommandAlias("%guilds")
internal class CommandAdminAddPlayer : BaseCommand() {
    @Dependency lateinit var guilds: Guilds
    @Dependency lateinit var guildHandler: GuildHandler
    @Dependency lateinit var settingsManager: SettingsManager
    @Dependency lateinit var permission: Permission

    @Subcommand("admin addplayer")
    @Description("{@@descriptions.admin-addplayer}")
    @CommandPermission(Constants.ADMIN_PERM)
    @CommandCompletion("@guilds @players")
    @Syntax("%guild %player")
    fun add(issuer: CommandIssuer, @Flags("other") guild: Guild, target: String) {
        val user = Bukkit.getOfflinePlayer(target)

        if (!user.hasPlayedBefore() && !user.isOnline) {
            throw ExpectationNotMet(Messages.ERROR__PLAYER_NO_EXIST)
        }

        if (guildHandler.getGuild(user) != null) {
            throw ExpectationNotMet(Messages.ERROR__ALREADY_IN_GUILD)
        }

        val name = guild.name

        guild.addMember(user, guildHandler)
        guildHandler.addToMemberCache(user.uniqueId, guild.id)

        guildHandler.addGuildPerms(permission, user)
        guildHandler.addRolePerm(permission, user)

        if (ClaimUtils.isEnabled(settingsManager)) {
            val wrapper = WorldGuardWrapper.getInstance()
            ClaimUtils.getGuildClaim(wrapper, guild).ifPresent { region -> ClaimUtils.addMember(region, user) }
        }

        if (user.isOnline) {
            currentCommandManager.getCommandIssuer(user).sendInfo(Messages.ADMIN__PLAYER_ADDED, "{guild}", name)
        }

        currentCommandIssuer.sendInfo(Messages.ADMIN__ADMIN_PLAYER_ADDED, "{player}", user.name, "{guild}", name)
        guild.sendMessage(currentCommandManager, Messages.ADMIN__ADMIN_GUILD_ADD, "{player}", user.name)
    }
}
