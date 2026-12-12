package com.github.xaxys.metro.psd;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import org.bukkit.Material;

/**
 * Wildcard material whitelist matcher for sliding glass screen door flood-fill (for example
 * {@code GLASS}, {@code *_STAINED_GLASS_PANE}, {@code IRON_BARS}).
 */
public final class DoorMaterialMatcher {

    private final List<String> patterns;

    public DoorMaterialMatcher(Collection<String> patterns) {
        List<String> normalized = new ArrayList<String>();
        if (patterns != null) {
            for (String raw : patterns) {
                if (raw == null) {
                    continue;
                }
                String trimmed = raw.trim().toUpperCase(Locale.ROOT);
                if (!trimmed.isEmpty()) {
                    normalized.add(trimmed);
                }
            }
        }
        this.patterns = Collections.unmodifiableList(normalized);
    }

    /** Returns {@code true} when {@code material} is a non-air, non-legacy block matching any configured pattern. */
    public boolean matches(Material material) {
        if (material == null || !material.isBlock()) {
            return false;
        }
        String name = material.name();
        if (isAirOrLegacy(name)) {
            return false;
        }
        return matchesName(name);
    }

    /** Matches an uppercase Bukkit material name against configured wildcard patterns. */
    public boolean matchesName(String materialName) {
        if (materialName == null || materialName.isEmpty()) {
            return false;
        }
        String upper = materialName.toUpperCase(Locale.ROOT);
        if (isAirOrLegacy(upper)) {
            return false;
        }
        for (int i = 0; i < patterns.size(); i++) {
            if (matchesWildcard(patterns.get(i), upper)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAirOrLegacy(String upperName) {
        return "AIR".equals(upperName)
                || "CAVE_AIR".equals(upperName)
                || "VOID_AIR".equals(upperName)
                || upperName.startsWith("LEGACY_");
    }

    /** Pure linear-time wildcard matching supporting {@code *} anywhere in {@code pattern}. */
    static boolean matchesWildcard(String pattern, String text) {
        int p = 0;
        int t = 0;
        int starIdx = -1;
        int matchIdx = 0;
        int pLen = pattern.length();
        int tLen = text.length();

        while (t < tLen) {
            if (p < pLen && pattern.charAt(p) == text.charAt(t)) {
                p++;
                t++;
            } else if (p < pLen && pattern.charAt(p) == '*') {
                starIdx = p;
                matchIdx = t;
                p++;
            } else if (starIdx != -1) {
                p = starIdx + 1;
                matchIdx++;
                t = matchIdx;
            } else {
                return false;
            }
        }
        while (p < pLen && pattern.charAt(p) == '*') {
            p++;
        }
        return p == pLen;
    }
}
