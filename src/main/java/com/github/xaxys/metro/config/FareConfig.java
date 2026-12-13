package com.github.xaxys.metro.config;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import com.github.xaxys.metro.model.NameRules;

/**
 * Immutable Phase 2 boarding fare settings from {@code config.yml} (disabled by default).
 */
public final class FareConfig {

    public enum FareMode {
        FIXED,
        PER_STATION
    }

    public static final boolean DEFAULT_ENABLED = false;
    public static final FareMode DEFAULT_MODE = FareMode.FIXED;
    public static final double DEFAULT_PRICE = 0.0;
    public static final boolean DEFAULT_USE_VAULT = true;
    public static final String DEFAULT_ITEM_MATERIAL = "EMERALD";
    public static final int DEFAULT_ITEM_AMOUNT = 1;

    private final boolean enabled;
    private final FareMode mode;
    private final double defaultPrice;
    private final Map<String, Double> linePrices;
    private final Map<String, Double> linePricesByKey;
    private final boolean useVault;
    private final String itemMaterial;
    private final int itemAmount;

    public FareConfig(
            boolean enabled,
            FareMode mode,
            double defaultPrice,
            Map<String, Double> linePrices,
            boolean useVault,
            String itemMaterial,
            int itemAmount) {
        this.enabled = enabled;
        this.mode = Objects.requireNonNull(mode, "mode");
        this.defaultPrice = defaultPrice;
        this.linePrices = Collections.unmodifiableMap(new LinkedHashMap<String, Double>(linePrices));
        Map<String, Double> byKey = new LinkedHashMap<String, Double>(this.linePrices.size());
        for (Map.Entry<String, Double> entry : this.linePrices.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                byKey.put(NameRules.lineKey(entry.getKey()), entry.getValue());
            }
        }
        this.linePricesByKey = Collections.unmodifiableMap(byKey);
        this.useVault = useVault;
        this.itemMaterial = Objects.requireNonNull(itemMaterial, "itemMaterial");
        this.itemAmount = itemAmount;
    }

    public static FareConfig defaults() {
        return new FareConfig(
                DEFAULT_ENABLED,
                DEFAULT_MODE,
                DEFAULT_PRICE,
                Collections.<String, Double>emptyMap(),
                DEFAULT_USE_VAULT,
                DEFAULT_ITEM_MATERIAL,
                DEFAULT_ITEM_AMOUNT);
    }

    public boolean enabled() {
        return enabled;
    }

    public FareMode mode() {
        return mode;
    }

    public double defaultPrice() {
        return defaultPrice;
    }

    public Map<String, Double> linePrices() {
        return linePrices;
    }

    /** Configured price for a line (case-insensitive), or {@link #defaultPrice()} when no override exists. */
    public double priceForLine(String lineName) {
        if (lineName != null) {
            Double override = linePrices.get(lineName);
            if (override != null) {
                return override;
            }
            override = linePricesByKey.get(NameRules.lineKey(lineName));
            if (override != null) {
                return override;
            }
        }
        return defaultPrice;
    }

    public boolean useVault() {
        return useVault;
    }

    public String itemMaterial() {
        return itemMaterial;
    }

    public int itemAmount() {
        return itemAmount;
    }
}
