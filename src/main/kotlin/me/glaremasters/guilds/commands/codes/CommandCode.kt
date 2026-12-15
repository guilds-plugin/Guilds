package me.glaremasters.guilds.commands.codes

import ch.jalu.configme.SettingsManager
import co.aikar.commands.BaseCommand
import co.aikar.commands.annotation.CommandAlias
import co.aikar.commands.annotation.CommandCompletion
import co.aikar.commands.annotation.CommandPermission
import co.aikar.commands.annotation.Conditions
import co.aikar.commands.annotation.Default
import co.aikar.commands.annotation.Dependency
import co.aikar.commands.annotation.Description
import co.aikar.commands.annotation.Single
import co.aikar.commands.annotation.Subcommand
import co.aikar.commands.annotation.Syntax
import co.aikar.commands.annotation.Values
import me.glaremasters.guilds.Guilds
import me.glaremasters.guilds.configuration.sections.CodeSettings
import me.glaremasters.guilds.cooldowns.Cooldown
import me.glaremasters.guilds.cooldowns.CooldownHandler
import me.glaremasters.guilds.exceptions.ExpectationNotMet
import me.glaremasters.guilds.guild.Guild
import me.glaremasters.guilds.guild.GuildHandler
import me.glaremasters.guilds.messages.Messages
import me.glaremasters.guilds.utils.Constants
import me.glaremasters.guilds.utils.PlayerUtils
import me.glaremasters.guilds.utils.StringUtils
import org.bukkit.entity.Player

@CommandAlias("%guilds")
internal class CommandCode : BaseCommand() {
    @Dependency
    lateinit var guilds: Guilds
    @Dependency
    lateinit var settingsManager: SettingsManager
    @Dependency
    lateinit var guildHandler: GuildHandler

    @Dependency
    lateinit var cooldownHandler: CooldownHandler

    @Subcommand("code create")
    @Description("{@@descriptions.code-create}")
    @Syntax("%uses")
    @CommandPermission(Constants.CODE_PERM + "create")
    fun create(player: Player, @Conditions("perm:perm=CREATE_CODE") guild: Guild, @Default("1") uses: Int) {
        if (uses < 1) {
            throw ExpectationNotMet(Messages.CODES__INVALID_USES)
        }

        if (guild.getActiveCheck(settingsManager.getProperty(CodeSettings.ACTIVE_CODE_AMOUNT))) {
            throw ExpectationNotMet(Messages.CODES__MAX)
        }

        // Codes resolve server-wide to the first match, so a generated code that collides with
        // any existing code (this guild's or another's, exhausted ones included) would alias
        // two guilds. Regenerate until unique, bounded so a tiny configured length fails
        // visibly instead of looping or storing a duplicate.
        val length = settingsManager.getProperty(CodeSettings.CODE_LENGTH)
        var code: String? = null

        repeat(100) {
            if (code == null) {
                val candidate = StringUtils.generateString(length)
                if (guildHandler.getGuildByCode(candidate) == null) {
                    code = candidate
                }
            }
        }

        val uniqueCode = code ?: throw ExpectationNotMet(Messages.CODES__GENERATION_FAILED)

        guild.addCode(uniqueCode, uses, player)

        currentCommandIssuer.sendInfo(Messages.CODES__CREATED, "{code}", uniqueCode, "{amount}", uses.toString())
    }

    @Subcommand("code delete")
    @Description("{@@descriptions.code-delete}")
    @CommandPermission(Constants.CODE_PERM + "delete")
    @Syntax("%code")
    @CommandCompletion("@activeCodes")
    fun delete(player: Player, @Conditions("perm:perm=DELETE_CODE") guild: Guild, @Values("@activeCodes") @Single code: String) {
        guild.getCode(code) ?: throw ExpectationNotMet(Messages.CODES__INVALID_CODE)
        guild.removeCode(code)
        currentCommandIssuer.sendInfo(Messages.CODES__DELETED)
    }

    @Subcommand("code info")
    @Description("{@@descriptions.code-info}")
    @CommandPermission(Constants.CODE_PERM + "info")
    @Syntax("%code")
    @CommandCompletion("@activeCodes")
    fun info(player: Player, @Conditions("perm:perm=SEE_CODE_REDEEMERS") guild: Guild, @Values("@activeCodes") @Single code: String) {
        val guildCode = guild.getCode(code) ?: throw ExpectationNotMet(Messages.CODES__INVALID_CODE)

        currentCommandIssuer.sendInfo(Messages.CODES__INFO, "{code}", guildCode.id,
                "{amount}", guildCode.uses.toString(),
                "{creator}", PlayerUtils.getPlayer(guildCode.creator).name,
                "{redeemers}", guild.getRedeemers(code))
    }

    @Subcommand("code list")
    @Description("{@@descriptions.code-list}")
    @CommandPermission(Constants.CODE_PERM + "list")
    @Syntax("")
    fun list(player: Player, guild: Guild) {
        val codesToShow = if (settingsManager.getProperty(CodeSettings.LIST_INACTIVE_CODES)) {
            guild.codes
        } else {
            guild.activeCodes
        }

        if (codesToShow.isEmpty()) {
            throw ExpectationNotMet(Messages.CODES__EMPTY)
        }

        currentCommandIssuer.sendInfo(Messages.CODES__LIST_HEADER)
        guildHandler.handleCodeList(guilds.commandManager, player, codesToShow)
    }

    @Subcommand("code redeem")
    @Description("{@@descriptions.code-redeem}")
    @CommandPermission(Constants.CODE_PERM + "redeem")
    @Syntax("%code")
    fun redeem(@Conditions("NoGuild") player: Player, code: String) {
        val cooldown = Cooldown.Type.Join.name

        if (cooldownHandler.hasCooldown(cooldown, player.uniqueId)) {
            throw ExpectationNotMet(Messages.ACCEPT__COOLDOWN, "{amount}", cooldownHandler.getRemaining(cooldown, player.uniqueId).toString())
        }

        val guild = guildHandler.getGuildByCode(code) ?: throw ExpectationNotMet(Messages.CODES__INVALID_CODE)

        if (guildHandler.checkIfFull(guild)) {
            throw ExpectationNotMet(Messages.ACCEPT__GUILD_FULL)
        }

        guildHandler.handleInvite(guilds.commandManager, player, guild, guild.getCode(code))
    }
}
