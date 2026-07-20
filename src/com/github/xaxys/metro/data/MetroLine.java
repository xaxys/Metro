package com.github.xaxys.metro.data;

import java.io.Serializable;
import java.util.function.Consumer;

public interface MetroLine extends Serializable {

    enum LineMode {
        Normal,
        Loop,
        OneWay
    }

    default int stationSize() { throw new UnsupportedOperationException(); }

    default int routerSize() { throw new UnsupportedOperationException(); }

    default void clear() { throw new UnsupportedOperationException(); }

    default void addRouter(MetroRouter r) { throw new UnsupportedOperationException(); }

    default boolean addStation(MetroStation s) { throw new UnsupportedOperationException(); }

    default void addStation(int index, MetroStation s) { throw new UnsupportedOperationException(); }

    default boolean delRouter(MetroRouter router) { throw new UnsupportedOperationException(); }

    default int delStation(Object o) { throw new UnsupportedOperationException(); }

    default Position getStationPos(int index) { throw new UnsupportedOperationException(); }

    default int getStationIndex(Position pos) { throw new UnsupportedOperationException(); }

    default void forEachStationPos(Consumer<? super Position> consumer) { throw new UnsupportedOperationException(); }

    default void forEachRouterPos(Consumer<? super Position> consumer) { throw new UnsupportedOperationException(); }

    // do something on load data
    // e.g. complete fields after deserialization.
    @Deprecated(since = "v1.5.0")
    default void onLoad() { throw new UnsupportedOperationException(); }

    // do something on flush data
    // e.g. update index of destination for all stations in this line.
    @Deprecated(since = "v1.5.0")
    default void onFlush() { throw new UnsupportedOperationException(); }

    default String getName() { throw new UnsupportedOperationException(); }

    default double getSpeed() { throw new UnsupportedOperationException(); }

    default void setSpeed(double speed) { throw new UnsupportedOperationException(); }

    default LineMode getMode() { throw new UnsupportedOperationException(); }

    default void setMode(LineMode mode) { throw new UnsupportedOperationException(); }
}
