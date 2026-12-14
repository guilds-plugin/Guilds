package me.glaremasters.guilds.guild;

import ch.jalu.configme.SettingsManager;
import co.aikar.commands.CommandIssuer;
import co.aikar.commands.CommandManager;
import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.challenges.ChallengeHandler;
import me.glaremasters.guilds.messages.Messages;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Covers the derived online-member helpers keeping their output after the single-pass rewrite:
 * same members, same order, offline and permission-less members excluded, and no null players.
 * {@code Bukkit} statics are mocked because there is no server in unit tests.
 */
class GuildOnlineMembersTest {

    private Guild guild;
    private GuildMember plain;
    private GuildMember inviter;
    private GuildMember offlineInviter;
    private Player plainPlayer;
    private Player inviterPlayer;
    private MockedStatic<Bukkit> bukkit;

    @BeforeEach
    void setUp() {
        final GuildRole plainRole = new GuildRole("Member", "guilds.roles.member", 3);
        final GuildRole officerRole = new GuildRole("Officer", "guilds.roles.officer", 1);
        officerRole.addPerm(GuildRolePerm.INVITE);
        officerRole.addPerm(GuildRolePerm.INITIATE_WAR);

        plain = new GuildMember(UUID.randomUUID(), plainRole);
        inviter = new GuildMember(UUID.randomUUID(), officerRole);
        offlineInviter = new GuildMember(UUID.randomUUID(), officerRole);

        guild = new Guild(UUID.randomUUID());
        guild.setMembers(new ArrayList<>(Arrays.asList(plain, inviter, offlineInviter)));

        plainPlayer = Mockito.mock(Player.class);
        inviterPlayer = Mockito.mock(Player.class);

        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(() -> Bukkit.getPlayer(plain.getUuid())).thenReturn(plainPlayer);
        bukkit.when(() -> Bukkit.getPlayer(inviter.getUuid())).thenReturn(inviterPlayer);
        bukkit.when(() -> Bukkit.getPlayer(offlineInviter.getUuid())).thenReturn(null);
        stubOnline(plain, true);
        stubOnline(inviter, true);
        stubOnline(offlineInviter, false);
    }

    @AfterEach
    void tearDown() {
        bukkit.close();
    }

    private void stubOnline(GuildMember member, boolean online) {
        final OfflinePlayer offline = Mockito.mock(OfflinePlayer.class);
        Mockito.when(offline.isOnline()).thenReturn(online);
        bukkit.when(() -> Bukkit.getOfflinePlayer(member.getUuid())).thenReturn(offline);
    }

    @Test
    @DisplayName("online members are the online subset in roster order")
    void onlineMembersUnchanged() {
        assertEquals(Arrays.asList(plain, inviter), guild.getOnlineMembers());
    }

    @Test
    @DisplayName("online players are resolved once per member, offline excluded")
    void onlineAsPlayersUnchanged() {
        assertEquals(Arrays.asList(plainPlayer, inviterPlayer), guild.getOnlineAsPlayers());
    }

    @Test
    @DisplayName("online UUIDs are the online subset in roster order")
    void onlineAsUUIDsUnchanged() {
        assertEquals(Arrays.asList(plain.getUuid(), inviter.getUuid()), guild.getOnlineAsUUIDs());
    }

    @Test
    @DisplayName("only online members with the invite permission are inviters")
    void onlineInvitersUnchanged() {
        final GuildHandler handler = new GuildHandler(Mockito.mock(SettingsManager.class));

        assertEquals(List.of(inviterPlayer), handler.getOnlineInviters(guild));
    }

    @Test
    @DisplayName("only online members with the war permission are defenders")
    void onlineDefendersUnchanged() {
        final ChallengeHandler handler = new ChallengeHandler(Mockito.mock(Guilds.class));

        assertEquals(List.of(inviterPlayer), handler.getOnlineDefenders(guild));
    }

    @Test
    @DisplayName("guild messages reach exactly the online players")
    void sendMessageReachesOnlinePlayersOnly() {
        final CommandManager manager = Mockito.mock(CommandManager.class);
        final CommandIssuer issuer = Mockito.mock(CommandIssuer.class);
        Mockito.when(manager.getCommandIssuer(Mockito.any(Player.class))).thenReturn(issuer);

        guild.sendMessage(manager, Messages.BANK__BALANCE);

        Mockito.verify(issuer, Mockito.times(2)).sendInfo(Mockito.eq(Messages.BANK__BALANCE), Mockito.any(String[].class));
    }
}
