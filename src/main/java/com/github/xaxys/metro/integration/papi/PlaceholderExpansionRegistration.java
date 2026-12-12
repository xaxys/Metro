package com.github.xaxys.metro.integration.papi;

import org.bukkit.plugin.Plugin;

/**
 * Isolated PlaceholderAPI bridge loaded reflectively by {@link PlaceholderHook} only after
 * {@code PlaceholderAPI} is confirmed enabled.
 */
final class PlaceholderExpansionRegistration implements PlaceholderHook.Registration {

    private final MetroPlaceholderExpansion expansion;

    PlaceholderExpansionRegistration(Plugin plugin, MetroPlaceholderResolver resolver) {
        this.expansion = new MetroPlaceholderExpansion(plugin, resolver);
    }

    @Override
    public boolean register() {
        return expansion.register();
    }

    @Override
    public void unregister() {
        if (expansion.isRegistered()) {
            expansion.unregister();
        }
    }
}
