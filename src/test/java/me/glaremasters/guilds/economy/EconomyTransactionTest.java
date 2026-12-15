package me.glaremasters.guilds.economy;

import ch.jalu.configme.SettingsManager;
import co.aikar.commands.CommandIssuer;
import co.aikar.commands.CommandManager;
import co.aikar.taskchain.TaskChain;
import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.actions.ActionHandler;
import me.glaremasters.guilds.actions.ConfirmAction;
import me.glaremasters.guilds.commands.bank.CommandBank;
import me.glaremasters.guilds.commands.management.CommandCreate;
import me.glaremasters.guilds.configuration.sections.CostSettings;
import me.glaremasters.guilds.configuration.sections.GuildSettings;
import me.glaremasters.guilds.cooldowns.CooldownHandler;
import me.glaremasters.guilds.exceptions.ExpectationNotMet;
import me.glaremasters.guilds.guild.Guild;
import me.glaremasters.guilds.guild.GuildHandler;
import me.glaremasters.guilds.guild.GuildRole;
import me.glaremasters.guilds.guild.GuildTier;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Covers the money that moves between a player and a guild bank or guild creation.
 *
 * <p>Vault transactions answer with a response saying whether the money moved. The commands used
 * to discard that answer and commit the guild side anyway: a refused deposit credited the bank
 * with money never taken, a refused withdrawal debited money the player never received, and a
 * refused creation charge registered the guild before charging (for free, if the charge failed).
 *
 * <p>The economy is a mock over a tracked balance: a refused transaction leaves it untouched and
 * answers FAILURE, exactly the provider behaviour these tests pin. The commands under test throw
 * {@link ExpectationNotMet} on failure, before any guild state changes.
 */
class EconomyTransactionTest {

    private static final UUID PLAYER_ID = UUID.randomUUID();
    private static final double STARTING_BALANCE = 1000.0;
    private static final double CREATION_COST = 100.0;

    private Player player;
    private AcfCommandContext context;
    private Economy economy;
    private double[] balance;
    private boolean withdrawFails;
    private boolean depositFails;

    @BeforeEach
    void setUp() {
        player = Mockito.mock(Player.class);
        Mockito.when(player.getUniqueId()).thenReturn(PLAYER_ID);
        Mockito.when(player.getName()).thenReturn("Tester");

        final CommandIssuer issuer = Mockito.mock(CommandIssuer.class);
        final CommandManager manager = Mockito.mock(CommandManager.class);
        Mockito.when(manager.getCommandIssuer(player)).thenReturn(issuer);
        context = new AcfCommandContext(manager, issuer);

        balance = new double[]{STARTING_BALANCE};
        economy = trackedEconomy();
    }

    @AfterEach
    void tearDown() {
        context.close();
    }

    private Economy trackedEconomy() {
        final Economy mock = Mockito.mock(Economy.class);
        Mockito.when(mock.getBalance(Mockito.any(OfflinePlayer.class))).thenAnswer(inv -> balance[0]);
        Mockito.when(mock.withdrawPlayer(Mockito.any(OfflinePlayer.class), Mockito.anyDouble())).thenAnswer(inv -> {
            final double amount = inv.getArgument(1);
            if (withdrawFails) {
                return new EconomyResponse(amount, balance[0], EconomyResponse.ResponseType.FAILURE, "Insufficient funds");
            }
            balance[0] -= amount;
            return new EconomyResponse(amount, balance[0], EconomyResponse.ResponseType.SUCCESS, null);
        });
        Mockito.when(mock.depositPlayer(Mockito.any(OfflinePlayer.class), Mockito.anyDouble())).thenAnswer(inv -> {
            final double amount = inv.getArgument(1);
            if (depositFails) {
                return new EconomyResponse(amount, balance[0], EconomyResponse.ResponseType.FAILURE, "Insufficient funds");
            }
            balance[0] += amount;
            return new EconomyResponse(amount, balance[0], EconomyResponse.ResponseType.SUCCESS, null);
        });
        return mock;
    }

    @Test
    @DisplayName("a refused deposit leaves the player and the bank where they were")
    void refusedDeposit() {
        withdrawFails = true;
        final Guild guild = guildWithBalance(0.0);
        final CommandBank command = new CommandBank();
        command.setEconomy(economy);

        try (MockedStatic<Bukkit> bukkit = mockBukkit()) {
            assertThrows(ExpectationNotMet.class, () -> command.deposit(player, guild, 250.0));
        }

        assertEquals(STARTING_BALANCE, balance[0], 0.001, "a refused deposit must not take money from the player");
        assertEquals(0.0, guild.getBalance(), 0.001, "a refused deposit must not credit the bank");
        Mockito.verify(economy).withdrawPlayer(player, 250.0);
    }

