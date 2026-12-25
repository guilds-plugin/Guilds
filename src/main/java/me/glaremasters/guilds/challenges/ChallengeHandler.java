package me.glaremasters.guilds.challenges;

import ch.jalu.configme.SettingsManager;
import co.aikar.commands.ACFBukkitUtil;
import co.aikar.commands.PaperCommandManager;
import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.api.events.challenges.GuildWarEndEvent;
import me.glaremasters.guilds.arena.Arena;
import me.glaremasters.guilds.configuration.sections.WarSettings;
import me.glaremasters.guilds.guild.Guild;
import me.glaremasters.guilds.guild.GuildChallenge;
import me.glaremasters.guilds.guild.GuildMember;
import me.glaremasters.guilds.guild.GuildRolePerm;
import me.glaremasters.guilds.messages.Messages;
import me.glaremasters.guilds.utils.LoggingUtils;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Created by Glare
 * Date: 7/12/2019
 * Time: 2:50 PM
 */
public class ChallengeHandler {

    private final Set<GuildChallenge> challenges = new HashSet<>();
    private final Guilds guilds;

    public ChallengeHandler(Guilds guilds) {
        this.guilds = guilds;
    }

    /**
     * Called when the plugin is first enabled to load all the challenges
     */
    public void loadChallenges() {
        try {
            final Set<GuildChallenge> loaded = guilds.getDatabase().getChallengeAdapter().getAllChallenges();
            for (final GuildChallenge challenge : loaded) {
                if (!challenge.isCompleted()) {
                    challenge.setCompleted(true);
                }
                challenges.add(challenge);
            }
        } catch (IOException ex) {
            LoggingUtils.severe("An error occurred while loading guild challenges.", ex);
        }
    }

    /**
     * Save the data of challenges
     * @throws IOException
     */
    public void saveData() throws IOException {
        Map<String, String> records = new LinkedHashMap<>();
        for (GuildChallenge challenge : challenges) {
            try {
                records.put(challenge.getId().toString(), Guilds.getGson().toJson(challenge, GuildChallenge.class));
            } catch (RuntimeException e) {
                LoggingUtils.warn("Unable to capture challenge " + challenge.getId() + "; its stored record will be retained.", e);
            }
        }
        guilds.enqueueChallengeRecords(records);
    }

    /**
     * Save a completed war without serializing the full history when it is safe to do so.
     *
     * <p>Any incomplete tracked challenge keeps the full snapshot path: that snapshot also
     * captures its current state, and must stay ordered with later war-end and autosave snapshots.
     * When every other tracked challenge is complete, only this completed record can have changed
     * as a result of the war-end path.
     */
    void saveDataAfterWarEnd(@NotNull GuildChallenge completedChallenge) throws IOException {
        boolean tracked = false;
        boolean otherIncomplete = false;
        for (GuildChallenge challenge : challenges) {
            if (challenge.getId().equals(completedChallenge.getId())) {
                tracked = true;
            } else if (!challenge.isCompleted()) {
                otherIncomplete = true;
                break;
            }
        }
        if (!completedChallenge.isCompleted() || !tracked || otherIncomplete) {
            saveData();
            return;
        }

        Map<String, String> records = new LinkedHashMap<>();
        try {
            records.put(completedChallenge.getId().toString(), Guilds.getGson().toJson(completedChallenge, GuildChallenge.class));
        } catch (RuntimeException e) {
            LoggingUtils.warn("Unable to capture challenge " + completedChallenge.getId()
                    + "; its stored record will be retained.", e);
        }
        guilds.enqueueChallengeRecords(records);
    }

