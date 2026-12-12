package com.github.xaxys.metro.compat.reflect;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * What a {@link VersionedDispatcher} needs to know about the server when it selects a binding.
 */
public interface SelectionContext {

    /** @return the Minecraft version, empty when unknown */
    Optional<SemanticVersion> serverVersion();

    /**
     * Returns the raw version string of an installed plugin as declared in its {@code plugin.yml}
     * ({@code PluginDescriptionFile#getVersion()}).
     *
     * @param pluginName plugin name, case-sensitive as in {@code plugin.yml}
     * @return the raw version, empty when the plugin is not installed
     */
    Optional<String> pluginVersion(String pluginName);

    /**
     * Creates a fixed context, mainly for tests.
     *
     * @param serverVersion Minecraft version, may be null
     * @param pluginVersions plugin name to raw version
     * @return the context
     */
    static SelectionContext of(SemanticVersion serverVersion, Map<String, String> pluginVersions) {
        final Map<String, String> plugins = Collections.unmodifiableMap(new HashMap<>(pluginVersions));
        return new SelectionContext() {
            @Override
            public Optional<SemanticVersion> serverVersion() {
                return Optional.ofNullable(serverVersion);
            }

            @Override
            public Optional<String> pluginVersion(String pluginName) {
                return Optional.ofNullable(plugins.get(pluginName));
            }
        };
    }
}
