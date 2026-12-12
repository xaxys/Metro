package com.github.xaxys.metro.compat.reflect;

import java.util.Objects;
import java.util.Optional;

/**
 * Interval of {@link SemanticVersion}s with optional, independently inclusive or exclusive bounds.
 *
 * <p>Text form (see {@link #parse(String)}) follows Maven interval notation:
 * {@code [1.13,1.20)}, {@code [1.20,)}, {@code (,6)}, {@code [5.1]} (exactly one version) or
 * {@code *} (any version). A bare version such as {@code 1.20} means "at least 1.20".
 */
public final class VersionRange {

    private static final VersionRange ANY = new VersionRange(null, false, null, false);

    private final SemanticVersion lower;
    private final boolean lowerInclusive;
    private final SemanticVersion upper;
    private final boolean upperInclusive;

    private VersionRange(SemanticVersion lower, boolean lowerInclusive, SemanticVersion upper, boolean upperInclusive) {
        if (lower != null && upper != null) {
            int cmp = lower.compareTo(upper);
            boolean empty = cmp > 0 || (cmp == 0 && !(lowerInclusive && upperInclusive));
            if (empty) {
                throw new IllegalArgumentException("compat.range.empty");
            }
        }
        this.lower = lower;
        this.lowerInclusive = lower != null && lowerInclusive;
        this.upper = upper;
        this.upperInclusive = upper != null && upperInclusive;
    }

    /** Matches every version. */
    public static VersionRange any() {
        return ANY;
    }

    /** {@code [min,)}. */
    public static VersionRange atLeast(SemanticVersion min) {
        return new VersionRange(Objects.requireNonNull(min, "min"), true, null, false);
    }

    /** {@code [min,)} from numeric components. */
    public static VersionRange atLeast(int... min) {
        return atLeast(SemanticVersion.of(min));
    }

    /** {@code (,max)}. */
    public static VersionRange below(SemanticVersion max) {
        return new VersionRange(null, false, Objects.requireNonNull(max, "max"), false);
    }

    /** {@code (,max)} from numeric components. */
    public static VersionRange below(int... max) {
        return below(SemanticVersion.of(max));
    }

    /** {@code (,max]}. */
    public static VersionRange atMost(SemanticVersion max) {
        return new VersionRange(null, false, Objects.requireNonNull(max, "max"), true);
    }

    /** {@code (,max]} from numeric components. */
    public static VersionRange atMost(int... max) {
        return atMost(SemanticVersion.of(max));
    }

    /** {@code [minInclusive,maxExclusive)}. */
    public static VersionRange between(SemanticVersion minInclusive, SemanticVersion maxExclusive) {
        return new VersionRange(Objects.requireNonNull(minInclusive, "min"), true,
                Objects.requireNonNull(maxExclusive, "max"), false);
    }

    /** {@code [minInclusive,maxInclusive]}. */
    public static VersionRange closed(SemanticVersion minInclusive, SemanticVersion maxInclusive) {
        return new VersionRange(Objects.requireNonNull(minInclusive, "min"), true,
                Objects.requireNonNull(maxInclusive, "max"), true);
    }

    /** {@code [version]}. */
    public static VersionRange exactly(SemanticVersion version) {
        return new VersionRange(Objects.requireNonNull(version, "version"), true, version, true);
    }

    /**
     * Parses a range in the text form described in the class documentation.
     *
     * @param text range text
     * @return the range
     * @throws IllegalArgumentException with an error code when the text is malformed
     */
    public static VersionRange parse(String text) {
        Optional<VersionRange> parsed = tryParse(text);
        if (!parsed.isPresent()) {
            throw new IllegalArgumentException("compat.range.syntax");
        }
        return parsed.get();
    }

    /**
     * Like {@link #parse(String)} but returns empty instead of throwing.
     *
     * @param text range text
     * @return the range or empty
     */
    public static Optional<VersionRange> tryParse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return Optional.empty();
        }
        if ("*".equals(trimmed)) {
            return Optional.of(ANY);
        }
        char first = trimmed.charAt(0);
        if (first != '[' && first != '(') {
            return SemanticVersion.parse(trimmed).map(VersionRange::atLeast);
        }
        char last = trimmed.charAt(trimmed.length() - 1);
        if (trimmed.length() < 3 || (last != ']' && last != ')')) {
            return Optional.empty();
        }
        boolean lowerInc = first == '[';
        boolean upperInc = last == ']';
        String body = trimmed.substring(1, trimmed.length() - 1);
        int comma = body.indexOf(',');
        try {
            if (comma < 0) {
                if (!lowerInc || !upperInc) {
                    return Optional.empty();
                }
                return SemanticVersion.parse(body).map(VersionRange::exactly);
            }
            if (body.indexOf(',', comma + 1) >= 0) {
                return Optional.empty();
            }
            String lowText = body.substring(0, comma).trim();
            String highText = body.substring(comma + 1).trim();
            SemanticVersion low = null;
            SemanticVersion high = null;
            if (!lowText.isEmpty()) {
                Optional<SemanticVersion> v = SemanticVersion.parse(lowText);
                if (!v.isPresent()) {
                    return Optional.empty();
                }
                low = v.get();
            } else if (lowerInc) {
                return Optional.empty();
            }
            if (!highText.isEmpty()) {
                Optional<SemanticVersion> v = SemanticVersion.parse(highText);
                if (!v.isPresent()) {
                    return Optional.empty();
                }
                high = v.get();
            } else if (upperInc) {
                return Optional.empty();
            }
            return Optional.of(new VersionRange(low, lowerInc, high, upperInc));
        } catch (IllegalArgumentException emptyRange) {
            return Optional.empty();
        }
    }

    /**
     * Tests whether the version lies inside this range.
     *
     * @param version version to test, may be null (unknown); an unknown version only matches {@link #any()}
     * @return true when contained
     */
    public boolean contains(SemanticVersion version) {
        if (version == null) {
            return isAny();
        }
        if (lower != null) {
            int cmp = version.compareTo(lower);
            if (cmp < 0 || (cmp == 0 && !lowerInclusive)) {
                return false;
            }
        }
        if (upper != null) {
            int cmp = version.compareTo(upper);
            if (cmp > 0 || (cmp == 0 && !upperInclusive)) {
                return false;
            }
        }
        return true;
    }

    public boolean isAny() {
        return lower == null && upper == null;
    }

    public Optional<SemanticVersion> lower() {
        return Optional.ofNullable(lower);
    }

    public Optional<SemanticVersion> upper() {
        return Optional.ofNullable(upper);
    }

    public boolean isLowerInclusive() {
        return lowerInclusive;
    }

    public boolean isUpperInclusive() {
        return upperInclusive;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof VersionRange)) {
            return false;
        }
        VersionRange other = (VersionRange) obj;
        return lowerInclusive == other.lowerInclusive
                && upperInclusive == other.upperInclusive
                && Objects.equals(lower, other.lower)
                && Objects.equals(upper, other.upper);
    }

    @Override
    public int hashCode() {
        return Objects.hash(lower, lowerInclusive, upper, upperInclusive);
    }

    /** Returns the canonical text form accepted by {@link #parse(String)}. */
    @Override
    public String toString() {
        if (isAny()) {
            return "*";
        }
        if (lower != null && lower.equals(upper)) {
            return String.format("[%1$s]", lower);
        }
        String open = lowerInclusive ? "[" : "(";
        String close = upperInclusive ? "]" : ")";
        String low = lower == null ? "" : lower.toString();
        String high = upper == null ? "" : upper.toString();
        return String.format("%1$s%2$s,%3$s%4$s", open, low, high, close);
    }
}
