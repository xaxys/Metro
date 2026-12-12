package com.github.xaxys.metro.model;

import java.util.Locale;

import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Rail;
import org.bukkit.util.Vector;

/**
 * Movement / facing direction used by platforms, routers and carts.
 * <p>
 * Pure enum: the delta of each constant is stored as primitives. Conversions to Bukkit
 * types always return constants or FRESH objects (never shared mutable vectors), and
 * conversions from Bukkit types are name-based so they survive Bukkit enum reshuffles.
 * Unknown input maps to {@code null}; there is no NONE constant.
 */
public enum Direction {
    NORTH("N", 0, 0, -1),
    SOUTH("S", 0, 0, 1),
    EAST("E", 1, 0, 0),
    WEST("W", -1, 0, 0),
    NORTH_EAST("NE", 1, 0, -1),
    NORTH_WEST("NW", -1, 0, -1),
    SOUTH_EAST("SE", 1, 0, 1),
    SOUTH_WEST("SW", -1, 0, 1),
    ASCENDING_NORTH("AN", 0, 1, -1),
    ASCENDING_SOUTH("AS", 0, 1, 1),
    ASCENDING_EAST("AE", 1, 1, 0),
    ASCENDING_WEST("AW", -1, 1, 0),
    DESCENDING_NORTH("DN", 0, -1, -1),
    DESCENDING_SOUTH("DS", 0, -1, 1),
    DESCENDING_EAST("DE", 1, -1, 0),
    DESCENDING_WEST("DW", -1, -1, 0);

    private static final double ZERO_THRESHOLD = 0.0001;

    private final String shortName;
    private final int dx;
    private final int dy;
    private final int dz;

    Direction(String shortName, int dx, int dy, int dz) {
        this.shortName = shortName;
        this.dx = dx;
        this.dy = dy;
        this.dz = dz;
    }

    /**
     * Short code as written on signs and in router rules, e.g. {@code N}, {@code NE}, {@code AE}.
     */
    public String shortName() {
        return shortName;
    }

    public int dx() {
        return dx;
    }

    public int dy() {
        return dy;
    }

    public int dz() {
        return dz;
    }

    public boolean isCardinal() {
        return dy == 0 && (dx == 0 || dz == 0);
    }

    public boolean isDiagonal() {
        return dy == 0 && dx != 0 && dz != 0;
    }

    public boolean isAscending() {
        return dy > 0;
    }

    public boolean isDescending() {
        return dy < 0;
    }

    public boolean isSloped() {
        return dy != 0;
    }

    /**
     * Horizontal cardinal part of a cardinal or sloped direction; diagonals return themselves.
     */
    public Direction flat() {
        return fromDelta(dx, 0, dz);
    }

    /**
     * East/west component, or null when there is none.
     */
    public Direction xComponent() {
        if (dx == 0) {
            return null;
        }
        return dx > 0 ? EAST : WEST;
    }

    /**
     * North/south component, or null when there is none.
     */
    public Direction zComponent() {
        if (dz == 0) {
            return null;
        }
        return dz > 0 ? SOUTH : NORTH;
    }

    /**
     * Reverse direction. Ascending east reverses to descending west (travelling back down the slope).
     */
    public Direction opposite() {
        return fromDelta(-dx, -dy, -dz);
    }

    /**
     * Rotates a horizontal direction 90 degrees clockwise seen from above (N -&gt; E -&gt; S -&gt; W).
     * Sloped directions are rotated on their flat part.
     */
    public Direction rotateClockwise() {
        Direction f = flat();
        return fromDelta(-f.dz, 0, f.dx);
    }

    public Direction rotateCounterClockwise() {
        Direction f = flat();
        return fromDelta(f.dz, 0, -f.dx);
    }

    /**
     * Direction whose delta is exactly (dx, dy, dz) with each component in -1..1, or null.
     */
    public static Direction fromDelta(int dx, int dy, int dz) {
        for (Direction d : values()) {
            if (d.dx == dx && d.dy == dy && d.dz == dz) {
                return d;
            }
        }
        return null;
    }

    /**
     * Parses only the 16 short codes ({@code N S E W NE NW SE SW AN AS AE AW DN DS DE DW}),
     * case-insensitive, without accepting whitespace or full enum names. Returns null if unknown.
     */
    public static Direction parseShort(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        String upper = text.toUpperCase(Locale.ROOT);
        for (Direction d : values()) {
            if (d.shortName.equals(upper)) {
                return d;
            }
        }
        return null;
    }

    /**
     * Parses a router rule / generic direction code, case-insensitive. Accepts the short codes
     * ({@code N S E W NE NW SE SW AN AS AE AW DN DS DE DW}) and the enum names. Returns null if unknown.
     */
    public static Direction parse(String text) {
        if (text == null) {
            return null;
        }
        String upper = text.trim().toUpperCase(Locale.ROOT);
        if (upper.isEmpty()) {
            return null;
        }
        for (Direction d : values()) {
            if (d.shortName.equals(upper) || d.name().equals(upper)) {
                return d;
            }
        }
        return null;
    }

    /**
     * Parses only {@code N S E W} (case-insensitive, short code only) as used on the platform sign.
     * Returns null otherwise.
     */
    public static Direction parseCardinalShort(String text) {
        Direction d = parseShort(text);
        if (d == null || !d.isCardinal()) {
            return null;
        }
        return d;
    }

