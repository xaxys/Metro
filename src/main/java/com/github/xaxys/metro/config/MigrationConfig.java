package com.github.xaxys.metro.config;

/**
 * Immutable legacy migration settings from {@code config.yml}.
 */
public final class MigrationConfig {

    public static final boolean DEFAULT_ENABLED = true;
    public static final boolean DEFAULT_ADOPT_LEGACY_ROUTERS = false;

    private final boolean enabled;
    private final boolean adoptLegacyRouters;

    public MigrationConfig(boolean enabled, boolean adoptLegacyRouters) {
        this.enabled = enabled;
        this.adoptLegacyRouters = adoptLegacyRouters;
    }

    public static MigrationConfig defaults() {
        return new MigrationConfig(DEFAULT_ENABLED, DEFAULT_ADOPT_LEGACY_ROUTERS);
    }

    /** Whether to migrate legacy {@code db.bin} automatically when storage is empty. */
    public boolean enabled() {
        return enabled;
    }

    /** Whether to lazily adopt legacy v1.4.x plain-world router signs when encountered. */
    public boolean adoptLegacyRouters() {
        return adoptLegacyRouters;
    }
}