    @Test
    @DisplayName("a refused withdrawal leaves the player and the bank where they were")
    void refusedWithdrawal() {
        depositFails = true;
        final Guild guild = guildWithBalance(500.0);
        final CommandBank command = new CommandBank();
        command.setEconomy(economy);

        try (MockedStatic<Bukkit> bukkit = mockBukkit()) {
            assertThrows(ExpectationNotMet.class, () -> command.withdraw(player, guild, 150.0));
        }

        assertEquals(STARTING_BALANCE, balance[0], 0.001, "a refused withdrawal must not pay the player");
        assertEquals(500.0, guild.getBalance(), 0.001, "a refused withdrawal must not debit the bank");
        Mockito.verify(economy).depositPlayer(player, 150.0);
    }

    @Test
    @DisplayName("a deposit that goes through moves the money into the bank")
    void successfulDeposit() {
        final Guild guild = guildWithBalance(0.0);
        final CommandBank command = new CommandBank();
        command.setEconomy(economy);

        try (MockedStatic<Bukkit> bukkit = mockBukkit()) {
            command.deposit(player, guild, 250.0);
        }

        assertEquals(STARTING_BALANCE - 250.0, balance[0], 0.001);
        assertEquals(250.0, guild.getBalance(), 0.001);
    }

    @Test
    @DisplayName("a withdrawal that goes through moves the money out of the bank")
    void successfulWithdrawal() {
        final Guild guild = guildWithBalance(500.0);
        final CommandBank command = new CommandBank();
        command.setEconomy(economy);

        try (MockedStatic<Bukkit> bukkit = mockBukkit()) {
            command.withdraw(player, guild, 150.0);
        }

        assertEquals(STARTING_BALANCE + 150.0, balance[0], 0.001);
        assertEquals(350.0, guild.getBalance(), 0.001);
    }

    @Test
    @DisplayName("a deposit listener crediting the bank is not overwritten by the deposit")
    void depositListenerCreditIsPreserved() {
        final Guild guild = guildWithBalance(500.0);
        final CommandBank command = new CommandBank();
        command.setEconomy(economy);

        try (MockedStatic<Bukkit> bukkit = mockBukkitSettingBalance(guild, 600.0)) {
            command.deposit(player, guild, 250.0);
        }

        assertEquals(STARTING_BALANCE - 250.0, balance[0], 0.001);
        assertEquals(850.0, guild.getBalance(), 0.001, "the listener credit and the deposit should both count");
    }

    @Test
    @DisplayName("a deposit listener pushing the bank over the tier maximum refuses the deposit before Vault")
    void depositListenerPushOverTierMaxIsRefusedBeforeVault() {
        final Guild guild = guildWithBalance(9900.0);
        final CommandBank command = new CommandBank();
        command.setEconomy(economy);

        try (MockedStatic<Bukkit> bukkit = mockBukkitSettingBalance(guild, 9950.0)) {
            assertThrows(ExpectationNotMet.class, () -> command.deposit(player, guild, 100.0));
        }

        assertEquals(STARTING_BALANCE, balance[0], 0.001, "a refused deposit must not take money from the player");
        assertEquals(9950.0, guild.getBalance(), 0.001);
        Mockito.verify(economy, Mockito.never()).withdrawPlayer(Mockito.any(OfflinePlayer.class), Mockito.anyDouble());
    }

    @Test
    @DisplayName("a withdrawal listener spending the bank aborts the withdrawal")
    void withdrawListenerSpendAbortsWithdrawal() {
        final Guild guild = guildWithBalance(500.0);
        final CommandBank command = new CommandBank();
        command.setEconomy(economy);

        try (MockedStatic<Bukkit> bukkit = mockBukkitSettingBalance(guild, 100.0)) {
            assertThrows(ExpectationNotMet.class, () -> command.withdraw(player, guild, 150.0));
        }

        assertEquals(STARTING_BALANCE, balance[0], 0.001, "an aborted withdrawal must not pay the player");
        assertEquals(100.0, guild.getBalance(), 0.001);
        Mockito.verify(economy, Mockito.never()).depositPlayer(Mockito.any(OfflinePlayer.class), Mockito.anyDouble());
    }

