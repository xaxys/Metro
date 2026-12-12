package com.github.xaxys.metro.compat.reflect;

import java.util.Objects;
import java.util.Optional;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;

/**
 * {@link SelectionContext} backed by a live server. A plugin counts as installed when the plugin
 * manager knows it (loaded, enabled or not); hooks still check {@code isPluginEnabled} before use.
 */
public final class BukkitSelectionContext implements SelectionContext {

    private final ServerEnvironment environment;
    private final PluginManager pluginManager;

    public BukkitSelectionContext(ServerEnvironment environment, PluginManager pluginManager) {
        this.environment = Objects.requireNonNull(environment, "environment");
        this.pluginManager = Objects.requireNonNull(pluginManager, "pluginManager");
    }

    @Override
    public Optional<SemanticVersion> serverVersion() {
        return environment.minecraftVersion();
    }

    @Override
    public Optional<String> pluginVersion(String pluginName) {
        Plugin plugin = pluginManager.getPlugin(pluginName);
        if (plugin == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(plugin.getDescription().getVersion());
    }
}
