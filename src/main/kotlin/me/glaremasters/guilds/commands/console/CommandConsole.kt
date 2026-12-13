package me.glaremasters.guilds.commands.console

import ch.jalu.configme.SettingsManager
import co.aikar.commands.BaseCommand
import co.aikar.commands.CommandIssuer
import co.aikar.commands.annotation.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import me.glaremasters.guilds.Guilds
import me.glaremasters.guilds.actions.ActionHandler
import me.glaremasters.guilds.actions.ConfirmAction
import me.glaremasters.guilds.arena.ArenaHandler
import me.glaremasters.guilds.challenges.ChallengeHandler
import me.glaremasters.guilds.cooldowns.CooldownHandler
import me.glaremasters.guilds.database.DatabaseBackend
import me.glaremasters.guilds.database.DatabaseAdapter
import me.glaremasters.guilds.database.PersistenceSnapshot
import me.glaremasters.guilds.exceptions.ExpectationNotMet
import me.glaremasters.guilds.guild.GuildHandler
import me.glaremasters.guilds.messages.Messages
import me.glaremasters.guilds.utils.BackupUtils
import me.glaremasters.guilds.utils.ClaimUtils
import me.glaremasters.guilds.utils.Constants
import me.glaremasters.guilds.utils.LoggingUtils
import org.codemc.worldguardwrapper.WorldGuardWrapper

@CommandAlias("%guilds")
internal class CommandConsole : BaseCommand() {
    @Dependency lateinit var guilds: Guilds
    @Dependency lateinit var guildHandler: GuildHandler
    @Dependency lateinit var actionHandler: ActionHandler
    @Dependency lateinit var arenaHandler: ArenaHandler
    @Dependency lateinit var challengeHandler: ChallengeHandler
    @Dependency lateinit var cooldownHandler: CooldownHandler
    @Dependency lateinit var settingsManager: SettingsManager