    /**
     * Create a new Guild Challenge
     * @param challenger the challenging guild
     * @param defender the defending guild
     * @param minPlayer the min amount of players
     * @param maxPlayers the amount of players
     * @return new challenge
     */
    public GuildChallenge createNewChallenge(@NotNull Guild challenger, @NotNull Guild defender, int minPlayer, int maxPlayers, @NotNull Arena arena) {
        return new GuildChallenge(UUID.randomUUID(), System.currentTimeMillis(), challenger,
                defender, false, false,
                false, false, minPlayer, maxPlayers,
                new ArrayList<>(), new ArrayList<>(), arena,
                null, null, new LinkedHashMap<>(), new LinkedHashMap<>());
    }

    /**
     * Add a challenge to the list
     * @param challenge challenge
     */
    public void addChallenge(@NotNull GuildChallenge challenge) {
        challenges.add(challenge);
    }

    /**
     * Remove a challenge from the list
     * @param challenge challenge
     */
    public void removeChallenge(@NotNull GuildChallenge challenge) {
        challenges.remove(challenge);
    }

    /**
     * Removes a challenge from the list by the uuid
     * @param uuid the uuid of the channel to remove
     */
    public void removeChallenge(@NotNull final UUID uuid) {
        challenges.removeIf(challenge -> challenge.getId().equals(uuid));
    }

    /**
     * Get a challenge by it's uuid
     * @param uuid the uuid of the challenge
     * @return the challenge
     */
    public GuildChallenge getChallenge(@NotNull UUID uuid) {
        return challenges.stream().filter(c -> c.getId().equals(uuid)).findAny().orElse(null);
    }

    /**
     * Get a guild challenge by a guild
     * @param guild the guild to check
     * @return the challenge
     */
    public GuildChallenge getChallenge(@NotNull Guild guild) {
        return challenges.stream().filter(c -> (c.getChallenger() == guild || c.getDefender() == guild) && !c.isCompleted()).findFirst().orElse(null);
    }

    /**
     * Get a challenge from a player
     * @param player the player to check
     * @return the challenge they are part of
     */
    public GuildChallenge getChallenge(@NotNull Player player) {
        return getActiveChallenges().stream()
                .filter(c -> (c.getAliveChallengers().containsKey(player.getUniqueId()) || c.getAliveDefenders().containsKey(player.getUniqueId())) && !c.isCompleted())
                .findAny().orElse(null);
    }

    /**
     * Get a list of active challenges
     * @return active challenges
     */
    public List<GuildChallenge> getActiveChallenges() {
        return challenges.stream().filter(GuildChallenge::isStarted).collect(Collectors.toList());
    }

    /**
     * Get a list of the online war people for your guild
     * @param guild the guild to check
     * @return list of online war people
     */
    public List<Player> getOnlineDefenders(@NotNull Guild guild) {
        List<Player> defenders = new ArrayList<>();
        for (GuildMember member : guild.getMembers()) {
            if (!member.getRole().hasPerm(GuildRolePerm.INITIATE_WAR)) continue;
            Player player = Bukkit.getPlayer(member.getUuid());
            if (player != null) defenders.add(player);
        }
        return defenders;
    }

    /**
     * Send a message to all online defenders
     * @param guild the guild defending
     * @param commandManager the command manager
     * @param challenger the guild challenging
     * @param acceptTime
     */
    public void pingOnlineDefenders(@NotNull Guild guild, @NotNull PaperCommandManager commandManager, @NotNull String challenger, int acceptTime) {
        getOnlineDefenders(guild).forEach(m -> commandManager.getCommandIssuer(m).sendInfo(Messages.WAR__INCOMING_CHALLENGE, "{guild}", challenger, "{amount}", String.valueOf(acceptTime)));
    }

    /**
     * Simple method to check if both guilds have enough players online
     * @param challenger challenging guild
     * @param defender defending guild
     * @param amount amount to check
     * @return enough players online
     */
    public boolean checkEnoughOnline(@NotNull Guild challenger, @NotNull Guild defender, int amount) {
        return challenger.getOnlineAsPlayers().size() >= amount && defender.getOnlineAsPlayers().size() >= amount;
    }

