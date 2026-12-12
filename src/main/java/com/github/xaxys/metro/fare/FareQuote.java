package com.github.xaxys.metro.fare;

import java.util.Objects;

/**
 * Immutable result of calculating a boarding fare for a specific trip.
 */
public final class FareQuote {

    private static final FareQuote FREE = new FareQuote(0, 0.0, 0, "");

    private final int stops;
    private final double moneyAmount;
    private final int itemAmount;
    private final String itemMaterialName;

    public FareQuote(int stops, double moneyAmount, int itemAmount, String itemMaterialName) {
        this.stops = Math.max(0, stops);
        this.moneyAmount = (Double.isFinite(moneyAmount) && moneyAmount > 0.0) ? moneyAmount : 0.0;
        this.itemAmount = Math.max(0, itemAmount);
        this.itemMaterialName = itemMaterialName == null ? "" : itemMaterialName;
    }

    /** Returns a zero-cost fare quote representing a free ride. */
    public static FareQuote free() {
        return FREE;
    }

    /** Returns {@code true} when no fare is owed. */
    public boolean isFree() {
        return moneyAmount <= 0.0;
    }

    /** Number of station hops between origin and destination along the travel bound. */
    public int stops() {
        return stops;
    }

    /** Monetary amount charged when paying via Vault economy. */
    public double moneyAmount() {
        return moneyAmount;
    }

    /** Number of physical items charged when paying via item fallback. */
    public int itemAmount() {
        return itemAmount;
    }

    /** Configured Bukkit material name used for item fallback payment. */
    public String itemMaterialName() {
        return itemMaterialName;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof FareQuote)) {
            return false;
        }
        FareQuote other = (FareQuote) o;
        return stops == other.stops
                && Double.compare(other.moneyAmount, moneyAmount) == 0
                && itemAmount == other.itemAmount
                && itemMaterialName.equals(other.itemMaterialName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                Integer.valueOf(stops),
                Double.valueOf(moneyAmount),
                Integer.valueOf(itemAmount),
                itemMaterialName);
    }

    @Override
    public String toString() {
        return String.format(
                "FareQuote{stops=%1$d, money=%2$.2f, items=%3$d, material=%4$s}",
                Integer.valueOf(stops),
                Double.valueOf(moneyAmount),
                Integer.valueOf(itemAmount),
                itemMaterialName);
    }
}
