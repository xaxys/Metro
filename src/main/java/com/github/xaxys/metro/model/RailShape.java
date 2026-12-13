package com.github.xaxys.metro.model;

import java.util.Locale;

/**
 * Version-independent representation of the 10 vanilla Minecraft rail shapes, decoupling domain and
 * runtime logic from {@code org.bukkit.block.data.Rail.Shape} (which does not exist prior to MC
 * 1.13).
 *
 * <p>Legacy data values match vanilla {@code BlockRailBase.EnumRailDirection} metadata ({@code 0..9}).</p>
 */
public enum RailShape {
    NORTH_SOUTH(0),
    EAST_WEST(1),
    ASCENDING_EAST(2),
    ASCENDING_WEST(3),
    ASCENDING_NORTH(4),
    ASCENDING_SOUTH(5),
    SOUTH_EAST(6),
    SOUTH_WEST(7),
    NORTH_WEST(8),
    NORTH_EAST(9);

    private static final RailShape[] BY_LEGACY_DATA = {
        NORTH_SOUTH,
        EAST_WEST,
        ASCENDING_EAST,
        ASCENDING_WEST,
        ASCENDING_NORTH,
        ASCENDING_SOUTH,
        SOUTH_EAST,
        SOUTH_WEST,
        NORTH_WEST,
        NORTH_EAST
    };

    private final int legacyData;

    RailShape(int legacyData) {
        this.legacyData = legacyData;
    }

    /** Returns the vanilla pre-1.13 block metadata value ({@code 0..9}) for this shape. */
    public int legacyData() {
        return legacyData;
    }

    /** Returns {@code true} for the 4 curved shapes ({@code SOUTH_EAST..NORTH_EAST}, data {@code 6..9}). */
    public boolean isCurved() {
        return legacyData >= 6;
    }

    /** Returns {@code true} for the 4 sloped shapes ({@code ASCENDING_*}, data {@code 2..5}). */
    public boolean isSloped() {
        return legacyData >= 2 && legacyData <= 5;
    }

    /** Resolves a pre-1.13 rail metadata code ({@code 0..9}), or {@code null} if out of range. */
    public static RailShape fromLegacyData(int data) {
        if (data < 0 || data >= BY_LEGACY_DATA.length) {
            return null;
        }
        return BY_LEGACY_DATA[data];
    }

    /** Resolves a shape by exact enum name (case-insensitive), or {@code null} if unknown. */
    public static RailShape fromName(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        switch (name.toUpperCase(Locale.ROOT)) {
            case "NORTH_SOUTH":
                return NORTH_SOUTH;
            case "EAST_WEST":
                return EAST_WEST;
            case "ASCENDING_EAST":
                return ASCENDING_EAST;
            case "ASCENDING_WEST":
                return ASCENDING_WEST;
            case "ASCENDING_NORTH":
                return ASCENDING_NORTH;
            case "ASCENDING_SOUTH":
                return ASCENDING_SOUTH;
            case "SOUTH_EAST":
                return SOUTH_EAST;
            case "SOUTH_WEST":
                return SOUTH_WEST;
            case "NORTH_WEST":
                return NORTH_WEST;
            case "NORTH_EAST":
                return NORTH_EAST;
            default:
                return null;
        }
    }
}
