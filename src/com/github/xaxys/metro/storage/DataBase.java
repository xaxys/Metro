package com.github.xaxys.metro.storage;

import com.github.xaxys.metro.data.*;
import org.bukkit.Location;

import java.util.Set;
import java.util.UUID;

public interface DataBase {

    default int getLineSize() { throw new UnsupportedOperationException(); }

    default int getStationSize() { throw new UnsupportedOperationException(); }

    default int getRouteSize() { throw new UnsupportedOperationException(); }

    default int getRouterSize() { throw new UnsupportedOperationException(); }

    default boolean setMode(String lineName, MetroLine.LineMode status) { throw new UnsupportedOperationException(); }

    default MetroLine.LineMode getMode(String lineName) { throw new UnsupportedOperationException(); }

    default boolean setSpeed(String lineName, double speed) { throw new UnsupportedOperationException(); }

    default Double getSpeed(String lineName) { throw new UnsupportedOperationException(); }

    default void addStation(MetroStation s, int index) { throw new UnsupportedOperationException(); }

    default void addRoute(UUID uuid, Route route) { throw new UnsupportedOperationException(); }

    default void addRouter(MetroRouter router) { throw new UnsupportedOperationException(); }

    default MetroLine getLine(String lineName) { throw new UnsupportedOperationException(); }

    default Set<String> getLineNames() { throw new UnsupportedOperationException(); }

    default MetroStation getStation(Location loc) { throw new UnsupportedOperationException(); }

    default Route getRoute(UUID uuid) { throw new UnsupportedOperationException(); }

    default MetroRouter getRouter(Location loc) { throw new UnsupportedOperationException(); }

    default void delStation(MetroStation s) { throw new UnsupportedOperationException(); }

    default void delRoute(UUID uuid) { throw new UnsupportedOperationException(); }

    default void delRouter(MetroRouter router) { throw new UnsupportedOperationException(); }

    default void close() { throw new UnsupportedOperationException(); }
}