    @Test
    @DisplayName("a withdrawal listener crediting the bank is not overwritten by the withdrawal")
    void withdrawListenerCreditIsPreserved() {
        final Guild guild = guildWithBalance(500.0);
        final CommandBank command = new CommandBank();
        command.setEconomy(economy);

        try (MockedStatic<Bukkit> bukkit = mockBukkitSettingBalance(guild, 600.0)) {
            command.withdraw(player, guild, 150.0);
        }

        assertEquals(STARTING_BALANCE + 150.0, balance[0], 0.001);
        assertEquals(450.0, guild.getBalance(), 0.001, "the listener credit and the withdrawal should both count");
    }

    @Test
    @DisplayName("a refused creation charge leaves no guild, no membership and no charge")
    void refusedGuildCreationCharge() {
        withdrawFails = true;
        final GuildHandler guildHandler = guildHandler(new HashMap<>());
        final ActionHandler actionHandler = new ActionHandler();

        try (MockedStatic<Bukkit> bukkit = mockBukkit();
             MockedStatic<Guilds> guilds = mockGuilds()) {
            final ConfirmAction action = promptCreation(actionHandler, guildHandler, CREATION_COST);
            assertThrows(ExpectationNotMet.class, action::accept);
        }

        assertEquals(STARTING_BALANCE, balance[0], 0.001);
        Mockito.verify(guildHandler, Mockito.never()).addGuild(Mockito.any());
        Mockito.verify(guildHandler, Mockito.never()).addToMemberCache(Mockito.any(), Mockito.any());
        Mockito.verify(economy).withdrawPlayer(player, CREATION_COST);
    }

    @Test
    @DisplayName("a creation confirmed after the name was taken registers nothing and charges nothing")
    void creationRevalidatedAgainstNameTaken() {
        final Map<UUID, Guild> guilds = new HashMap<>();
        final GuildHandler guildHandler = guildHandler(guilds);
        final ActionHandler actionHandler = new ActionHandler();

        try (MockedStatic<Bukkit> bukkit = mockBukkit();
             MockedStatic<Guilds> guildsStatic = mockGuilds()) {
            final ConfirmAction action = promptCreation(actionHandler, guildHandler, CREATION_COST);

            guilds.put(UUID.randomUUID(), Guild.builder().id(UUID.randomUUID()).name("TestGuild").prefix("").members(new ArrayList<>()).build());

            assertThrows(ExpectationNotMet.class, action::accept);
        }

        assertEquals(STARTING_BALANCE, balance[0], 0.001);
        Mockito.verify(economy, Mockito.never()).withdrawPlayer(Mockito.any(OfflinePlayer.class), Mockito.anyDouble());
        Mockito.verify(guildHandler, Mockito.never()).addGuild(Mockito.any());
    }

    @Test
    @DisplayName("a creation confirmed after joining another guild registers nothing and charges nothing")
    void creationRevalidatedAgainstExistingMembership() {
        final GuildHandler guildHandler = guildHandler(new HashMap<>());
        final ActionHandler actionHandler = new ActionHandler();
        final Guild elsewhere = guildWithBalance(0.0);

        try (MockedStatic<Bukkit> bukkit = mockBukkit();
             MockedStatic<Guilds> guildsStatic = mockGuilds()) {
            final ConfirmAction action = promptCreation(actionHandler, guildHandler, CREATION_COST);

            Mockito.when(guildHandler.getGuild(player)).thenReturn(elsewhere);

            assertThrows(ExpectationNotMet.class, action::accept);
        }

        assertEquals(STARTING_BALANCE, balance[0], 0.001);
        Mockito.verify(economy, Mockito.never()).withdrawPlayer(Mockito.any(OfflinePlayer.class), Mockito.anyDouble());
        Mockito.verify(guildHandler, Mockito.never()).addGuild(Mockito.any());
    }

    @Test
    @DisplayName("a paid creation still creates the guild and takes the money")
    void successfulGuildCreation() {
        final GuildHandler guildHandler = guildHandler(new HashMap<>());
        final ActionHandler actionHandler = new ActionHandler();

        try (MockedStatic<Bukkit> bukkit = mockBukkit();
             MockedStatic<Guilds> mockedGuilds = mockGuilds()) {
            promptCreation(actionHandler, guildHandler, CREATION_COST).accept();
        }

        assertEquals(STARTING_BALANCE - CREATION_COST, balance[0], 0.001);
        Mockito.verify(guildHandler, Mockito.times(1)).addGuild(Mockito.any());
        Mockito.verify(guildHandler, Mockito.times(1)).addToMemberCache(Mockito.any(), Mockito.any());
    }

