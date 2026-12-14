package com.github.xaxys.metro.config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Immutable Phase 2 platform screen door ({@code [Metro:gate]}), manual release
 * ({@code [Metro:door]}), and signal ({@code [Metro:signal]}) settings from {@code config.yml}
 * (disabled by default).
 */
public final class PsdConfig {

    public static final boolean DEFAULT_ENABLED = false;
    public static final int DEFAULT_GATE_SEARCH_RADIUS = 8;
    public static final int DEFAULT_SIGNAL_SEARCH_RADIUS = 8;
    public static final int DEFAULT_MAX_DOOR_BLOCKS = 24;
    public static final int DEFAULT_OPEN_STEP_TICKS = 2;
    public static final int DEFAULT_CLOSE_DELAY_TICKS = 50;
    public static final int DEFAULT_OPEN_TIMEOUT_SECONDS = 15;
    public static final int DEFAULT_MANUAL_DOOR_CLOSE_SECONDS = 5;
    public static final List<String> DEFAULT_DOOR_MATERIALS = Collections.unmodifiableList(Arrays.asList(
            "GLASS",
            "GLASS_PANE",
            "*_STAINED_GLASS",
            "*_STAINED_GLASS_PANE",
            "TINTED_GLASS",
            "IRON_BARS",
            "THIN_GLASS",
            "STAINED_GLASS",
            "STAINED_GLASS_PANE",
            "IRON_FENCE"));

    private final boolean enabled;
    private final int gateSearchRadius;
    private final int signalSearchRadius;
    private final int maxDoorBlocks;
    private final int openStepTicks;
    private final int closeDelayTicks;
    private final int openTimeoutSeconds;
    private final int manualDoorCloseSeconds;
    private final List<String> doorMaterials;

    public PsdConfig(
            boolean enabled,
            int gateSearchRadius,
            int signalSearchRadius,
            int maxDoorBlocks,
            int openStepTicks,
            int closeDelayTicks,
            int openTimeoutSeconds,
            List<String> doorMaterials) {
        this(
                enabled,
                gateSearchRadius,
                signalSearchRadius,
                maxDoorBlocks,
                openStepTicks,
                closeDelayTicks,
                openTimeoutSeconds,
                DEFAULT_MANUAL_DOOR_CLOSE_SECONDS,
                doorMaterials);
    }

    public PsdConfig(
            boolean enabled,
            int gateSearchRadius,
            int signalSearchRadius,
            int maxDoorBlocks,
            int openStepTicks,
            int closeDelayTicks,
            int openTimeoutSeconds,
            int manualDoorCloseSeconds,
            List<String> doorMaterials) {
        this.enabled = enabled;
        this.gateSearchRadius = gateSearchRadius;
        this.signalSearchRadius = signalSearchRadius;
        this.maxDoorBlocks = maxDoorBlocks;
        this.openStepTicks = openStepTicks;
        this.closeDelayTicks = closeDelayTicks;
        this.openTimeoutSeconds = openTimeoutSeconds;
        this.manualDoorCloseSeconds = manualDoorCloseSeconds;
        Objects.requireNonNull(doorMaterials, "doorMaterials");
        this.doorMaterials = Collections.unmodifiableList(new ArrayList<String>(doorMaterials));
    }

    public static PsdConfig defaults() {
        return new PsdConfig(
                DEFAULT_ENABLED,
                DEFAULT_GATE_SEARCH_RADIUS,
                DEFAULT_SIGNAL_SEARCH_RADIUS,
                DEFAULT_MAX_DOOR_BLOCKS,
                DEFAULT_OPEN_STEP_TICKS,
                DEFAULT_CLOSE_DELAY_TICKS,
                DEFAULT_OPEN_TIMEOUT_SECONDS,
                DEFAULT_MANUAL_DOOR_CLOSE_SECONDS,
                DEFAULT_DOOR_MATERIALS);
    }

    public boolean enabled() {
        return enabled;
    }

    public int gateSearchRadius() {
        return gateSearchRadius;
    }

    public int signalSearchRadius() {
        return signalSearchRadius;
    }

    public int maxDoorBlocks() {
        return maxDoorBlocks;
    }

    public int openStepTicks() {
        return openStepTicks;
    }

    public int closeDelayTicks() {
        return closeDelayTicks;
    }

    public int openTimeoutSeconds() {
        return openTimeoutSeconds;
    }

    public int manualDoorCloseSeconds() {
        return manualDoorCloseSeconds;
    }

    public List<String> doorMaterials() {
        return doorMaterials;
    }
}
