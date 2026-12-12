package com.github.xaxys.metro.model;

/**
 * Which destinations a platform serves, see spec 2.2.
 * <ul>
 *     <li>{@link #BOTH}: no suffix on the sign, legacy behaviour (both directions).</li>
 *     <li>{@link #FORWARD}: {@code +}, towards increasing station index.</li>
 *     <li>{@link #BACKWARD}: {@code -}, towards decreasing station index.</li>
 * </ul>
 */
public enum PlatformBound {
    BOTH(""),
    FORWARD("+"),
    BACKWARD("-");

    private final String symbol;

    PlatformBound(String symbol) {
        this.symbol = symbol;
    }

    /**
     * Sign suffix: empty for BOTH, {@code +} for FORWARD, {@code -} for BACKWARD.
     */
    public String symbol() {
        return symbol;
    }

    /**
     * Parses a sign suffix ({@code ""}, {@code +}, {@code -}); returns null otherwise.
     */
    public static PlatformBound fromSymbol(String text) {
        if (text == null) {
            return null;
        }
        for (PlatformBound bound : values()) {
            if (bound.symbol.equals(text)) {
                return bound;
            }
        }
        return null;
    }
}
