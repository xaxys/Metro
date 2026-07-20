package com.github.xaxys.metro.data;

import java.io.Serializable;
import java.util.function.Consumer;
import java.util.function.Function;

public interface MetroStation extends Serializable {

    default String getLineName() { throw new UnsupportedOperationException(); }
    default String getName() { throw new UnsupportedOperationException(); }

    default Direction getDirection() { throw new UnsupportedOperationException(); }

    default Position getPosition() { throw new UnsupportedOperationException(); }

    default MetroLine getLine() { throw new UnsupportedOperationException(); }

    default MetroStation getDestination() { throw new UnsupportedOperationException(); }

    default void onLoad(MetroLine line, Function<Position, MetroStation> stationGetter) { throw new UnsupportedOperationException(); }

    default void onFlush() { throw new UnsupportedOperationException(); }

    default boolean setDirection(String s) { throw new UnsupportedOperationException(); }

    default void setDestination(MetroStation s) { throw new UnsupportedOperationException(); }

    default void setIndex(int n) { throw new UnsupportedOperationException(); }

    default int getIndex() { throw new UnsupportedOperationException(); }

    // spawn a cart near the station
    // return false if there is a unused cart spawned by this station nearby
    default boolean spawnCart() { throw new UnsupportedOperationException(); }

    // check and repair the sign block
    default void repair() { throw new UnsupportedOperationException(); }
}
