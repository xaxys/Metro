package com.github.xaxys.metro.compat;

import com.github.xaxys.metro.compat.reflect.SemanticVersion;
import com.github.xaxys.metro.compat.reflect.ServerEnvironment;
import com.github.xaxys.metro.compat.reflect.VersionedDispatcher;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Structured machine-readable diagnostic snapshot (ordered key/value pairs, no user-facing prose)
 * intended for {@code /metro debug compat} and log diagnostics.
 */
public final class CompatReport {

    public static final String UNKNOWN = "unknown";

    private final Map<String, String> entries;

    private CompatReport(Map<String, String> entries) {
        this.entries = Collections.unmodifiableMap(new LinkedHashMap<>(entries));
    }

    public static Builder builder() {
        return new Builder();
    }

    /** @return unmodifiable insertion-ordered key/value entries */
    public Map<String, String> entries() {
        return entries;
    }

    /**
     * Looks up a single report value.
     *
     * @param key entry key
     * @return value or empty
     */
    public Optional<String> get(String key) {
        return Optional.ofNullable(entries.get(key));
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    public int size() {
        return entries.size();
    }

    /** Fluent builder for {@link CompatReport}. */
    public static final class Builder {

        private final Map<String, String> entries = new LinkedHashMap<>();

        private Builder() {
        }

        public Builder put(String key, String value) {
            Objects.requireNonNull(key, "key");
            entries.put(key, value == null ? "" : value);
            return this;
        }

        public Builder put(String key, int value) {
            return put(key, Integer.toString(value));
        }

        public Builder put(String key, boolean value) {
            return put(key, Boolean.toString(value));
        }

        /** Records core server environment fields. */
        public Builder environment(ServerEnvironment environment) {
            Objects.requireNonNull(environment, "environment");
            put("server.flavour", environment.flavour());
            put("server.minecraft", environment.minecraftVersion()
                    .map(SemanticVersion::toString)
                    .orElse(UNKNOWN));
            put("server.bukkit", environment.bukkitVersion());
            put("server.java", environment.javaVersion());
            put("server.paper", environment.isPaper());
            put("server.purpur", environment.isPurpur());
            put("server.folia", environment.isFolia());
            return this;
        }

        /** Records the active binding status of a {@link VersionedDispatcher}. */
        public Builder dispatcher(VersionedDispatcher<?> dispatcher) {
            Objects.requireNonNull(dispatcher, "dispatcher");
            put(String.format("binding.%1$s", dispatcher.name()), dispatcher.bindingStatus());
            return this;
        }

        /** Records several {@link VersionedDispatcher}s. */
        public Builder dispatchers(Collection<? extends VersionedDispatcher<?>> dispatchers) {
            if (dispatchers != null) {
                for (VersionedDispatcher<?> dispatcher : dispatchers) {
                    if (dispatcher != null) {
                        dispatcher(dispatcher);
                    }
                }
            }
            return this;
        }

        /** Records sign adapter capability flags. */
        public Builder signAccess(SignAccess signAccess) {
            Objects.requireNonNull(signAccess, "signAccess");
            put("sign.waxing", signAccess.supportsWaxing());
            return this;
        }

        /** Records sign material counts detected at startup. */
        public Builder blockCompat(BlockCompat blocks) {
            Objects.requireNonNull(blocks, "blocks");
            put("sign.materials.total", blocks.allSignMaterials().size());
            put("sign.materials.wall", blocks.wallSignMaterials().size());
            put("sign.materials.hanging", blocks.hangingSignMaterials().size());
            put("sign.materials.standing", blocks.standingSignMaterials().size());
            return this;
        }

        public CompatReport build() {
            return new CompatReport(entries);
        }
    }
}
