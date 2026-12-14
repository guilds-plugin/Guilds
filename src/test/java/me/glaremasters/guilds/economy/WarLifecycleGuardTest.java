package me.glaremasters.guilds.economy;

import ch.jalu.configme.SettingsManager;
import co.aikar.commands.CommandIssuer;
import co.aikar.commands.CommandManager;
import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.arena.ArenaHandler;
import me.glaremasters.guilds.challenges.ChallengeHandler;
import me.glaremasters.guilds.guild.GuildChallenge;
import me.glaremasters.guilds.commands.war.CommandWar;
import me.glaremasters.guilds.exceptions.ExpectationNotMet;
import me.glaremasters.guilds.guild.Guild;
import me.glaremasters.guilds.guild.GuildHandler;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Covers the war lifecycle guards that run before any event fires: a guild already in a
 * challenge cannot be challenged again, and an accepted challenge cannot be denied (denying
 * freed the arena and removed the challenge while its join/ready timers kept running).
 */
class WarLifecycleGuardTest {

    private Player player;
    private AcfCommandContext context;
    private ChallengeHandler challengeHandler;
    private CommandWar command;

    @BeforeEach
    void setUp() {
        player = Mockito.mock(Player.class);
        Mockito.when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        Mockito.when(player.getName()).thenReturn("Tester");

        final CommandIssuer issuer = Mockito.mock(CommandIssuer.class);
        final CommandManager manager = Mockito.mock(CommandManager.class);
        Mockito.when(manager.getCommandIssuer(player)).thenReturn(issuer);
        context = new AcfCommandContext(manager, issuer);

        challengeHandler = Mockito.mock(ChallengeHandler.class);
        command = new CommandWar();
        command.setGuildHandler(Mockito.mock(GuildHandler.class));
        command.setSettingsManager(Mockito.mock(SettingsManager.class));
        command.setChallengeHandler(challengeHandler);
        command.setArenaHandler(Mockito.mock(ArenaHandler.class));
        command.setGuilds(Mockito.mock(Guilds.class));
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    private Guild guildNamed(String name) {
        return Guild.builder()
                .id(UUID.randomUUID())
                .name(name)
                .prefix("")
                .members(new ArrayList<>())
                .build();
    }

    @Test
    @DisplayName("challenging a guild that already has a challenge is refused")
    void targetAlreadyChallengingIsRefused() {
        final Guild guild = guildNamed("Attackers");
        final Guild target = guildNamed("Defenders");
        Mockito.when(challengeHandler.getChallenge(guild)).thenReturn(null);
        Mockito.when(challengeHandler.getChallenge(target)).thenReturn(Mockito.mock(GuildChallenge.class));

        assertThrows(ExpectationNotMet.class, () -> command.challenge(player, guild, target));
        Mockito.verify(challengeHandler, Mockito.never()).createNewChallenge(Mockito.any(), Mockito.any(), Mockito.anyInt(), Mockito.anyInt(), Mockito.any());
    }

    @Test
    @DisplayName("an accepted challenge cannot be denied")
    void acceptedChallengeCannotBeDenied() {
        final Guild defender = guildNamed("Defenders");
        final Guild challenger = guildNamed("Attackers");
        final GuildChallenge challenge = Mockito.mock(GuildChallenge.class);
        Mockito.when(challenge.getDefender()).thenReturn(defender);
        Mockito.when(challenge.getChallenger()).thenReturn(challenger);
        Mockito.when(challenge.isAccepted()).thenReturn(true);
        Mockito.when(challengeHandler.getChallenge(defender)).thenReturn(challenge);

        assertThrows(ExpectationNotMet.class, () -> command.deny(player, defender));
        Mockito.verify(challengeHandler, Mockito.never()).removeChallenge(Mockito.any(GuildChallenge.class));
    }
}
