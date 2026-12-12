package com.github.xaxys.metro.integration.papi;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

import com.github.xaxys.metro.state.MetroRegistry;
import com.github.xaxys.metro.state.RegistrySnapshot;
import com.github.xaxys.metro.state.TripSnapshot;

/**
 * Pure, thread-safe PlaceholderAPI value resolver backed solely by {@link RegistrySnapshot}.
 * <p>
 * Safe to invoke from any thread: never calls Bukkit entity or world methods (such as
 * {@code player.getVehicle()}). Unknown placeholder parameters return {@code null} as required
 * by PlaceholderAPI.
 */
public final class MetroPlaceholderResolver {

    private static final String LINE_PREFIX = "line_";
    private static final String STATIONS_SUFFIX = "_stations";
    private static final String SPEED_SUFFIX = "_speed";
    private static final String MODE_SUFFIX = "_mode";

    private static final List<String> DOCUMENTED_PLACEHOLDERS = Collections.unmodifiableList(Arrays.asList(
            "%metro_in_metro%",
            "%metro_line%",
            "%metro_origin%",
            "%metro_destination%",
            "%metro_current_station%",
            "%metro_next_station%",
            "%metro_direction%",
            "%metro_speed%",
            "%metro_line_mode%",
            "%metro_lines_count%",
            "%metro_stations_count%",
            "%metro_platforms_count%",
            "%metro_routers_count%",
            "%metro_active_carts%",
            "%metro_line_<name>_stations%",
            "%metro_line_<name>_speed%",
            "%metro_line_<name>_mode%"));

    private final RegistrySnapshot snapshot;

    public MetroPlaceholderResolver(RegistrySnapshot snapshot) {
        this.snapshot = Objects.requireNonNull(snapshot, "snapshot");
    }

    public MetroPlaceholderResolver(MetroRegistry registry) {
        this(Objects.requireNonNull(registry, "registry").asyncSnapshot());
    }

    /**
     * Unmodifiable list of supported placeholder patterns for PlaceholderAPI metadata.
     */
    public static List<String> documentedPlaceholders() {
        return DOCUMENTED_PLACEHOLDERS;
    }

    /**
     * Resolves a placeholder parameter (the portion after {@code metro_}) for an optional player
     * UUID. Returns {@code null} for unrecognized parameters.
     */
    public String resolve(UUID playerId, String params) {
        if (params == null || params.isEmpty()) {
            return null;
        }
        String key = params.toLowerCase(Locale.ROOT);
        TripSnapshot trip = playerId == null ? null : snapshot.trip(playerId);

        switch (key) {
            case "in_metro":
                return trip != null ? "true" : "false";
            case "line":
                return trip != null ? trip.lineName() : "";
            case "origin":
                return trip != null ? trip.originStationName() : "";
            case "destination":
                return trip != null ? trip.destinationStationName() : "";
            case "current_station":
                return trip != null && trip.currentStationName() != null ? trip.currentStationName() : "";
            case "next_station":
                return trip != null && trip.nextStationName() != null ? trip.nextStationName() : "";
            case "direction":
                return trip != null && trip.direction() != null ? trip.direction().shortName() : "";
            case "speed":
                return trip != null ? formatSpeed(trip.speed()) : "";
            case "line_mode":
                return trip != null ? trip.lineMode().key() : "";
            case "lines_count":
                return Integer.toString(snapshot.linesCount());
            case "stations_count":
                return Integer.toString(snapshot.stationsCount());
            case "platforms_count":
                return Integer.toString(snapshot.platformsCount());
            case "routers_count":
                return Integer.toString(snapshot.routersCount());
            case "active_carts":
                return Integer.toString(snapshot.activeCartCount());
            default:
                return resolveLineParam(key);
        }
    }

    private String resolveLineParam(String key) {
        if (!key.startsWith(LINE_PREFIX)) {
            return null;
        }
        if (key.endsWith(STATIONS_SUFFIX) && key.length() > LINE_PREFIX.length() + STATIONS_SUFFIX.length()) {
            String lineName = key.substring(LINE_PREFIX.length(), key.length() - STATIONS_SUFFIX.length());
            RegistrySnapshot.LineSnapshot line = snapshot.line(lineName);
            return line != null ? Integer.toString(line.stationCount()) : "";
        }
        if (key.endsWith(SPEED_SUFFIX) && key.length() > LINE_PREFIX.length() + SPEED_SUFFIX.length()) {
            String lineName = key.substring(LINE_PREFIX.length(), key.length() - SPEED_SUFFIX.length());
            RegistrySnapshot.LineSnapshot line = snapshot.line(lineName);
            return line != null ? formatSpeed(line.speed()) : "";
        }
        if (key.endsWith(MODE_SUFFIX) && key.length() > LINE_PREFIX.length() + MODE_SUFFIX.length()) {
            String lineName = key.substring(LINE_PREFIX.length(), key.length() - MODE_SUFFIX.length());
            RegistrySnapshot.LineSnapshot line = snapshot.line(lineName);
            return line != null ? line.mode().key() : "";
        }
        return null;
    }

    private static String formatSpeed(double speed) {
        return String.format(Locale.ROOT, "%.2f", Double.valueOf(speed));
    }
}
