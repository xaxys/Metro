package com.github.xaxys.metro.config;

import java.util.Objects;

/**
 * Immutable snapshot of the {@code gui.*} section in {@code config.yml}.
 */
public final class GuiConfig {

    public static final boolean DEFAULT_ENABLED = true;
    public static final Mode DEFAULT_MODE = Mode.AUTO;

    /** Rendering mode for the {@code /metro} interactive management panel. */
    public enum Mode {
        /** Prefers Paper Dialog (1.21.7+), then Spigot Dialog (1.21.6+), else Chest GUI. */
        AUTO,
        /** Always uses the universal Chest GUI (1.11.2 - 26.x). */
        CHEST,
        /** Prefers native Dialogs when supported, automatically falling back to Chest GUI. */
        DIALOG
    }

    private final boolean enabled;
    private final Mode mode;

    public GuiConfig(boolean enabled, Mode mode) {
        this.enabled = enabled;
        this.mode = Objects.requireNonNull(mode, "mode");
    }

    public static GuiConfig defaults() {
        return new GuiConfig(DEFAULT_ENABLED, DEFAULT_MODE);
    }

    public boolean enabled() {
        return enabled;
    }

    public Mode mode() {
        return mode;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof GuiConfig)) {
            return false;
        }
        GuiConfig other = (GuiConfig) o;
        return enabled == other.enabled && mode == other.mode;
    }

    @Override
    public int hashCode() {
        return Objects.hash(Boolean.valueOf(enabled), mode);
    }

    @Override
    public String toString() {
        return "GuiConfig{enabled=" + enabled + ", mode=" + mode + "}";
    }
}
