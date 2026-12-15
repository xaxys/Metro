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

    public enum RevenueMode {
        SERVER,
        CREATOR
    }

    public static final boolean DEFAULT_ENABLED = false;
    public static final FareMode DEFAULT_MODE = FareMode.FIXED;
    public static final double DEFAULT_PRICE = 0.0;
    public static final boolean DEFAULT_USE_VAULT = true;
    public static final boolean DEFAULT_USE_ITEM = false;
    public static final String DEFAULT_ITEM_MATERIAL = "EMERALD";
    public static final int DEFAULT_ITEM_AMOUNT = 1;
    public static final RevenueMode DEFAULT_REVENUE_MODE = RevenueMode.SERVER;
    public static final boolean DEFAULT_ALLOW_OWNER_PRICING = false;
    public static final double DEFAULT_MIN_PRICE = 0.0;
    public static final double DEFAULT_MAX_PRICE = 0.0;

    private final boolean enabled;
    private final FareMode mode;
    private final double defaultPrice;
    private final Map<String, Double> linePrices;
    private final Map<String, Double> linePricesByKey;
    private final boolean useVault;
    private final boolean useItem;
    private final String itemMaterial;
    private final int itemAmount;
    private final RevenueMode revenueMode;
    private final boolean allowOwnerPricing;
    private final double minPrice;
    private final double maxPrice;

    public FareConfig(
            boolean enabled,
            FareMode mode,
            double defaultPrice,
            Map<String, Double> linePrices,
            boolean useVault,
            String itemMaterial,
            int itemAmount) {
        this(
                enabled,
                mode,
                defaultPrice,
                linePrices,
                useVault,
                !useVault,
                itemMaterial,
                itemAmount,
                DEFAULT_REVENUE_MODE,
                DEFAULT_ALLOW_OWNER_PRICING,
                DEFAULT_MIN_PRICE,
                DEFAULT_MAX_PRICE);
    }

    public FareConfig(
            boolean enabled,
            FareMode mode,
            double defaultPrice,
            Map<String, Double> linePrices,
            boolean useVault,
            String itemMaterial,
            int itemAmount,
            RevenueMode revenueMode,
            boolean allowOwnerPricing,
            double minPrice,
            double maxPrice) {
        this(
                enabled,
                mode,
                defaultPrice,
                linePrices,
                useVault,
                !useVault,
                itemMaterial,
                itemAmount,
                revenueMode,
                allowOwnerPricing,
                minPrice,
                maxPrice);
    }

    public FareConfig(
            boolean enabled,
            FareMode mode,
            double defaultPrice,
            Map<String, Double> linePrices,
            boolean useVault,
            boolean useItem,
            String itemMaterial,
            int itemAmount,
            RevenueMode revenueMode,
            boolean allowOwnerPricing,
            double minPrice,
            double maxPrice) {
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
        this.useItem = useItem;
        this.itemMaterial = Objects.requireNonNull(itemMaterial, "itemMaterial");
        this.itemAmount = itemAmount;
        this.revenueMode = Objects.requireNonNull(revenueMode, "revenueMode");
        this.allowOwnerPricing = allowOwnerPricing;
        this.minPrice = minPrice;
        this.maxPrice = maxPrice;
    }

    public static FareConfig defaults() {
        return new FareConfig(
                DEFAULT_ENABLED,
                DEFAULT_MODE,
                DEFAULT_PRICE,
                Collections.<String, Double>emptyMap(),
                DEFAULT_USE_VAULT,
                DEFAULT_USE_ITEM,
                DEFAULT_ITEM_MATERIAL,
                DEFAULT_ITEM_AMOUNT,
                DEFAULT_REVENUE_MODE,
                DEFAULT_ALLOW_OWNER_PRICING,
                DEFAULT_MIN_PRICE,
                DEFAULT_MAX_PRICE);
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

    public boolean useItem() {
        return useItem;
    }

    public String itemMaterial() {
        return itemMaterial;
    }

    public int itemAmount() {
        return itemAmount;
    }

    public RevenueMode revenueMode() {
        return revenueMode;
    }

    public boolean allowOwnerPricing() {
        return allowOwnerPricing;
    }

    public double minPrice() {
        return minPrice;
    }

    /** Maximum per-line price allowed for non-admin pricing ({@code 0.0} = no upper limit). */
    public double maxPrice() {
        return maxPrice;
    }
}
