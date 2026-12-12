package com.github.xaxys.metro.config;

/**
 * Immutable sign behaviour settings from {@code config.yml}.
 * Sign text and title templates live in {@code messages/<locale>.yml} under {@code sign.*}.
 */
public final class SignConfig {

    public static final boolean DEFAULT_ALLOW_HANGING_SIGNS = true;
    public static final boolean DEFAULT_WAX_SIGNS = true;

    private final boolean allowHangingSigns;
    private final boolean waxSigns;

    public SignConfig(boolean allowHangingSigns, boolean waxSigns) {
        this.allowHangingSigns = allowHangingSigns;
        this.waxSigns = waxSigns;
    }

    public static SignConfig defaults() {
        return new SignConfig(DEFAULT_ALLOW_HANGING_SIGNS, DEFAULT_WAX_SIGNS);
    }

    /** Whether hanging signs may be used as Metro signs on Minecraft 1.20+. */
    public boolean allowHangingSigns() {
        return allowHangingSigns;
    }

    /** Whether to wax managed signs on Minecraft 1.20+ to protect against accidental edits. */
    public boolean waxSigns() {
        return waxSigns;
    }
}