    @Subcommand("console backup")
    @Description("{@@descriptions.console-backup}")
    @CommandPermission(Constants.ADMIN_PERM)
    fun backup(issuer: CommandIssuer) {
        if (issuer.isPlayer) {
            throw ExpectationNotMet(Messages.ERROR__CONSOLE_COMMAND)
        }

        currentCommandIssuer.sendInfo(Messages.BACKUP__WARNING)
        actionHandler.addAction(issuer.getIssuer(), object : ConfirmAction {
            override fun accept() {
                guilds.commandManager.getCommandIssuer(issuer.getIssuer()).sendInfo(Messages.BACKUP__STARTED)
                Guilds.newChain<Any>().async {
                    try {
                        BackupUtils.zipDir("guilds-backup-" + System.currentTimeMillis() + ".zip", guilds.dataFolder.path)
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }.sync { guilds.commandManager.getCommandIssuer(issuer.getIssuer()).sendInfo(Messages.BACKUP__FINISHED) }.execute()
                actionHandler.removeAction(issuer.getIssuer())
            }

            override fun decline() {
                actionHandler.removeAction(issuer.getIssuer())
                currentCommandIssuer.sendInfo(Messages.BACKUP__CANCELLED)
            }
        })
    }

    @Subcommand("console migrate")
    @Description("{@@descriptions.console-migrate}")
    @CommandPermission(Constants.ADMIN_PERM)
    @Syntax("%new-backend")
    @CommandCompletion("@sources")
    fun migrate(issuer: CommandIssuer, @Values("@sources") toBackend: String) {
        if (issuer.isPlayer) {
            throw ExpectationNotMet(Messages.ERROR__CONSOLE_COMMAND)
        }

        currentCommandIssuer.sendInfo(Messages.MIGRATE__WARNING)
        actionHandler.addAction(issuer.getIssuer(), object : ConfirmAction {
            override fun accept() {
                val resolvedBackend = DatabaseBackend.getByBackendName(toBackend) ?: throw ExpectationNotMet(Messages.MIGRATE__INVALID_BACKEND)
                val snapshot = AtomicReference<PersistenceSnapshot>()
                val completed = AtomicBoolean(false)
                val migrationBegun = AtomicBoolean(false)
                val failure = AtomicReference<Throwable>()
                Guilds.newChain<Any>().sync {
                    try {
                        snapshot.set(guilds.beginMigrationSnapshot())
                        migrationBegun.set(true)
                    } catch (ex: Exception) {
                        failure.set(ex)
                    }
                }.async {
                    if (failure.get() != null) return@async
                    var target: DatabaseAdapter? = null
                    try {
                        target = guilds.database.cloneWith(resolvedBackend)
                        if (!target.isConnected) throw ExpectationNotMet(Messages.MIGRATE__CONNECTION_FAILED)
                        snapshot.get().writeTo(target, true)
                        guilds.completeMigration(target, snapshot.get())
                        migrationBegun.set(false)
                        completed.set(true)
                    } catch (ex: Exception) {
                        failure.set(ex)
                    } finally {
                        if (migrationBegun.compareAndSet(true, false)) {
                            try {
                                target?.close()
                            } catch (closeFailure: RuntimeException) {
                                LoggingUtils.warn("The temporary storage connection could not be closed after migration failure.", closeFailure)
                            } finally {
                                guilds.abortMigration()
                            }
                        }
                    }
                }.sync {
                    guilds.flushDeferredSnapshot()
                    if (completed.get()) {
                        guilds.commandManager.getCommandIssuer(issuer.getIssuer())
                            .sendInfo(Messages.MIGRATE__COMPLETE, "{amount}", guildHandler.guildsSize.toString())
                    } else {
                        if (migrationBegun.compareAndSet(true, false)) guilds.abortMigration()
                        LoggingUtils.severe("Guild data migration failed; the existing backend remains active.", failure.get())
                        val message = if (failure.get() is IllegalArgumentException) {
                            Messages.MIGRATE__SAME_BACKEND
                        } else {
                            Messages.MIGRATE__CONNECTION_FAILED
                        }
                        guilds.commandManager.getCommandIssuer(issuer.getIssuer()).sendInfo(message)
                    }
                    actionHandler.removeAction(issuer.getIssuer())
                }.execute()
            }

            override fun decline() {
                currentCommandIssuer.sendInfo(Messages.MIGRATE__CANCELLED)
                actionHandler.removeAction(issuer.getIssuer())
            }
        })
    }

    @Subcommand("console unclaimall")
    @Description("{@@descriptions.console-unclaim-all}")
    @CommandPermission(Constants.ADMIN_PERM)
    fun unclaim(issuer: CommandIssuer) {
        if (issuer.isPlayer) {
            throw ExpectationNotMet(Messages.ERROR__CONSOLE_COMMAND)
        }

        if (!ClaimUtils.isEnabled(settingsManager)) {
            throw ExpectationNotMet(Messages.CLAIM__HOOK_DISABLED)
        }

        currentCommandIssuer.sendInfo(Messages.UNCLAIM__ALL_WARNING)
        actionHandler.addAction(issuer.getIssuer(), object : ConfirmAction {
            override fun accept() {
                val wrapper = WorldGuardWrapper.getInstance()
                guildHandler.guilds.values.forEach { guild ->
                    if (ClaimUtils.checkAlreadyExist(wrapper, guild)) {
                        ClaimUtils.removeClaim(wrapper, guild)
                    }
                }
                currentCommandIssuer.sendInfo(Messages.UNCLAIM__ALL_SUCCESS)
                // Without this the action stays registered, so every later /guilds confirm silently
                // re-runs a destructive unclaim-all.
                actionHandler.removeAction(issuer.getIssuer())
            }

            override fun decline() {
                currentCommandIssuer.sendInfo(Messages.UNCLAIM__ALL_CANCELLED)
                actionHandler.removeAction(issuer.getIssuer())
            }
        })
    }
}
