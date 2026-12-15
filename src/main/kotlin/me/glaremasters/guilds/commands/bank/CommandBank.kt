package me.glaremasters.guilds.commands.bank

import co.aikar.commands.BaseCommand
import co.aikar.commands.annotation.CommandAlias
import co.aikar.commands.annotation.CommandPermission
import co.aikar.commands.annotation.Conditions
import co.aikar.commands.annotation.Dependency
import co.aikar.commands.annotation.Description
import co.aikar.commands.annotation.Subcommand
import co.aikar.commands.annotation.Syntax
import me.glaremasters.guilds.Guilds
import me.glaremasters.guilds.api.events.GuildDepositMoneyEvent
import me.glaremasters.guilds.api.events.GuildWithdrawMoneyEvent
import me.glaremasters.guilds.exceptions.ExpectationNotMet
import me.glaremasters.guilds.exte.rounded
import me.glaremasters.guilds.guild.Guild
import me.glaremasters.guilds.guild.GuildHandler
import me.glaremasters.guilds.messages.Messages
import me.glaremasters.guilds.utils.Constants
import me.glaremasters.guilds.utils.EconomyUtils
import net.milkbowl.vault.economy.Economy
import org.bukkit.Bukkit
import org.bukkit.entity.Player

@CommandAlias("%guilds")
internal class CommandBank : BaseCommand() {
    @Dependency
    lateinit var guilds: Guilds

    @Dependency
    lateinit var guildHandler: GuildHandler

    @Dependency
    lateinit var economy: Economy

    @Subcommand("bank balance")
    @Description("{@@descriptions.bank-balance}")
    @Syntax("")
    @CommandPermission(Constants.BANK_PERM + "balance")
    fun balance(player: Player, guild: Guild) {
        currentCommandIssuer.sendInfo(Messages.BANK__BALANCE, "{amount}", EconomyUtils.format(guild.balance))
    }

    @Subcommand("bank deposit")
    @Description("{@@descriptions.bank-deposit}")
    @CommandPermission(Constants.BANK_PERM + "deposit")
    @Syntax("%amount")
    fun deposit(player: Player, @Conditions("perm:perm=DEPOSIT_MONEY") guild: Guild, amount: Double) {
        val rounded = amount.rounded()

        if (!rounded.isFinite() || rounded <= 0.0) {
            throw ExpectationNotMet(Messages.SYNTAX__AMOUNT)
        }

        if (!EconomyUtils.hasEnough(currentCommandManager, economy, player, rounded)) {
            throw ExpectationNotMet(Messages.ERROR__NOT_ENOUGH_MONEY)
        }

        if (guild.balance + rounded > guild.tier.maxBankBalance) {
            throw ExpectationNotMet(Messages.BANK__OVER_MAX)
        }

        val event = GuildDepositMoneyEvent(player, guild, rounded)
        Bukkit.getPluginManager().callEvent(event)

        if (event.isCancelled) {
            return
        }

        if (guild.balance + rounded > guild.tier.maxBankBalance) {
            throw ExpectationNotMet(Messages.BANK__OVER_MAX)
        }

        val response = economy.withdrawPlayer(player, rounded)
        if (response == null || !response.transactionSuccess()) {
            throw ExpectationNotMet(Messages.ERROR__NOT_ENOUGH_MONEY)
        }

        guild.balance = guild.balance + rounded
        guild.sendMessage(currentCommandManager, Messages.BANK__DEPOSIT_SUCCESS, "{player}", player.name,
                "{amount}", EconomyUtils.format(rounded), "{total}", EconomyUtils.format(guild.balance))
    }

    @Subcommand("bank withdraw")
    @Description("{@@descriptions.bank-withdraw}")
    @CommandPermission(Constants.BANK_PERM + "withdraw")
    @Syntax("%amount")
    fun withdraw(player: Player, @Conditions("perm:perm=WITHDRAW_MONEY") guild: Guild, amount: Double) {
        val rounded = amount.rounded()

        if (!rounded.isFinite() || rounded <= 0.0) {
            throw ExpectationNotMet(Messages.SYNTAX__AMOUNT)
        }

        if (guild.balance < rounded) {
            throw ExpectationNotMet(Messages.BANK__NOT_ENOUGH_BANK)
        }

        val event = GuildWithdrawMoneyEvent(player, guild, rounded)
        Bukkit.getPluginManager().callEvent(event)

        if (event.isCancelled) {
            return
        }

        if (guild.balance < rounded) {
            throw ExpectationNotMet(Messages.BANK__NOT_ENOUGH_BANK)
        }

        val response = economy.depositPlayer(player, rounded)
        if (response == null || !response.transactionSuccess()) {
            throw ExpectationNotMet(Messages.ERROR__NOT_ENOUGH_MONEY)
        }

        guild.balance = guild.balance - rounded
        guild.sendMessage(currentCommandManager, Messages.BANK__WITHDRAWAL_SUCCESS, "{player}", player.name,
                "{amount}", EconomyUtils.format(rounded), "{total}", EconomyUtils.format(guild.balance))
    }
}
