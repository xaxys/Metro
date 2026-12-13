package com.github.xaxys.metro.fare;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.github.xaxys.metro.config.FareConfig;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.model.NameRules;
import com.github.xaxys.metro.model.PlatformBound;

/**
 * Pure boarding fare calculator supporting global and per-line prices in both {@code FIXED} and
 * {@code PER_STATION} modes, including directed wrap-around hop counts for {@link LineMode#LOOP}
 * lines matching {@link com.github.xaxys.metro.model.DestinationPlanner}.
 */
public final class FareCalculator {

    private FareCalculator() {
    }

    /**
     * Computes the number of station hops from {@code origin} to {@code destination} on
     * {@code line}, honouring directed wrap-around travel on {@link LineMode#LOOP} lines.
     *
     * @param mode line operating mode
     * @param bound platform travel bound ({@code null} treated as {@link PlatformBound#BOTH})
     * @param stationCount total number of stations on the line
     * @param originIndex origin station index ({@code 0..stationCount-1})
     * @param destIndex destination station index ({@code 0..stationCount-1})
     * @return non-negative hop count ({@code 0} if origin equals destination)
     */
    public static int stationDistance(
            LineMode mode,
            PlatformBound bound,
            int stationCount,
            int originIndex,
            int destIndex) {
        Objects.requireNonNull(mode, "mode");
        if (originIndex == destIndex) {
            return 0;
        }
        PlatformBound effectiveBound = bound == null ? PlatformBound.BOTH : bound;
        if (mode == LineMode.LOOP
                && stationCount > 1
                && originIndex >= 0
                && originIndex < stationCount
                && destIndex >= 0
                && destIndex < stationCount) {
            if (effectiveBound == PlatformBound.BACKWARD) {
                int steps = (originIndex - destIndex) % stationCount;
                return steps < 0 ? steps + stationCount : steps;
            }
            // FORWARD and BOTH traverse increasing index order in LOOP mode (DestinationPlanner).
            int steps = (destIndex - originIndex) % stationCount;
            return steps < 0 ? steps + stationCount : steps;
        }
        return Math.abs(destIndex - originIndex);
    }

    /**
     * Resolves the effective unit price for {@code line}:
     * <ol>
     *   <li>{@link MetroLine#fareOverride()} when non-null (including explicit {@code 0}).</li>
     *   <li>{@link FareConfig#priceForLine(String)} (exact or case-insensitive config override).</li>
     *   <li>{@link FareConfig#defaultPrice()}.</li>
     * </ol>
     */
    public static double resolveUnitPrice(FareConfig config, MetroLine line) {
        Objects.requireNonNull(config, "config");
        if (line != null && line.fareOverride() != null) {
            return line.fareOverride().doubleValue();
        }
        return resolveUnitPrice(config, line == null ? null : line.name());
    }

    /**
     * Resolves the effective unit price as {@link BigDecimal} for exact arithmetic.
     */
    public static BigDecimal resolveUnitPriceDecimal(FareConfig config, MetroLine line) {
        Objects.requireNonNull(config, "config");
        if (line != null && line.fareOverride() != null) {
            return line.fareOverride();
        }
        double configured = resolveUnitPrice(config, line == null ? null : line.name());
        if (!Double.isFinite(configured) || configured <= 0.0) {
            return BigDecimal.ZERO;
        }
        return BigDecimal.valueOf(configured);
    }

    /**
     * Resolves the effective unit price for {@code lineName} from {@code config}, checking exact
     * key match first and falling back to case-insensitive line-key matching before returning
     * {@link FareConfig#defaultPrice()}.
     */
    public static double resolveUnitPrice(FareConfig config, String lineName) {
        Objects.requireNonNull(config, "config");
        if (lineName != null && !lineName.isEmpty()) {
            Map<String, Double> overrides = config.linePrices();
            Double exact = overrides.get(lineName);
            if (exact != null) {
                return exact.doubleValue();
            }
            String targetKey = NameRules.lineKey(lineName);
            for (Map.Entry<String, Double> entry : overrides.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null
                        && NameRules.lineKey(entry.getKey()).equals(targetKey)) {
                    return entry.getValue().doubleValue();
                }
            }
        }
        return config.defaultPrice();
    }

    /**
     * Calculates the boarding fare for a trip between {@code origin} and {@code destination}.
     *
     * @param config active fare configuration
     * @param line line being ridden
     * @param lineStations stations belonging to {@code line}
     * @param origin departure station
     * @param platform departure platform (optional; {@code null} defaults to {@link PlatformBound#BOTH})
     * @param destination target destination station
     * @return immutable {@link FareQuote} (never {@code null})
     */
    public static FareQuote calculate(
            FareConfig config,
            MetroLine line,
            List<MetroStation> lineStations,
            MetroStation origin,
            MetroPlatform platform,
            MetroStation destination) {
        if (config == null || !config.enabled() || line == null || origin == null || destination == null) {
            return FareQuote.free();
        }
        if (origin.id().equals(destination.id())) {
            return FareQuote.free();
        }

        BigDecimal unitPriceDecimal = resolveUnitPriceDecimal(config, line);
        if (unitPriceDecimal == null || unitPriceDecimal.signum() <= 0) {
            return FareQuote.free();
        }

        int stationCount = lineStations == null ? 0 : lineStations.size();
        PlatformBound bound = platform == null ? PlatformBound.BOTH : platform.bound();
        int stops = stationDistance(line.mode(), bound, stationCount, origin.index(), destination.index());

        BigDecimal totalDecimal;
        if (config.mode() == FareConfig.FareMode.PER_STATION) {
            if (stops <= 0) {
                return FareQuote.free();
            }
            totalDecimal = unitPriceDecimal.multiply(BigDecimal.valueOf(stops));
        } else {
            totalDecimal = unitPriceDecimal;
        }

        double moneyAmount = totalDecimal.doubleValue();
        if (!Double.isFinite(moneyAmount) || moneyAmount <= 0.0) {
            return FareQuote.free();
        }

        int itemCount = computeItemCount(totalDecimal, config.itemAmount());
        return new FareQuote(stops, moneyAmount, itemCount, config.itemMaterial());
    }

    private static int computeItemCount(BigDecimal totalUnits, int itemsPerUnit) {
        if (itemsPerUnit <= 0) {
            return 0;
        }
        BigDecimal scaled = totalUnits.multiply(BigDecimal.valueOf(itemsPerUnit))
                .setScale(0, RoundingMode.CEILING);
        if (scaled.signum() <= 0) {
            return 1;
        }
        BigDecimal maxInt = BigDecimal.valueOf(Integer.MAX_VALUE);
        if (scaled.compareTo(maxInt) >= 0) {
            return Integer.MAX_VALUE;
        }
        return Math.max(1, scaled.intValue());
    }
}
