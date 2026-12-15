package me.glaremasters.guilds.commands.member

import ch.jalu.configme.SettingsManager
import co.aikar.commands.BaseCommand
import co.aikar.commands.annotation.CommandAlias
import co.aikar.commands.annotation.CommandCompletion
import co.aikar.commands.annotation.CommandPermission
import co.aikar.commands.annotation.Conditions
import co.aikar.commands.annotation.Dependency
import co.aikar.commands.annotation.Description
import co.aikar.commands.annotation.Flags
import co.aikar.commands.annotation.Subcommand
import co.aikar.commands.annotation.Syntax
import me.glaremasters.guilds.Guilds
import me.glaremasters.guilds.api.events.GuildJoinEvent
import me.glaremasters.guilds.cooldowns.Cooldown
import me.glaremasters.guilds.cooldowns.CooldownHandler
import me.glaremasters.guilds.exceptions.ExpectationNotMet
import me.glaremasters.guilds.guild.Guild
import me.glaremasters.guilds.guild.GuildHandler
import me.glaremasters.guilds.messages.Messages
import me.glaremasters.guilds.utils.ClaimUtils
import me.glaremasters.guilds.utils.Constants
import net.milkbowl.vault.permission.Permission
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.codemc.worldguardwrapper.WorldGuardWrapper

@CommandAlias("%guilds")
internal class CommandAccept : BaseCommand() {
    @Dependency
    lateinit var guilds: Guilds
    @Dependency
    lateinit var guildHandler: GuildHandler
    @Dependency
    lateinit var permission: Permission
    @Dependency
    lateinit var settingsManager: SettingsManager
    @Dependency
    lateinit var cooldownHandler: CooldownHandler

    @Subcommand("accept|join")
    @Description("{@@descriptions.accept}")
    @CommandPermission(Constants.BASE_PERM + "accept")
    @CommandCompletion("@joinableGuilds")
    @Syntax("%guild")
    fun accept(@Conditions("NoGuild") player: Player, @Flags("other") guild: Guild) {
        val cooldown = Cooldown.Type.Join.name

        if (cooldownHandler.hasCooldown(cooldown, player.uniqueId)) {
            throw ExpectationNotMet(Messages.ACCEPT__COOLDOWN, "{amount}", cooldownHandler.getRemaining(cooldown, player.uniqueId).toString())
        }

        if (!guild.checkIfInvited(player) && guild.isPrivate) {
            throw ExpectationNotMet(Messages.ACCEPT__NOT_INVITED)
        }

        if (guildHandler.checkIfFull(guild)) {
            throw ExpectationNotMet(Messages.ACCEPT__GUILD_FULL)
        }

        val event = GuildJoinEvent(player, guild)
        Bukkit.getPluginManager().callEvent(event)

        if (event.isCancelled) {
            return
        }

        // A listener may have changed state while handling the event. Re-derive the conditions
        // the checks above relied on before anything is mutated, so a guild deleted or filled
        // during the event, a player placed in another guild, or an invite revoked for a
        // private guild cannot produce a ghost or over-capacity membership.
        if (guildHandler.getGuild(guild.id) !== guild) {
            throw ExpectationNotMet(Messages.ERROR__GUILD_NO_EXIST)
        }

        if (guildHandler.getGuild(player) != null) {
            throw ExpectationNotMet(Messages.ERROR__ALREADY_IN_GUILD)
        }

        if (guildHandler.checkIfFull(guild)) {
            throw ExpectationNotMet(Messages.ACCEPT__GUILD_FULL)
        }

        if (!guild.checkIfInvited(player) && guild.isPrivate) {
            throw ExpectationNotMet(Messages.ACCEPT__NOT_INVITED)
        }

        guild.sendMessage(currentCommandManager, Messages.ACCEPT__PLAYER_JOINED, "{player}", player.name)
        guild.addMember(player, guildHandler)
        guildHandler.addToMemberCache(player.uniqueId, guild.id)
        guildHandler.addGuildPerms(permission, player)
        guildHandler.addRolePerm(permission, player)

        if (ClaimUtils.isEnabled(settingsManager)) {
            val wrapper = WorldGuardWrapper.getInstance()
            ClaimUtils.getGuildClaim(wrapper, guild).ifPresent { region -> ClaimUtils.addMember(region, player) }
        }

        currentCommandIssuer.sendInfo(Messages.ACCEPT__SUCCESSFUL, "{guild}", guild.name)
    }
}
