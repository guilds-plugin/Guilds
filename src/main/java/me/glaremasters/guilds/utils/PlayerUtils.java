package me.glaremasters.guilds.utils;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.util.UUID;

/**
 * Utility class for working with players in Minecraft.
 */
public class PlayerUtils {

    /**
     * Retrieve a player object from their name.
     *
     * @param target the name of the player
     * @return the player object for the specified name
     */
    public static OfflinePlayer getPlayer(String target) {
        return Bukkit.getOfflinePlayer(target);
    }

    /**
     * Retrieve a player object from their UUID.
     *
     * @param uuid the UUID of the player
     * @return the player object for the specified UUID
     */
    public static OfflinePlayer getPlayer(UUID uuid) {
        return Bukkit.getOfflinePlayer(uuid);
    }

    /**
     * Retrieve a player's display name from their UUID, online or offline.
     *
     * {@link OfflinePlayer#getName()} is nullable: it returns null when the UUID cannot be
     * resolved to a cached name, for example after the server's user cache evicts it. Callers
     * that put the name into a message pass the null straight through, which reads as a blank
     * where ACF substitutes it, or as the literal text "null" where Java concatenates it. The
     * UUID still identifies the player, so it is the fallback.
     *
     * @param uuid the UUID of the player
     * @return the player's name, or the UUID as a string if the name cannot be resolved
     */
    public static String getPlayerName(UUID uuid) {
        final String name = Bukkit.getOfflinePlayer(uuid).getName();
        return name != null ? name : uuid.toString();
    }
}
