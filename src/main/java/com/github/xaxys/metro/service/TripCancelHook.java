package com.github.xaxys.metro.service;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Callback SPI invoked by {@link MetroService} when lines, stations, or platforms are removed so
 * the runtime cart manager can cancel and clean up affected active trips or waiting carts.
 */
public interface TripCancelHook {

    /**
     * Default no-op hook used before the runtime layer is wired.
     */
    TripCancelHook NOOP = new TripCancelHook() {
        @Override
        public void cancelTripsForLine(UUID lineId) {
        }

        @Override
        public void cancelTripsForStation(UUID stationId) {
        }

        @Override
        public void cancelTripsForPlatform(UUID platformId) {
        }
    };

    /**
     * Cancels all active trips and waiting carts belonging to {@code lineId}.
     *
     * @param lineId removed line UUID
     */
    void cancelTripsForLine(UUID lineId);

    /**
     * Cancels all active trips and waiting carts belonging to {@code lineId}, optionally allowing
     * synchronous chunk loading for admin command cleanup.
     */
    default void cancelTripsForLine(UUID lineId, boolean allowChunkLoad) {
        cancelTripsForLine(lineId);
    }

    /**
     * Cancels active trips targeting or originating from {@code stationId} and waiting carts at its
     * platforms.
     *
     * @param stationId removed station UUID
     */
    void cancelTripsForStation(UUID stationId);

    /**
     * Cancels active trips targeting or originating from {@code stationId}, optionally allowing
     * synchronous chunk loading for admin command cleanup.
     */
    default void cancelTripsForStation(UUID stationId, boolean allowChunkLoad) {
        cancelTripsForStation(stationId);
    }

    /**
     * Cancels waiting carts or trips bound to {@code platformId}.
     *
     * @param platformId removed platform UUID
     */
    void cancelTripsForPlatform(UUID platformId);

    /**
     * Cancels waiting carts or trips bound to {@code platformId}, optionally allowing synchronous
     * chunk loading for admin command cleanup.
     */
    default void cancelTripsForPlatform(UUID platformId, boolean allowChunkLoad) {
        cancelTripsForPlatform(platformId);
    }

    /**
     * Adapts a simple line-cancellation {@link Consumer} into a {@link TripCancelHook}.
     *
     * @param lineCanceller callback invoked on line deletion
     * @return hook delegating line removals to {@code lineCanceller}
     */
    static TripCancelHook forLineOnly(final Consumer<UUID> lineCanceller) {
        Objects.requireNonNull(lineCanceller, "lineCanceller");
        return new TripCancelHook() {
            @Override
            public void cancelTripsForLine(UUID lineId) {
                lineCanceller.accept(lineId);
            }

            @Override
            public void cancelTripsForStation(UUID stationId) {
            }

            @Override
            public void cancelTripsForPlatform(UUID platformId) {
            }
        };
    }
}