    /**
     * Parses cardinal directions ({@code N S E W} or {@code NORTH SOUTH EAST WEST}, case-insensitive).
     * Returns null otherwise.
     */
    public static Direction parseCardinal(String text) {
        Direction d = parse(text);
        if (d == null || !d.isCardinal()) {
            return null;
        }
        return d;
    }

    /**
     * Fresh unit-step vector of this direction (a new object on every call).
     */
    public Vector toVector() {
        return new Vector(dx, dy, dz);
    }

    /**
     * Direction of the sign pattern of a vector (each component compared with a small threshold).
     * Returns null for the zero vector or any non-finite vector.
     */
    public static Direction fromVector(Vector vector) {
        if (vector == null) {
            return null;
        }
        double x = vector.getX();
        double y = vector.getY();
        double z = vector.getZ();
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return null;
        }
        return fromDelta(signum(x), signum(y), signum(z));
    }

    /**
     * Direction of the horizontal part of a vector, ignoring Y. Returns null for a vertical/zero/non-finite vector.
     */
    public static Direction fromHorizontalVector(Vector vector) {
        if (vector == null) {
            return null;
        }
        double x = vector.getX();
        double z = vector.getZ();
        if (!Double.isFinite(x) || !Double.isFinite(z)) {
            return null;
        }
        return fromDelta(signum(x), 0, signum(z));
    }

    private static int signum(double value) {
        if (Math.abs(value) < ZERO_THRESHOLD) {
            return 0;
        }
        return value > 0 ? 1 : -1;
    }

    /**
     * Horizontal block face; sloped directions map to their flat face.
     */
    public BlockFace toBlockFace() {
        switch (flat()) {
            case NORTH:
                return BlockFace.NORTH;
            case SOUTH:
                return BlockFace.SOUTH;
            case EAST:
                return BlockFace.EAST;
            case WEST:
                return BlockFace.WEST;
            case NORTH_EAST:
                return BlockFace.NORTH_EAST;
            case NORTH_WEST:
                return BlockFace.NORTH_WEST;
            case SOUTH_EAST:
                return BlockFace.SOUTH_EAST;
            case SOUTH_WEST:
                return BlockFace.SOUTH_WEST;
            default:
                throw new IllegalStateException(name());
        }
    }

    /**
     * Horizontal direction of a block face (N, S, E, W, NE, NW, SE, SW), null for any other face.
     */
    public static Direction fromBlockFace(BlockFace face) {
        if (face == null) {
            return null;
        }
        return fromFaceName(face.name());
    }

    static Direction fromFaceName(String name) {
        switch (name) {
            case "NORTH":
                return NORTH;
            case "SOUTH":
                return SOUTH;
            case "EAST":
                return EAST;
            case "WEST":
                return WEST;
            case "NORTH_EAST":
                return NORTH_EAST;
            case "NORTH_WEST":
                return NORTH_WEST;
            case "SOUTH_EAST":
                return SOUTH_EAST;
            case "SOUTH_WEST":
                return SOUTH_WEST;
            default:
                return null;
        }
    }

    /**
     * Rail shape that lets a cart travel in this direction. Descending directions map to the
     * ascending shape of the opposite side (a cart descending east runs on an ASCENDING_WEST rail).
     * Diagonals map to the curve shape of the same name.
     */
    public Rail.Shape toRailShape() {
        switch (this) {
            case NORTH:
            case SOUTH:
                return Rail.Shape.NORTH_SOUTH;
            case EAST:
            case WEST:
                return Rail.Shape.EAST_WEST;
            case NORTH_EAST:
                return Rail.Shape.NORTH_EAST;
            case NORTH_WEST:
                return Rail.Shape.NORTH_WEST;
            case SOUTH_EAST:
                return Rail.Shape.SOUTH_EAST;
            case SOUTH_WEST:
                return Rail.Shape.SOUTH_WEST;
            case ASCENDING_NORTH:
            case DESCENDING_SOUTH:
                return Rail.Shape.ASCENDING_NORTH;
            case ASCENDING_SOUTH:
            case DESCENDING_NORTH:
                return Rail.Shape.ASCENDING_SOUTH;
            case ASCENDING_EAST:
            case DESCENDING_WEST:
                return Rail.Shape.ASCENDING_EAST;
            case ASCENDING_WEST:
            case DESCENDING_EAST:
                return Rail.Shape.ASCENDING_WEST;
            default:
                throw new IllegalStateException(name());
        }
    }

    /**
     * Canonical direction of a rail shape: straight shapes map to SOUTH / EAST (the axis is what
     * matters), slopes to the ASCENDING_* constant, curves to the diagonal of the same name.
     * Returns null for an unknown shape.
     */
    public static Direction fromRailShape(Rail.Shape shape) {
        if (shape == null) {
            return null;
        }
        return fromRailShapeName(shape.name());
    }

    static Direction fromRailShapeName(String name) {
        switch (name) {
            case "NORTH_SOUTH":
                return SOUTH;
            case "EAST_WEST":
                return EAST;
            case "ASCENDING_NORTH":
                return ASCENDING_NORTH;
            case "ASCENDING_SOUTH":
                return ASCENDING_SOUTH;
            case "ASCENDING_EAST":
                return ASCENDING_EAST;
            case "ASCENDING_WEST":
                return ASCENDING_WEST;
            case "NORTH_EAST":
                return NORTH_EAST;
            case "NORTH_WEST":
                return NORTH_WEST;
            case "SOUTH_EAST":
                return SOUTH_EAST;
            case "SOUTH_WEST":
                return SOUTH_WEST;
            default:
                return null;
        }
    }
}