    /**
     * Make sure enough players joined the challenge
     * @param challenge the challenge to check
     * @return enough joined or not
     */
    public boolean checkEnoughJoined(@NotNull GuildChallenge challenge) {
        return challenge.getChallengePlayers().size() >= challenge.getMinPlayersPerSide()
                && challenge.getDefendPlayers().size() >= challenge.getMinPlayersPerSide();
    }

    /**
     * Prepare the final list for a challenge
     * @param players the players in the challengeGi
     * @param challenge the challenge this is for
     * @param team the team they are on
     */
    public void prepareFinalList(@NotNull List<UUID> players, @NotNull GuildChallenge challenge, @NotNull String team) {
        final LinkedHashMap<UUID, String> finalList = new LinkedHashMap<>();
        players.forEach(p -> {
            Player player = Bukkit.getPlayer(p);
            if (player != null) {
                finalList.putIfAbsent(p, ACFBukkitUtil.fullLocationToString(player.getLocation()));
            }
        });
        if (team.equalsIgnoreCase("challenger")) {
            challenge.setAliveChallengers(finalList);
        } else {
            challenge.setAliveDefenders(finalList);
        }
    }

    /**
     * Send players to arena
     * @param players the players to send
     * @param location the location to send them to
     */
    public void sendToArena(@NotNull Map<UUID, String> players, @Nullable Location location) {
        if (location == null) {
            LoggingUtils.warn("Unable to send war players to an arena because the arena location is not configured.");
            return;
        }

        players.keySet().forEach(p -> {
            Player player = Bukkit.getPlayer(p);
            if (player != null) {
                player.teleport(location);
            }
        });
    }

    /**
     * Teleport a player out of the arena
     * @param player the player to teleport
     * @param challenge the challenge they are part of
     */
    public void exitArena(Player player, GuildChallenge challenge, Guilds guilds) {
        String location = getAllPlayersAlive(challenge).get(player.getUniqueId());
        if (location != null) {
            player.teleport(ACFBukkitUtil.stringToLocation(location));
            guilds.getCommandManager().getCommandIssuer(player).sendInfo(Messages.WAR__TELEPORTED_BACK);
            player.setHealth(player.getMaxHealth());
        }
    }

