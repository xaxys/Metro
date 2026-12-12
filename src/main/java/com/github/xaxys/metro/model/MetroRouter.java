package com.github.xaxys.metro.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable rail-switching router belonging to a {@link MetroLine} (spec 2.1, 2.3, 2.4).
 * <p>
 * {@code tagNumber} is 1-based ({@code R1}, {@code R2}, ...). Always holds exactly
 * {@value #RULE_COUNT} {@link RouterRule} rows (an unused row is {@link RouterRule#empty()}).
 * Geometry: sign is placed at {@code targetRailPos + (0, -2, 0) + facing}, facing incoming carts.
 */
public final class MetroRouter {

    public static final int RULE_COUNT = 2;

    private final UUID id;
    private final UUID lineId;
    private final int tagNumber;
    private final BlockPos signPos;
    private final Direction facing;
    private final List<RouterRule> rules;

    public MetroRouter(
            UUID id,
            UUID lineId,
            int tagNumber,
            BlockPos signPos,
            Direction facing,
            List<RouterRule> rules) {
        this.id = Objects.requireNonNull(id, "id");
        this.lineId = Objects.requireNonNull(lineId, "lineId");
        this.signPos = Objects.requireNonNull(signPos, "signPos");
        Objects.requireNonNull(facing, "facing");
        Objects.requireNonNull(rules, "rules");
        if (tagNumber < 1) {
            throw new MetroException(ErrorCode.ROUTER_TAG_INVALID, tagNumber);
        }
        if (!facing.isCardinal()) {
            throw new MetroException(ErrorCode.ROUTER_FACING_INVALID, facing);
        }
        if (rules.size() != RULE_COUNT) {
            throw new MetroException(ErrorCode.ROUTER_RULE_COUNT, rules.size(), RULE_COUNT);
        }
        List<RouterRule> copy = new ArrayList<RouterRule>(RULE_COUNT);
        for (RouterRule rule : rules) {
            copy.add(Objects.requireNonNull(rule, "rule"));
        }
        this.tagNumber = tagNumber;
        this.facing = facing;
        this.rules = Collections.unmodifiableList(copy);
    }

    public MetroRouter(
            UUID id,
            UUID lineId,
            int tagNumber,
            BlockPos signPos,
            Direction facing,
            RouterRule firstRule,
            RouterRule secondRule) {
        this(id, lineId, tagNumber, signPos, facing, Arrays.asList(firstRule, secondRule));
    }

    public UUID id() {
        return id;
    }

    public UUID lineId() {
        return lineId;
    }

    public int tagNumber() {
        return tagNumber;
    }

    /**
     * Display tag such as {@code R1}, {@code R2}.
     */
    public String tag() {
        return formatTag(tagNumber);
    }

    public static String formatTag(int tagNumber) {
        return String.format(Locale.ROOT, "R%d", tagNumber);
    }

    /**
     * Parses a router tag such as {@code R1} or {@code r2}; returns {@code -1} if invalid.
     */
    public static int parseTagNumber(String raw) {
        if (raw == null) {
            return -1;
        }
        String s = raw.trim();
        if (s.length() < 2) {
            return -1;
        }
        char prefix = s.charAt(0);
        if (prefix != 'R' && prefix != 'r') {
            return -1;
        }
        for (int i = 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return -1;
            }
        }
        try {
            int n = Integer.parseInt(s.substring(1));
            return n >= 1 ? n : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public BlockPos signPos() {
        return signPos;
    }

    /**
     * Cardinal direction the router sign faces (towards incoming carts).
     */
    public Direction facing() {
        return facing;
    }

    /**
     * Computes the rail block controlled by this router sign:
     * {@code signPos + (0, +2, 0) + facing.opposite()}.
     */
    public BlockPos targetRailPos() {
        return signPos.up(2).relative(facing.opposite());
    }

    /**
     * Inverse geometry: given a switch rail block and the cardinal side an incoming cart approaches from,
     * returns the expected router sign position {@code railPos + (0, -2, 0) + incomingFacing}.
     */
    public static BlockPos signPosForRail(BlockPos railPos, Direction incomingFacing) {
        Objects.requireNonNull(railPos, "railPos");
        Objects.requireNonNull(incomingFacing, "incomingFacing");
        Direction flat = incomingFacing.flat();
        if (!flat.isCardinal()) {
            throw new MetroException(ErrorCode.ROUTER_FACING_INVALID, incomingFacing);
        }
        return railPos.down(2).relative(flat);
    }

    /**
     * Unmodifiable list of exactly {@value #RULE_COUNT} rules.
     */
    public List<RouterRule> rules() {
        return rules;
    }

    public RouterRule rule(int row) {
        return rules.get(row);
    }

    /**
     * Evaluates rows in order; returns the {@link Direction} of the first matching rule, or {@code null}.
     */
    public Direction matchDirection(int destinationIndex) {
        for (RouterRule rule : rules) {
            if (rule.matches(destinationIndex)) {
                return rule.direction();
            }
        }
        return null;
    }

    /**
     * Returns a router with all rule rows shifted for a station inserted at {@code insertIndex},
     * or {@code this} if no row changed.
     */
    public MetroRouter shiftOnInsert(int insertIndex) {
        RouterRule r0 = rules.get(0).shiftOnInsert(insertIndex);
        RouterRule r1 = rules.get(1).shiftOnInsert(insertIndex);
        if (r0.equals(rules.get(0)) && r1.equals(rules.get(1))) {
            return this;
        }
        return new MetroRouter(id, lineId, tagNumber, signPos, facing, r0, r1);
    }

    /**
     * Returns a router with all rule rows shifted for a station deleted at {@code deleteIndex},
     * or {@code this} if no row changed.
     */
    public MetroRouter shiftOnDelete(int deleteIndex) {
        RouterRule r0 = rules.get(0).shiftOnDelete(deleteIndex);
        RouterRule r1 = rules.get(1).shiftOnDelete(deleteIndex);
        if (r0.equals(rules.get(0)) && r1.equals(rules.get(1))) {
            return this;
        }
        return new MetroRouter(id, lineId, tagNumber, signPos, facing, r0, r1);
    }

    public MetroRouter withTagNumber(int newTagNumber) {
        if (newTagNumber == tagNumber) {
            return this;
        }
        return new MetroRouter(id, lineId, newTagNumber, signPos, facing, rules);
    }

    public MetroRouter withFacing(Direction newFacing) {
        if (facing == newFacing) {
            return this;
        }
        return new MetroRouter(id, lineId, tagNumber, signPos, newFacing, rules);
    }

    public MetroRouter withRules(List<RouterRule> newRules) {
        if (rules.equals(newRules)) {
            return this;
        }
        return new MetroRouter(id, lineId, tagNumber, signPos, facing, newRules);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof MetroRouter)) {
            return false;
        }
        MetroRouter other = (MetroRouter) o;
        return id.equals(other.id)
                && lineId.equals(other.lineId)
                && tagNumber == other.tagNumber
                && signPos.equals(other.signPos)
                && facing == other.facing
                && rules.equals(other.rules);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, lineId, tagNumber, signPos, facing, rules);
    }

    @Override
    public String toString() {
        return String.format(
                "MetroRouter{id=%s, line=%s, tag=%s, signPos=%s, facing=%s, rules=%s}",
                id, lineId, tag(), signPos, facing, rules);
    }
}
