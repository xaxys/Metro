package com.github.xaxys.metro.model;

import java.util.Locale;

/**
 * Operating mode of a line, see spec 2.2.
 */
public enum LineMode {
    NORMAL,
    LOOP,
    ONEWAY;

    /**
     * Lower-case key used in commands, storage and message keys ({@code normal}, {@code loop}, {@code oneway}).
     */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * Parses a mode key case-insensitively; returns null if unknown.
     */
    public static LineMode parse(String text) {
        if (text == null) {
            return null;
        }
        String upper = text.trim().toUpperCase(Locale.ROOT);
        for (LineMode mode : values()) {
            if (mode.name().equals(upper)) {
                return mode;
            }
        }
        return null;
    }
}
