package me.glaremasters.guilds.guild;

import ch.jalu.configme.SettingsManager;
import co.aikar.taskchain.TaskChain;
import co.aikar.taskchain.TaskChainTasks;
import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.configuration.sections.PluginSettings;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers asynchronous Vault permission writes being dispatched onto one shared chain, so
 * back-to-back operations on the same node (remove then add, successive tier upgrades) cannot
 * overtake each other on the taskchain thread pool and leave the stale write last.
 */
class PermissionOrderingTest {

    private GuildHandler handler;
    private Permission permission;
    private List<String> chainNames;
    private List<TaskChainTasks.GenericTask> submitted;
    private MockedStatic<Guilds> guildsStatic;
    private OfflinePlayer player;

    @BeforeEach
    void setUp() {
        final SettingsManager settingsManager = Mockito.mock(SettingsManager.class);
        Mockito.when(settingsManager.getProperty(PluginSettings.RUN_VAULT_ASYNC)).thenReturn(true);
        handler = new GuildHandler(settingsManager);

        permission = Mockito.mock(Permission.class);
        chainNames = new ArrayList<>();
        submitted = new ArrayList<>();

        player = Mockito.mock(OfflinePlayer.class);
        Mockito.when(player.getUniqueId()).thenReturn(UUID.randomUUID());

        final TaskChain<Object> chain = Mockito.mock(TaskChain.class);
        Mockito.when(chain.async(Mockito.any(TaskChainTasks.GenericTask.class))).thenAnswer(invocation -> {
            submitted.add(invocation.getArgument(0));
            return chain;
        });

        guildsStatic = Mockito.mockStatic(Guilds.class);
        guildsStatic.when(() -> Guilds.newSharedChain(Mockito.anyString())).thenAnswer(invocation -> {
            chainNames.add(invocation.getArgument(0));
            return chain;
        });
    }

    @org.junit.jupiter.api.AfterEach
    void tearDown() {
        guildsStatic.close();
    }

    @Test
    @DisplayName("remove, add and tier writes all use the same shared chain in submission order")
    void allVaultWritesShareOneOrderedChain() {
        final List<String> order = new ArrayList<>();
        Mockito.doAnswer(invocation -> {
            order.add("remove:" + invocation.getArgument(2));
            return true;
        }).when(permission).playerRemove(Mockito.isNull(), Mockito.any(OfflinePlayer.class), Mockito.anyString());
        Mockito.doAnswer(invocation -> {
            order.add("add:" + invocation.getArgument(2));
            return true;
        }).when(permission).playerAdd(Mockito.isNull(), Mockito.any(OfflinePlayer.class), Mockito.anyString());

        handler.removePerms(permission, player, List.of("shared.node"));
        handler.addPerms(permission, player, List.of("shared.node"));

        final Guild guild = Guild.builder()
                .id(UUID.randomUUID())
                .name("TestGuild")
                .prefix("")
                .tier(GuildTier.builder().level(2).name("Tier 2").permissions(List.of("shared.node")).build())
                .members(new ArrayList<>(List.of(new GuildMember(player.getUniqueId(), new GuildRole("Member", "guilds.roles.member", 3)))))
                .build();
        final GuildTier from = GuildTier.builder().level(1).name("Tier 1").permissions(List.of("shared.node")).build();

        try (MockedStatic<Bukkit> bukkit = Mockito.mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getOfflinePlayer(Mockito.any(UUID.class))).thenReturn(player);
            handler.applyTierPerms(permission, guild, from);
        }

        assertEquals(List.of("vault-permissions", "vault-permissions", "vault-permissions"), chainNames);
        assertEquals(3, submitted.size());

        submitted.forEach(TaskChainTasks.GenericTask::runGeneric);

        assertEquals(List.of("remove:shared.node", "add:shared.node", "remove:shared.node", "add:shared.node"), order,
                "writes must land in submission order so the last write to a node wins");
        assertTrue(order.indexOf("add:shared.node") < order.lastIndexOf("remove:shared.node"));
    }
}