    @Test
    @DisplayName("a creation that costs nothing needs no transaction at all")
    void freeGuildCreation() {
        withdrawFails = true;
        final GuildHandler guildHandler = guildHandler(new HashMap<>());
        final ActionHandler actionHandler = new ActionHandler();

        try (MockedStatic<Bukkit> bukkit = mockBukkit();
             MockedStatic<Guilds> mockedGuilds = mockGuilds()) {
            promptCreation(actionHandler, guildHandler, 0.0).accept();
        }

        assertEquals(STARTING_BALANCE, balance[0], 0.001);
        Mockito.verify(economy, Mockito.never()).withdrawPlayer(Mockito.any(OfflinePlayer.class), Mockito.anyDouble());
        Mockito.verify(guildHandler, Mockito.times(1)).addGuild(Mockito.any());
    }

    /**
     * Runs the create command and returns the pending confirmation, the way a player would.
     */
    private ConfirmAction promptCreation(ActionHandler actionHandler, GuildHandler guildHandler, double cost) {
        final CommandCreate command = new CommandCreate();
        command.setEconomy(economy);
        command.setGuildHandler(guildHandler);
        command.setActionHandler(actionHandler);
        command.setSettingsManager(settingsManager(cost));
        command.setCooldownHandler(new CooldownHandler(null));
        command.setPermission(Mockito.mock(Permission.class));

        command.create(player, "TestGuild", null);

        final ConfirmAction action = actionHandler.getAction(player);
        assertNotNull(action, "the create command should have asked for a confirmation");
        return action;
    }

    private static GuildHandler guildHandler(Map<UUID, Guild> guilds) {
        final GuildHandler guildHandler = Mockito.mock(GuildHandler.class);
        Mockito.when(guildHandler.getGuilds()).thenReturn(guilds);
        Mockito.when(guildHandler.getGuildRole(0)).thenReturn(new GuildRole("GuildMaster", "guilds.roles.master", 0));
        Mockito.when(guildHandler.getGuildTier(1)).thenReturn(tier());
        return guildHandler;
    }

    private static SettingsManager settingsManager(double cost) {
        final SettingsManager settingsManager = Mockito.mock(SettingsManager.class);
        Mockito.when(settingsManager.getProperty(CostSettings.CREATION)).thenReturn(cost);
        Mockito.when(settingsManager.getProperty(GuildSettings.BLACKLIST_TOGGLE)).thenReturn(false);
        Mockito.when(settingsManager.getProperty(GuildSettings.NAME_REQUIREMENTS)).thenReturn("[a-zA-Z0-9]{1,64}");
        Mockito.when(settingsManager.getProperty(GuildSettings.INCLUDE_COLOR_CODES)).thenReturn(false);
        Mockito.when(settingsManager.getProperty(GuildSettings.DISABLE_PREFIX)).thenReturn(true);
        return settingsManager;
    }

    private static Guild guildWithBalance(double balance) {
        return Guild.builder()
                .id(UUID.randomUUID())
                .name("TestGuild")
                .prefix("")
                .balance(balance)
                .tier(tier())
                .members(new ArrayList<>())
                .build();
    }

    private static GuildTier tier() {
        return GuildTier.builder()
                .level(1)
                .name("Tier 1")
                .maxBankBalance(10_000.0)
                .build();
    }

    private static MockedStatic<Bukkit> mockBukkitSettingBalance(Guild guild, double balance) {
        final PluginManager pluginManager = Mockito.mock(PluginManager.class);
        Mockito.doAnswer(invocation -> {
            guild.setBalance(balance);
            return null;
        }).when(pluginManager).callEvent(Mockito.any(Event.class));

        final MockedStatic<Bukkit> bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getPluginManager).thenReturn(pluginManager);
        return bukkit;
    }

    private static MockedStatic<Bukkit> mockBukkit() {
        final MockedStatic<Bukkit> bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getPluginManager).thenReturn(Mockito.mock(PluginManager.class));
        return bukkit;
    }

    private static MockedStatic<Guilds> mockGuilds() {
        final TaskChain<?>[] holder = new TaskChain<?>[1];
        final TaskChain<?> chain = Mockito.mock(TaskChain.class, invocation -> {
            final Class<?> returnType = invocation.getMethod().getReturnType();
            if (returnType.isAssignableFrom(TaskChain.class)) {
                return holder[0];
            }
            return Mockito.RETURNS_DEFAULTS.answer(invocation);
        });
        holder[0] = chain;

        final MockedStatic<Guilds> guilds = Mockito.mockStatic(Guilds.class);
        guilds.when(() -> Guilds.newChain()).thenReturn(holder[0]);
        return guilds;
    }
}
