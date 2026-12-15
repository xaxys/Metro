package com.github.xaxys.metro.config;

import java.util.Objects;

/**
 * Immutable optional creation cost and per-player/per-line quota settings from {@code config.yml}
 * (disabled and zero-cost/unlimited by default).
 */
public final class CreationConfig {

    public static final boolean DEFAULT_ENABLED = false;
    public static final boolean DEFAULT_USE_VAULT = true;
    public static final boolean DEFAULT_USE_ITEM = false;
    public static final double DEFAULT_LINE_COST = 0.0;
    public static final double DEFAULT_STATION_COST = 0.0;
    public static final double DEFAULT_ROUTER_COST = 0.0;
    public static final String DEFAULT_ITEM_MATERIAL = "EMERALD";
    public static final int DEFAULT_LINE_ITEM_AMOUNT = 0;
    public static final int DEFAULT_STATION_ITEM_AMOUNT = 0;
    public static final int DEFAULT_ROUTER_ITEM_AMOUNT = 0;
    public static final int DEFAULT_MAX_LINES_PER_PLAYER = 0;
    public static final int DEFAULT_MAX_STATIONS_PER_LINE = 0;

    private final boolean enabled;
    private final boolean useVault;
    private final boolean useItem;
    private final double lineCost;
    private final double stationCost;
    private final double routerCost;
    private final String itemMaterial;
    private final int lineItemAmount;
    private final int stationItemAmount;
    private final int routerItemAmount;
    private final int maxLinesPerPlayer;
    private final int maxStationsPerLine;

    public CreationConfig(
            boolean enabled,
            boolean useVault,
            double lineCost,
            double stationCost,
            double routerCost,
            String itemMaterial,
            int lineItemAmount,
            int stationItemAmount,
            int routerItemAmount,
            int maxLinesPerPlayer,
            int maxStationsPerLine) {
        this(
                enabled,
                useVault,
                !useVault,
                lineCost,
                stationCost,
                routerCost,
                itemMaterial,
                lineItemAmount,
                stationItemAmount,
                routerItemAmount,
                maxLinesPerPlayer,
                maxStationsPerLine);
    }

    public CreationConfig(
            boolean enabled,
            boolean useVault,
            boolean useItem,
            double lineCost,
            double stationCost,
            double routerCost,
            String itemMaterial,
            int lineItemAmount,
            int stationItemAmount,
            int routerItemAmount,
            int maxLinesPerPlayer,
            int maxStationsPerLine) {
        this.enabled = enabled;
        this.useVault = useVault;
        this.useItem = useItem;
        this.lineCost = lineCost;
        this.stationCost = stationCost;
        this.routerCost = routerCost;
        this.itemMaterial = Objects.requireNonNull(itemMaterial, "itemMaterial");
        this.lineItemAmount = lineItemAmount;
        this.stationItemAmount = stationItemAmount;
        this.routerItemAmount = routerItemAmount;
        this.maxLinesPerPlayer = maxLinesPerPlayer;
        this.maxStationsPerLine = maxStationsPerLine;
    }

    public static CreationConfig defaults() {
        return new CreationConfig(
                DEFAULT_ENABLED,
                DEFAULT_USE_VAULT,
                DEFAULT_USE_ITEM,
                DEFAULT_LINE_COST,
                DEFAULT_STATION_COST,
                DEFAULT_ROUTER_COST,
                DEFAULT_ITEM_MATERIAL,
                DEFAULT_LINE_ITEM_AMOUNT,
                DEFAULT_STATION_ITEM_AMOUNT,
                DEFAULT_ROUTER_ITEM_AMOUNT,
                DEFAULT_MAX_LINES_PER_PLAYER,
                DEFAULT_MAX_STATIONS_PER_LINE);
    }

    public boolean enabled() {
        return enabled;
    }

    public boolean useVault() {
        return useVault;
    }

    public boolean useItem() {
        return useItem;
    }

    public double lineCost() {
        return lineCost;
    }

    public double stationCost() {
        return stationCost;
    }

    public double routerCost() {
        return routerCost;
    }

    public String itemMaterial() {
        return itemMaterial;
    }

    public int lineItemAmount() {
        return lineItemAmount;
    }

    public int stationItemAmount() {
        return stationItemAmount;
    }

    public int routerItemAmount() {
        return routerItemAmount;
    }

    /** Maximum lines a non-admin player may own ({@code 0} = unlimited). */
    public int maxLinesPerPlayer() {
        return maxLinesPerPlayer;
    }

    /** Maximum stations a single line may contain for non-admin creators ({@code 0} = unlimited). */
    public int maxStationsPerLine() {
        return maxStationsPerLine;
    }
}
