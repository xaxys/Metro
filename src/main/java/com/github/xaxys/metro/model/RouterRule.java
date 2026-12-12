package com.github.xaxys.metro.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Single row of a {@link MetroRouter} sign (spec 2.4).
 * <p>
 * Three mutually exclusive forms:
 * <ul>
 *     <li>Empty ({@link #isEmpty()}): no rule, never matches.</li>
 *     <li>Match-all ({@link #isMatchAll()}): matches any non-negative station index; rendered as {@code [*]<dir>}.</li>
 *     <li>Targeted: non-empty list of {@link RuleTarget}s (open range allowed only as the last item).</li>
 * </ul>
 * Deleting stations whose targets all vanish turns a targeted rule into {@link #empty()}, never match-all.
 */
public final class RouterRule {

    public static final String MATCH_ALL_TOKEN = "[*]";

    private static final RouterRule EMPTY = new RouterRule(null, false, Collections.<RuleTarget>emptyList());

    private final Direction direction;
    private final boolean matchAll;
    private final List<RuleTarget> targets;

    private RouterRule(Direction direction, boolean matchAll, List<RuleTarget> targets) {
        this.direction = direction;
        this.matchAll = matchAll;
        this.targets = targets;
    }

    public static RouterRule empty() {
        return EMPTY;
    }

    public static RouterRule matchAll(Direction direction) {
        Objects.requireNonNull(direction, "direction");
        return new RouterRule(direction, true, Collections.<RuleTarget>emptyList());
    }

    public static RouterRule of(Direction direction, List<RuleTarget> targets) {
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(targets, "targets");
        if (targets.isEmpty()) {
            return EMPTY;
        }
        List<RuleTarget> copy = new ArrayList<RuleTarget>(targets.size());
        for (int i = 0; i < targets.size(); i++) {
            RuleTarget target = Objects.requireNonNull(targets.get(i), "target");
            if (target.isOpenRange() && i != targets.size() - 1) {
                throw new MetroException(ErrorCode.RULE_OPEN_RANGE_NOT_LAST, target.format());
            }
            copy.add(target);
        }
        return new RouterRule(direction, false, Collections.unmodifiableList(copy));
    }

    /**
     * Parses a router rule row according to spec 2.4: {@code [targets]<dir>}, or empty/blank for no rule.
     * Also accepts rendered match-all form {@code [*]<dir>} so parsing round-trips {@link #format()}.
     *
     * @throws MetroException on any syntax error (carrying an {@link ErrorCode})
     */
    public static RouterRule parse(String raw) {
        if (raw == null) {
            return EMPTY;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return EMPTY;
        }
        int firstLetter = findFirstLetter(trimmed);
        if (firstLetter < 0) {
            throw new MetroException(ErrorCode.RULE_MISSING_DIRECTION, raw);
        }
        String targetPart = trimmed.substring(0, firstLetter);
        String dirPart = trimmed.substring(firstLetter);

        Direction direction = Direction.parseShort(dirPart);
        if (direction == null) {
            throw new MetroException(ErrorCode.RULE_INVALID_DIRECTION, dirPart);
        }

        if (targetPart.isEmpty() || MATCH_ALL_TOKEN.equals(targetPart)) {
            return matchAll(direction);
        }

        String[] items = targetPart.split(",", -1);
        List<RuleTarget> parsed = new ArrayList<RuleTarget>(items.length);
        for (int i = 0; i < items.length; i++) {
            RuleTarget target = parseTargetItem(items[i]);
            if (target.isOpenRange() && i != items.length - 1) {
                throw new MetroException(ErrorCode.RULE_OPEN_RANGE_NOT_LAST, items[i]);
            }
            parsed.add(target);
        }
        return new RouterRule(direction, false, Collections.unmodifiableList(parsed));
    }

    private static int findFirstLetter(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isLetter(text.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    private static RuleTarget parseTargetItem(String item) {
        if (item.isEmpty()) {
            throw new MetroException(ErrorCode.RULE_INVALID_TARGET, item);
        }
        int dash = item.indexOf('-');
        if (dash < 0) {
            int value = parseUnsignedInt(item, item);
            return RuleTarget.exact(value);
        }
        // Reject leading dash (-1) or multiple dashes (1-2-3, 1--)
        if (dash == 0 || item.indexOf('-', dash + 1) >= 0) {
            throw new MetroException(ErrorCode.RULE_INVALID_TARGET, item);
        }
        String left = item.substring(0, dash);
        String right = item.substring(dash + 1);
        int min = parseUnsignedInt(left, item);
        if (right.isEmpty()) {
            return RuleTarget.openRange(min);
        }
        int max = parseUnsignedInt(right, item);
        if (min >= max) {
            throw new MetroException(ErrorCode.RULE_INVALID_RANGE, min, max);
        }
        return RuleTarget.range(min, max);
    }

    private static int parseUnsignedInt(String digits, String wholeItem) {
        if (digits.isEmpty()) {
            throw new MetroException(ErrorCode.RULE_INVALID_TARGET, wholeItem);
        }
        for (int i = 0; i < digits.length(); i++) {
            char c = digits.charAt(i);
            if (c < '0' || c > '9') {
                throw new MetroException(ErrorCode.RULE_INVALID_TARGET, wholeItem);
            }
        }
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            throw new MetroException(ErrorCode.RULE_NUMBER_TOO_LARGE, wholeItem);
        }
    }

    public boolean isEmpty() {
        return direction == null;
    }

    public boolean isMatchAll() {
        return matchAll;
    }

    /**
     * Target direction, or {@code null} when {@link #isEmpty()}.
     */
    public Direction direction() {
        return direction;
    }

    /**
     * Unmodifiable list of explicit targets; empty when {@link #isEmpty()} or {@link #isMatchAll()}.
     */
    public List<RuleTarget> targets() {
        return targets;
    }

    public boolean matches(int stationIndex) {
        if (isEmpty() || stationIndex < 0) {
            return false;
        }
        if (matchAll) {
            return true;
        }
        for (RuleTarget target : targets) {
            if (target.matches(stationIndex)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Shifts all targets after inserting a new station at {@code insertIndex}.
     */
    public RouterRule shiftOnInsert(int insertIndex) {
        if (insertIndex < 0) {
            throw new MetroException(ErrorCode.STATION_INDEX_NEGATIVE, insertIndex);
        }
        if (isEmpty() || matchAll) {
            return this;
        }
        List<RuleTarget> next = new ArrayList<RuleTarget>(targets.size());
        boolean changed = false;
        for (RuleTarget target : targets) {
            RuleTarget shifted = target.shiftOnInsert(insertIndex);
            if (!shifted.equals(target)) {
                changed = true;
            }
            next.add(shifted);
        }
        if (!changed) {
            return this;
        }
        return new RouterRule(direction, false, Collections.unmodifiableList(next));
    }

    /**
     * Shifts all targets after deleting the station at {@code deleteIndex}.
     * If all targets vanish, returns {@link #empty()} (never match-all).
     */
    public RouterRule shiftOnDelete(int deleteIndex) {
        if (deleteIndex < 0) {
            throw new MetroException(ErrorCode.STATION_INDEX_NEGATIVE, deleteIndex);
        }
        if (isEmpty() || matchAll) {
            return this;
        }
        List<RuleTarget> next = new ArrayList<RuleTarget>(targets.size());
        boolean changed = false;
        for (RuleTarget target : targets) {
            RuleTarget shifted = target.shiftOnDelete(deleteIndex);
            if (shifted == null) {
                changed = true;
            } else {
                if (!shifted.equals(target)) {
                    changed = true;
                }
                next.add(shifted);
            }
        }
        if (next.isEmpty()) {
            return EMPTY;
        }
        if (!changed) {
            return this;
        }
        return new RouterRule(direction, false, Collections.unmodifiableList(next));
    }

    /**
     * Renders only the target prefix: {@code ""} when empty, {@code "[*]"} when match-all,
     * otherwise the comma-joined targets (e.g. {@code "0,2-4,9-"}).
     */
    public String formatTargets() {
        if (isEmpty()) {
            return "";
        }
        if (matchAll) {
            return MATCH_ALL_TOKEN;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < targets.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(targets.get(i).format());
        }
        return sb.toString();
    }

    /**
     * Renders the rule for sign display: {@code ""} when empty, {@code [*]<dir>} when match-all,
     * otherwise {@code <targets><dir>} (e.g. {@code 1,3-5,9-E}).
     */
    public String format() {
        if (isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(formatTargets());
        sb.append(direction.shortName());
        return sb.toString();
    }

    /**
     * Canonical input/storage syntax: {@code ""} when empty, {@code <dir>} when match-all,
     * otherwise {@code <targets><dir>}. Round-trips cleanly with {@link #parse(String)}.
     */
    public String toSyntaxString() {
        if (isEmpty()) {
            return "";
        }
        if (matchAll) {
            return direction.shortName();
        }
        return format();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof RouterRule)) {
            return false;
        }
        RouterRule other = (RouterRule) o;
        return matchAll == other.matchAll
                && direction == other.direction
                && targets.equals(other.targets);
    }

    @Override
    public int hashCode() {
        return Objects.hash(direction, matchAll, targets);
    }

    @Override
    public String toString() {
        return format();
    }
}
