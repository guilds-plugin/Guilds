package me.glaremasters.guilds.utils;

import me.glaremasters.guilds.guild.Guild;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.codemc.worldguardwrapper.WorldGuardWrapper;
import org.codemc.worldguardwrapper.region.IWrappedRegion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers guild claim lookup for membership changes. A claim lives in the world where it was
 * created, so looking it up in the world the joining or leaving player happens to stand in
 * misses it on multi-world servers: the member is never added, or an ex-member keeps access.
 */
class ClaimUtilsTest {

    private static Guild guild(UUID id) {
        return Guild.builder().id(id).name("TestGuild").prefix("").members(new java.util.ArrayList<>()).build();
    }

    @Test
    @DisplayName("the guild claim is found in a world other than the player's")
    void claimFoundInAnotherWorld() {
        final UUID guildId = UUID.randomUUID();
        final World playerWorld = Mockito.mock(World.class);
        final World claimWorld = Mockito.mock(World.class);
        final IWrappedRegion region = Mockito.mock(IWrappedRegion.class);

        final WorldGuardWrapper wrapper = Mockito.mock(WorldGuardWrapper.class);
        Mockito.when(wrapper.getRegion(playerWorld, guildId.toString())).thenReturn(Optional.empty());
        Mockito.when(wrapper.getRegion(claimWorld, guildId.toString())).thenReturn(Optional.of(region));

        final Player player = Mockito.mock(Player.class);
        Mockito.when(player.getWorld()).thenReturn(playerWorld);

        try (MockedStatic<Bukkit> bukkit = Mockito.mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getWorlds).thenReturn(List.of(playerWorld, claimWorld));

            assertSame(region, ClaimUtils.getGuildClaim(wrapper, guild(guildId)).orElseThrow(),
                    "the claim should be found in the claim's own world");
            assertTrue(ClaimUtils.getGuildClaim(wrapper, player, guild(guildId)).isEmpty(),
                    "the player overload keeps its world-specific behaviour and only looks in the player's world");
        }
    }

    @Test
    @DisplayName("the player overload finds the claim in the player's own world")
    void playerOverloadFindsClaimInPlayersOwnWorld() {
        final UUID guildId = UUID.randomUUID();
        final World playerWorld = Mockito.mock(World.class);
        final IWrappedRegion region = Mockito.mock(IWrappedRegion.class);

        final WorldGuardWrapper wrapper = Mockito.mock(WorldGuardWrapper.class);
        Mockito.when(wrapper.getRegion(playerWorld, guildId.toString())).thenReturn(Optional.of(region));

        final Player player = Mockito.mock(Player.class);
        Mockito.when(player.getWorld()).thenReturn(playerWorld);

        assertSame(region, ClaimUtils.getGuildClaim(wrapper, player, guild(guildId)).orElseThrow());
    }

    @Test
    @DisplayName("no claim in any loaded world returns empty")
    void noClaimAnywhereIsEmpty() {
        final UUID guildId = UUID.randomUUID();
        final World world = Mockito.mock(World.class);

        final WorldGuardWrapper wrapper = Mockito.mock(WorldGuardWrapper.class);
        Mockito.when(wrapper.getRegion(world, guildId.toString())).thenReturn(Optional.empty());

        try (MockedStatic<Bukkit> bukkit = Mockito.mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getWorlds).thenReturn(List.of(world));
            assertTrue(ClaimUtils.getGuildClaim(wrapper, guild(guildId)).isEmpty());
        }
    }

    @Test
    @DisplayName("no loaded worlds returns empty without asking WorldGuard")
    void noWorldsIsEmpty() {
        final WorldGuardWrapper wrapper = Mockito.mock(WorldGuardWrapper.class);

        try (MockedStatic<Bukkit> bukkit = Mockito.mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getWorlds).thenReturn(List.of());
            assertTrue(ClaimUtils.getGuildClaim(wrapper, guild(UUID.randomUUID())).isEmpty());
        }

        Mockito.verifyNoInteractions(wrapper);
    }
}
