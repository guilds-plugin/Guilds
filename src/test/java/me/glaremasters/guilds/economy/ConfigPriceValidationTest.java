package me.glaremasters.guilds.economy;

import ch.jalu.configme.SettingsManager;
import co.aikar.commands.CommandIssuer;
import co.aikar.commands.CommandManager;
import me.glaremasters.guilds.actions.ActionHandler;
import me.glaremasters.guilds.commands.homes.CommandHome;
import me.glaremasters.guilds.commands.management.CommandRename;
import me.glaremasters.guilds.commands.management.CommandUpgrade;
import me.glaremasters.guilds.configuration.sections.CostSettings;
import me.glaremasters.guilds.configuration.sections.GuildSettings;
import me.glaremasters.guilds.configuration.sections.HooksSettings;
import me.glaremasters.guilds.cooldowns.CooldownHandler;
import me.glaremasters.guilds.exceptions.ExpectationNotMet;
import me.glaremasters.guilds.guild.Guild;
import me.glaremasters.guilds.guild.GuildHandler;
import me.glaremasters.guilds.guild.GuildTier;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Covers configured prices for rename, sethome and upgrade. A negative price used to credit the
 * guild bank when the charge ran, and a non-finite price had no explicit guard at all. Zero stays
 * valid: it is how these features are made free.
 */
class ConfigPriceValidationTest {

    private Player player;
    private AcfCommandContext context;
    private GuildHandler guildHandler;
    private SettingsManager settingsManager;

    @BeforeEach
    void setUp() {
        player = Mockito.mock(Player.class);
        Mockito.when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        Mockito.when(player.getName()).thenReturn("Tester");

        final CommandIssuer issuer = Mockito.mock(CommandIssuer.class);
        final CommandManager manager = Mockito.mock(CommandManager.class);
        Mockito.when(manager.getCommandIssuer(player)).thenReturn(issuer);
        context = new AcfCommandContext(manager, issuer);

        guildHandler = Mockito.mock(GuildHandler.class);
        Mockito.when(guildHandler.getGuilds()).thenReturn(new HashMap<>());
        settingsManager = Mockito.mock(SettingsManager.class);
        Mockito.when(settingsManager.getProperty(GuildSettings.BLACKLIST_TOGGLE)).thenReturn(false);
        Mockito.when(settingsManager.getProperty(GuildSettings.NAME_REQUIREMENTS)).thenReturn("[a-zA-Z0-9]{1,64}");
        Mockito.when(settingsManager.getProperty(GuildSettings.INCLUDE_COLOR_CODES)).thenReturn(false);
        Mockito.when(settingsManager.getProperty(HooksSettings.WORLDGUARD)).thenReturn(false);
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    private static GuildTier tier(int level, double cost) {
        return GuildTier.builder().level(level).name("Tier " + level).cost(cost).maxBankBalance(10_000.0).build();
    }

    private static Guild guild() {
        return Guild.builder()
                .id(UUID.randomUUID())
                .name("OldName")
                .prefix("")
                .balance(500.0)
                .tier(tier(1, 0.0))
                .members(new ArrayList<>())
                .build();
    }

    @Test
    @DisplayName("a negative rename price refuses the rename and leaves the bank and name unchanged")
    void negativeRenamePriceIsRefused() {
        Mockito.when(settingsManager.getProperty(CostSettings.RENAME)).thenReturn(-100.0);
        final Guild guild = guild();

        final CommandRename command = new CommandRename();
        command.setGuildHandler(guildHandler);
        command.setSettingsManager(settingsManager);

        assertThrows(ExpectationNotMet.class, () -> command.rename(player, guild, "NewName"));

        assertEquals(500.0, guild.getBalance(), 0.001, "a negative price must not credit the bank");
        assertEquals("OldName", guild.getName(), "a refused rename must not change the name");
    }

    @Test
    @DisplayName("a rename price of zero still renames for free")
    void zeroRenamePriceStillRenames() {
        Mockito.when(settingsManager.getProperty(CostSettings.RENAME)).thenReturn(0.0);
        final Guild guild = guild();

        final CommandRename command = new CommandRename();
        command.setGuildHandler(guildHandler);
        command.setSettingsManager(settingsManager);

        final PluginManager pluginManager = Mockito.mock(PluginManager.class);
        try (MockedStatic<Bukkit> bukkit = Mockito.mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);
            command.rename(player, guild, "NewName");
        }

        assertEquals(500.0, guild.getBalance(), 0.001);
        assertEquals("NewName", guild.getName());
    }

    @Test
    @DisplayName("negative and non-finite sethome prices refuse and leave the bank unchanged")
    void invalidSethomePricesAreRefused() {
        final CommandHome command = new CommandHome();
        command.setGuildHandler(guildHandler);
        command.setSettingsManager(settingsManager);
        command.setCooldownHandler(Mockito.mock(CooldownHandler.class));
        command.setEconomy(Mockito.mock(Economy.class));

        for (double cost : List.of(-100.0, Double.NEGATIVE_INFINITY, Double.NaN, Double.POSITIVE_INFINITY)) {
            Mockito.when(settingsManager.getProperty(CostSettings.SETHOME)).thenReturn(cost);
            final Guild guild = guild();

            assertThrows(ExpectationNotMet.class, () -> command.set(player, guild),
                    "sethome price " + cost + " should be refused");
            assertEquals(500.0, guild.getBalance(), 0.001, "sethome price " + cost + " must not change the bank");
        }
    }

    @Test
    @DisplayName("a negative upgrade cost refuses before any confirmation and leaves the bank unchanged")
    void negativeUpgradeCostIsRefused() {
        final Guild guild = guild();
        Mockito.when(guildHandler.getNextGuildTier(guild)).thenReturn(tier(2, -100.0));

        final ActionHandler actionHandler = new ActionHandler();
        final CommandUpgrade command = new CommandUpgrade();
        command.setGuildHandler(guildHandler);
        command.setActionHandler(actionHandler);
        command.setSettingsManager(settingsManager);
        command.setPermission(Mockito.mock(Permission.class));

        assertThrows(ExpectationNotMet.class, () -> command.upgrade(player, guild));

        assertEquals(500.0, guild.getBalance(), 0.001, "a negative cost must not credit the bank");
        assertEquals(1, guild.getTier().getLevel(), "a refused upgrade must not change the tier");
        assertNull(actionHandler.getAction(player), "a refused upgrade must not leave a confirmation pending");
    }
}
