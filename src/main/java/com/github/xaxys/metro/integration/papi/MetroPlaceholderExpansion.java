package com.github.xaxys.metro.integration.papi;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.github.xaxys.metro.state.RegistrySnapshot;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;

/**
 * PlaceholderAPI expansion for Metro ({@code %metro_*%}).
 * <p>
 * Loaded only after {@code PlaceholderAPI} is confirmed enabled via {@link PlaceholderHook}.
 * Every placeholder evaluation reads exclusively from {@link RegistrySnapshot} via
 * {@link MetroPlaceholderResolver} and is 100% safe to invoke on async threads.
 */
public final class MetroPlaceholderExpansion extends PlaceholderExpansion {

    public static final String IDENTIFIER = "metro";

    private static final String DEFAULT_AUTHOR = "xaxys";
    private static final String DEFAULT_VERSION = "2.0.0";

    private final String author;
    private final String version;
    private final MetroPlaceholderResolver resolver;

    public MetroPlaceholderExpansion(Plugin plugin, RegistrySnapshot snapshot) {
        this(plugin, new MetroPlaceholderResolver(snapshot));
    }

    public MetroPlaceholderExpansion(Plugin plugin, MetroPlaceholderResolver resolver) {
        Objects.requireNonNull(plugin, "plugin");
        this.resolver = Objects.requireNonNull(resolver, "resolver");
        PluginDescriptionFile description = plugin.getDescription();
        this.author = extractAuthors(description);
        this.version = extractVersion(description);
    }

    @Override
    public String getIdentifier() {
        return IDENTIFIER;
    }

    @Override
    public String getAuthor() {
        return author;
    }

    @Override
    public String getVersion() {
        return version;
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public boolean canRegister() {
        return true;
    }

    @Override
    public List<String> getPlaceholders() {
        return MetroPlaceholderResolver.documentedPlaceholders();
    }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        UUID playerId = player == null ? null : player.getUniqueId();
        return resolver.resolve(playerId, params);
    }

    private static String extractAuthors(PluginDescriptionFile description) {
        if (description == null) {
            return DEFAULT_AUTHOR;
        }
        List<String> authors = description.getAuthors();
        if (authors == null || authors.isEmpty()) {
            return DEFAULT_AUTHOR;
        }
        return String.join(", ", authors);
    }

    private static String extractVersion(PluginDescriptionFile description) {
        if (description == null) {
            return DEFAULT_VERSION;
        }
        String raw = description.getVersion();
        return (raw == null || raw.isEmpty()) ? DEFAULT_VERSION : raw;
    }
}
