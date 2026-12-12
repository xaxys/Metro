package com.github.xaxys.metro.config;

import java.util.Objects;

/**
 * Immutable locale settings from {@code config.yml}.
 */
public final class LocaleConfig {

    public static final String DEFAULT_LOCALE = "en_us";
    public static final boolean DEFAULT_USE_CLIENT_LOCALE = true;

    private final String defaultLocale;
    private final boolean useClientLocale;

    public LocaleConfig(String defaultLocale, boolean useClientLocale) {
        this.defaultLocale = Objects.requireNonNull(defaultLocale, "defaultLocale");
        this.useClientLocale = useClientLocale;
    }

    public static LocaleConfig defaults() {
        return new LocaleConfig(DEFAULT_LOCALE, DEFAULT_USE_CLIENT_LOCALE);
    }

    /** Normalized default locale code (for example {@code en_us} or {@code zh_cn}). */
    public String defaultLocale() {
        return defaultLocale;
    }

    /** Whether to detect each player's client locale via {@code Player#getLocale()}. */
    public boolean useClientLocale() {
        return useClientLocale;
    }
}
