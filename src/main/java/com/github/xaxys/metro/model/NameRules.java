package com.github.xaxys.metro.model;

import java.util.Locale;

/**
 * Name validation rules (spec 2.1).
 * <ul>
 *     <li>Line name: 1..32 code points; letters (incl. CJK), digits, {@code _} and {@code -} only.
 *     In particular no whitespace, no {@code .} and no {@code *}, so a line name can never inject
 *     extra permission node segments or wildcards.</li>
 *     <li>Station name: trimmed, 1..32 code points, may contain spaces, no control characters
 *     and no legacy color character (U+00A7).</li>
 * </ul>
 * Line names are unique case-insensitively (permission nodes are case-insensitive); use
 * {@link #lineKey(String)} for lookups. Station names are unique within a line by exact match.
 */
public final class NameRules {

    public static final int MAX_NAME_LENGTH = 32;

    private static final int COLOR_CHAR = 0x00A7;

    private NameRules() {
    }

    /**
     * Returns the error of a line name, or null when it is valid.
     */
    public static ErrorCode checkLineName(String name) {
        if (name == null || name.isEmpty()) {
            return ErrorCode.LINE_NAME_EMPTY;
        }
        int length = name.codePointCount(0, name.length());
        if (length > MAX_NAME_LENGTH) {
            return ErrorCode.LINE_NAME_TOO_LONG;
        }
        int i = 0;
        while (i < name.length()) {
            int cp = name.codePointAt(i);
            if (!isLineNameChar(cp)) {
                return ErrorCode.LINE_NAME_INVALID_CHAR;
            }
            i += Character.charCount(cp);
        }
        return null;
    }

    private static boolean isLineNameChar(int cp) {
        if (cp == '_' || cp == '-') {
            return true;
        }
        return Character.isLetterOrDigit(cp);
    }

    /**
     * Throws {@link MetroException} if the line name is invalid, otherwise returns it unchanged.
     */
    public static String requireLineName(String name) {
        ErrorCode error = checkLineName(name);
        if (error != null) {
            throw new MetroException(error, name);
        }
        return name;
    }

    /**
     * Case-insensitive lookup key of a line name.
     */
    public static String lineKey(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    /**
     * Normalized form of a station name (trimmed). Null stays null.
     */
    public static String normalizeStationName(String name) {
        return name == null ? null : name.trim();
    }

    /**
     * Returns the error of a station name (after trimming), or null when it is valid.
     */
    public static ErrorCode checkStationName(String name) {
        String trimmed = normalizeStationName(name);
        if (trimmed == null || trimmed.isEmpty()) {
            return ErrorCode.STATION_NAME_EMPTY;
        }
        int length = trimmed.codePointCount(0, trimmed.length());
        if (length > MAX_NAME_LENGTH) {
            return ErrorCode.STATION_NAME_TOO_LONG;
        }
        int i = 0;
        while (i < trimmed.length()) {
            int cp = trimmed.codePointAt(i);
            if (Character.isISOControl(cp) || cp == COLOR_CHAR || Character.getType(cp) == Character.FORMAT) {
                return ErrorCode.STATION_NAME_INVALID_CHAR;
            }
            i += Character.charCount(cp);
        }
        return null;
    }

    /**
     * Throws {@link MetroException} if the station name is invalid, otherwise returns the trimmed name.
     */
    public static String requireStationName(String name) {
        ErrorCode error = checkStationName(name);
        if (error != null) {
            throw new MetroException(error, name);
        }
        return normalizeStationName(name);
    }
}
