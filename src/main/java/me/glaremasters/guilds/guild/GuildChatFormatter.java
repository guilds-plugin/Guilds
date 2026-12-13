package me.glaremasters.guilds.guild;

import me.glaremasters.guilds.utils.StringUtils;

import java.util.function.UnaryOperator;

/**
 * Formats a guild chat line without depending on Bukkit or PlaceholderAPI.
 */
final class GuildChatFormatter {

    private GuildChatFormatter() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated");
    }

    static String format(
            final String format,
            final String role,
            final String player,
            final String displayName,
            final String guild,
            final String content,
            final UnaryOperator<String> placeholderExpansion) {
        String original = StringUtils.color(format
                .replace("{role}", role)
                .replace("{player}", player)
                .replace("{display-name}", displayName)
                .replace("{message}", content)
                .replace("{guild}", guild));

        if (placeholderExpansion != null) {
            original = placeholderExpansion.apply(original);
        }
        return original;
    }
}
