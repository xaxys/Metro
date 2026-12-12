package com.github.xaxys.metro.compat.reflect;

import java.util.Arrays;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Immutable dotted numeric version such as {@code 1.20.4}, {@code 26.4} or {@code 5.1.6.2}.
 *
 * <p>Missing trailing components compare as zero, so {@code 1.20} equals {@code 1.20.0}.
 * Qualifiers ({@code -SNAPSHOT}, {@code +build}) are ignored by the lenient parsers.
 */
public final class SemanticVersion implements Comparable<SemanticVersion> {

    private static final Pattern STRICT = Pattern.compile("\\d+(\\.\\d+)*");
    private static final Pattern LEADING = Pattern.compile("^[vV]?(\\d+(?:\\.\\d+)*)");
    private static final Pattern MC_MARKER = Pattern.compile("\\(MC:\\s*(\\d+(?:\\.\\d+)*)(?:[-+][^)]*)?\\s*\\)");
    private static final int MAX_COMPONENTS = 6;

    private final int[] parts;
    private final int hash;

    private SemanticVersion(int[] parts) {
        this.parts = trim(parts);
        this.hash = Arrays.hashCode(this.parts);
    }

    /**
     * Creates a version from numeric components.
     *
     * @param components at least one non-negative component
     * @return the version
     */
    public static SemanticVersion of(int... components) {
        if (components == null || components.length == 0 || components.length > MAX_COMPONENTS) {
            throw new IllegalArgumentException("compat.version.components");
        }
        for (int component : components) {
            if (component < 0) {
                throw new IllegalArgumentException("compat.version.negative");
            }
        }
        return new SemanticVersion(components.clone());
    }

    /**
     * Parses a strict dotted version ({@code 1.20.4}); no prefix or suffix allowed.
     *
     * @param text version text
     * @return parsed version, or empty when the text is not a plain dotted version
     */
    public static Optional<SemanticVersion> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String trimmed = text.trim();
        if (!STRICT.matcher(trimmed).matches()) {
            return Optional.empty();
        }
        return fromDotted(trimmed);
    }

    /**
     * Parses the leading dotted number of a free-form version string, as used by plugin
     * descriptions ({@code 7.0.9+5934e49}, {@code v16.18.1-SNAPSHOT}, {@code 5.1.6.2}).
     * A string that does not start with a number (for example {@code git-Paper-452}) yields empty.
     *
     * @param text version text
     * @return parsed version or empty
     */
    public static Optional<SemanticVersion> parseLenient(String text) {
        if (text == null) {
            return Optional.empty();
        }
        Matcher matcher = LEADING.matcher(text.trim());
        if (!matcher.find()) {
            return Optional.empty();
        }
        return fromDotted(matcher.group(1));
    }

    /**
     * Parses {@code Bukkit.getBukkitVersion()} such as {@code 1.20.4-R0.1-SNAPSHOT} or
     * {@code 26.4-R0.1-SNAPSHOT}.
     *
     * @param bukkitVersion the bukkit version string
     * @return the Minecraft version or empty
     */
    public static Optional<SemanticVersion> parseBukkitVersion(String bukkitVersion) {
        if (bukkitVersion == null) {
            return Optional.empty();
        }
        String trimmed = bukkitVersion.trim();
        int cut = trimmed.length();
        int dash = trimmed.indexOf('-');
        if (dash >= 0 && dash < cut) {
            cut = dash;
        }
        int plus = trimmed.indexOf('+');
        if (plus >= 0 && plus < cut) {
            cut = plus;
        }
        String head = trimmed.substring(0, cut);
        if (head.indexOf('.') < 0) {
            return Optional.empty();
        }
        return parse(head);
    }

    /**
     * Extracts the {@code (MC: x.y.z)} marker from {@code Bukkit.getVersion()}, for example
     * {@code git-Paper-452 (MC: 1.20.4)}. The build number before the marker is never used.
     *
     * @param serverVersion the server version string
     * @return the Minecraft version or empty
     */
    public static Optional<SemanticVersion> parseMinecraftMarker(String serverVersion) {
        if (serverVersion == null) {
            return Optional.empty();
        }
        Matcher matcher = MC_MARKER.matcher(serverVersion);
        if (!matcher.find()) {
            return Optional.empty();
        }
        return fromDotted(matcher.group(1));
    }

    /**
     * Resolves the Minecraft version from the two Bukkit version strings: first
     * {@code getBukkitVersion()}, then the {@code (MC: ...)} marker of {@code getVersion()}.
     *
     * @param bukkitVersion value of {@code Bukkit.getBukkitVersion()}, may be null
     * @param serverVersion value of {@code Bukkit.getVersion()}, may be null
     * @return the Minecraft version or empty
     */
    public static Optional<SemanticVersion> detectMinecraft(String bukkitVersion, String serverVersion) {
        Optional<SemanticVersion> primary = parseBukkitVersion(bukkitVersion);
        if (primary.isPresent()) {
            return primary;
        }
        return parseMinecraftMarker(serverVersion);
    }

    private static Optional<SemanticVersion> fromDotted(String dotted) {
        String[] tokens = dotted.split("\\.");
        if (tokens.length > MAX_COMPONENTS) {
            return Optional.empty();
        }
        int[] values = new int[tokens.length];
        for (int i = 0; i < tokens.length; i++) {
            try {
                values[i] = Integer.parseInt(tokens[i]);
            } catch (NumberFormatException overflow) {
                return Optional.empty();
            }
        }
        return Optional.of(new SemanticVersion(values));
    }

    private static int[] trim(int[] values) {
        int length = values.length;
        while (length > 1 && values[length - 1] == 0) {
            length--;
        }
        return Arrays.copyOf(values, length);
    }

    /**
     * Returns a component, zero when absent.
     *
     * @param index component index (0 = major)
     * @return component value
     */
    public int component(int index) {
        if (index < 0) {
            throw new IndexOutOfBoundsException("compat.version.index");
        }
        return index < parts.length ? parts[index] : 0;
    }

    public int major() {
        return component(0);
    }

    public int minor() {
        return component(1);
    }

    public int patch() {
        return component(2);
    }

    public boolean isAtLeast(SemanticVersion other) {
        return compareTo(other) >= 0;
    }

    public boolean isBelow(SemanticVersion other) {
        return compareTo(other) < 0;
    }

    @Override
    public int compareTo(SemanticVersion other) {
        int length = Math.max(parts.length, other.parts.length);
        for (int i = 0; i < length; i++) {
            int cmp = Integer.compare(component(i), other.component(i));
            if (cmp != 0) {
                return cmp;
            }
        }
        return 0;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof SemanticVersion)) {
            return false;
        }
        return Arrays.equals(parts, ((SemanticVersion) obj).parts);
    }

    @Override
    public int hashCode() {
        return hash;
    }

    /**
     * Returns the dotted form with at least two components ({@code 1.20}, {@code 1.20.4}, {@code 26.4}).
     */
    @Override
    public String toString() {
        StringBuilder builder = new StringBuilder();
        int length = Math.max(2, parts.length);
        for (int i = 0; i < length; i++) {
            if (i > 0) {
                builder.append('.');
            }
            builder.append(component(i));
        }
        return builder.toString();
    }
}