    /**
     * Get a combined map of all players
     * @param challenge the challenge to get alive left of
     * @return compiled map
     */
    public Map<UUID, String> getAllPlayersAlive(@NotNull GuildChallenge challenge) {
        return Stream.of(challenge.getAliveChallengers(), challenge.getAliveDefenders()).flatMap(m -> m.entrySet().stream()).collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /**
     * Teleport the remaining players back to their original location
     * @param challenge the challenge to check
     */
    public void teleportRemaining(@NotNull GuildChallenge challenge) {
        getAllPlayersAlive(challenge).forEach((key, value) -> {
            final Location location = ACFBukkitUtil.stringToLocation(value);
            if (location == null) {
                LoggingUtils.warn("Unable to teleport war player " + key + " back because their saved location is invalid.");
                return;
            }

            Bukkit.getScheduler().runTaskLater(guilds, () -> {
                final Player player = Bukkit.getPlayer(key);
                if (player != null) {
                    player.teleport(location);
                }
            }, 1L);
        });
    }

    /**
     * Remove a player from a challenge
     * @param player player to remove
     */
    public void removePlayer(@NotNull Player player) {
        GuildChallenge c = getChallenge(player);
        if (c != null) {
            c.getAliveDefenders().remove(player.getUniqueId());
            c.getAliveChallengers().remove(player.getUniqueId());
        }
    }

    /**
     * Check if a challenge is over because a team won
     * @param challenge the challenge to check
     * @return if it's over or not
     */
    public boolean checkIfOver(@NotNull GuildChallenge challenge) {
        if (challenge.getAliveChallengers().keySet().size() == 0) {
            challenge.setWinner(challenge.getDefender());
            challenge.setLoser(challenge.getChallenger());
            challenge.getDefender().getGuildScore().addWin();
            challenge.getChallenger().getGuildScore().addLoss();
            return true;
        }
        if (challenge.getAliveDefenders().keySet().size() == 0) {
            challenge.setWinner(challenge.getChallenger());
            challenge.setLoser(challenge.getDefender());
            challenge.getDefender().getGuildScore().addLoss();
            challenge.getChallenger().getGuildScore().addWin();
            return true;
        }
        return false;
    }

    /**
     * Announce the winner to the guild
     * @param challenge the challenge to check
     * @param commandManager the command manager
     */
    public void announceWinner(@NotNull GuildChallenge challenge, @NotNull PaperCommandManager commandManager) {
        challenge.getDefender().sendMessage(commandManager, Messages.WAR__WINNER,
                "{guild}", challenge.getWinner().getName());
        challenge.getChallenger().sendMessage(commandManager, Messages.WAR__WINNER,
                "{guild}", challenge.getWinner().getName());
    }

    /**
     * Announce when a player dies
     * @param challenge the challenge to look at
     * @param guilds main class
     * @param player the player that died
     * @param killer possible killer
     * @param cause the reason they died
     */
    public void announceDeath(@NotNull GuildChallenge challenge, @NotNull Guilds guilds, @NotNull Player player, @NotNull Player killer, @NotNull Cause cause) {
        Messages message;
        switch (cause.toString()) {
            case "PLAYER_KILLED_PLAYER":
                message = Messages.WAR__PLAYER_KILLED_PLAYER;
                break;
            case "PLAYER_KILLED_UNKNOWN":
                message = Messages.WAR__PLAYER_KILLED_OTHER;
                break;
            case "PLAYER_KILLED_QUIT":
                message = Messages.WAR__PLAYER_KILLED_QUIT;
                break;
            default:
                message = Messages.WAR__PLAYER_KILLED_OTHER;
                break;
        }
        getAllPlayersAlive(challenge).keySet().forEach(p -> {
            final Player target = Bukkit.getPlayer(p);
            if (target != null) {
                guilds.getCommandManager().getCommandIssuer(target)
                        .sendInfo(message, "{player}", player.getName(), "{killer}", killer.getName());
            }
        });
    }

    /**
     * Give the rewards to the winner
     * @param settingsManager the settings manager
     * @param challenge the challenge
     */
    public void giveRewards(@NotNull SettingsManager settingsManager, @NotNull GuildChallenge challenge) {
        if (settingsManager.getProperty(WarSettings.WAR_REWARDS_ENABLED)) {
            dispatchRewards(rosterOf(challenge.getWinner(), challenge), settingsManager.getProperty(WarSettings.WAR_REWARDS));
        }
    }

    /**
     * Give the rewards to the loser
     * @param settingsManager the settings manager
     * @param challenge the challenge
     */
    public void giveLoserRewards(@NotNull SettingsManager settingsManager, @NotNull GuildChallenge challenge) {
        if (settingsManager.getProperty(WarSettings.WAR_LOSER_REWARDS_ENABLED)) {
            dispatchRewards(rosterOf(challenge.getLoser(), challenge), settingsManager.getProperty(WarSettings.WAR_LOSER_REWARDS));
        }
    }

    /**
     * Get the players that fought on the given Guild's side
     * @param guild the guild to look up
     * @param challenge the challenge
     * @return the roster that belongs to the guild
     */
    @NotNull List<UUID> rosterOf(@NotNull Guild guild, @NotNull GuildChallenge challenge) {
        return guild.getId().equals(challenge.getChallenger().getId())
                ? challenge.getChallengePlayers()
                : challenge.getDefendPlayers();
    }

    private void dispatchRewards(@NotNull List<UUID> roster, @NotNull List<String> commands) {
        roster.forEach(p -> {
            Player player = Bukkit.getPlayer(p);
            if (player != null) {
                commands.forEach(c ->
                        Bukkit.getServer().dispatchCommand(Bukkit.getServer().getConsoleSender(), c.replace("{player}", player.getName())));
            }
        });
    }

    /**
     * Check to see if a Guild can be challenged
     * @param guild the guild to check
     * @param settingsManager the settings manager
     * @return if they can be challenge or not
     */
    public boolean notOnCooldown(@NotNull Guild guild, @NotNull SettingsManager settingsManager) {
        long cooldownTime = TimeUnit.MINUTES.toMillis(settingsManager.getProperty(WarSettings.DEFEND_COOLDOWN));
        long lastDefended = guild.getLastDefended();
        long currentTime = System.currentTimeMillis();

        if (lastDefended == 0) {
            return true;
        }

        return (currentTime - lastDefended > cooldownTime);
    }

    /**
     * Handle finishing of the arena war
     * @param guilds guilds instance
     * @param settingsManager the settings manager
     * @param player player to remove
     * @param challenge the challenge being checked
     */
    public void handleFinish(@NotNull Guilds guilds, @NotNull SettingsManager settingsManager, @NotNull Player player, @NotNull GuildChallenge challenge) {
        removePlayer(player);
        if (checkIfOver(challenge)) {
            // Specify the war is over
            challenge.setStarted(false);
            challenge.setCompleted(true);
            // Open up the arena
            challenge.getArena().setInUse(false);
            // Broadcast the winner
            announceWinner(challenge, guilds.getCommandManager());
            // Move rest of players out of arena
            teleportRemaining(challenge);
            // Run the reward commands
            giveRewards(settingsManager, challenge);
            giveLoserRewards(settingsManager, challenge);
            // Execute post war commands
            if (settingsManager.getProperty(WarSettings.ENABLE_POST_CHALLENGE_COMMANDS)) {
                settingsManager.getProperty(WarSettings.POST_CHALLENGE_COMMANDS).forEach(c -> {
                        c = c.replace("{challenger}", challenge.getChallenger().getName());
                        c = c.replace("{defender}", challenge.getDefender().getName());
                        c = c.replace("{winner}", challenge.getWinner().getName());
                        c = c.replace("{loser}", challenge.getLoser().getName());
                        Bukkit.getServer().dispatchCommand(Bukkit.getServer().getConsoleSender(), c);
                });
            }
            Bukkit.getPluginManager().callEvent(new GuildWarEndEvent(challenge.getChallenger(), challenge.getDefender(), challenge.getWinner()));
            try {
                // Save the details about the challenge
               saveDataAfterWarEnd(challenge);
            } catch (IOException e) {
                LoggingUtils.severe("An error occurred while saving guild challenge data after a war ended.", e);
            }
        }
    }

    /**
     * An enumeration representing the cause of a player's death in a game.
     *
     * Possible causes include:
     * - [PLAYER_KILLED_PLAYER]: The player was killed by another player.
     * - [PLAYER_KILLED_UNKNOWN]: The player's killer is unknown.
     * - [PLAYER_KILLED_QUIT]: The player died due to voluntarily quitting the game.
     */
    public enum Cause {
        /**
         * The player was killed by another player.
         */
        PLAYER_KILLED_PLAYER,

        /**
         * The player's killer is unknown.
         */
        PLAYER_KILLED_UNKNOWN,

        /**
         * The player died due to voluntarily quitting the game.
         */
        PLAYER_KILLED_QUIT
    }


    /**
     * Read only view of every tracked challenge, completed ones included.
     *
     * <p>This is a live view, not a copy: reads follow later changes, and iteration is only as safe
     * as the underlying collection is. What it does stop is writes. Pushing a challenge into this set
     * behind the handler's back skips the arena reservation and the expiry task that
     * {@code /guild war challenge} sets up around {@link #addChallenge(GuildChallenge)}, which leaves
     * an arena marked as in use for the rest of the session with nothing scheduled to release it.
     *
     * @return unmodifiable view of the tracked challenges
     */
    public Set<GuildChallenge> getChallenges() {
        return Collections.unmodifiableSet(challenges);
    }
}
