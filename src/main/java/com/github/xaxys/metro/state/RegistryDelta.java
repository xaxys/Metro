package com.github.xaxys.metro.state;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;

/**
 * Immutable batch of entity puts, entity removals, and sign-refresh hints produced by a pure
 * {@link MetroRegistry} mutation helper.
 * <p>
 * The service layer converts {@code put*} and {@code removed*} into one atomic storage batch,
 * re-renders {@link #signRefreshPlatforms()} and {@link #signRefreshRouters()}, and clears/unwaxes
 * signs of {@link #removedPlatforms()} and {@link #removedRouters()}.
 */
public final class RegistryDelta {

    private static final RegistryDelta EMPTY = new Builder().build();

    private final List<MetroLine> putLines;
    private final List<MetroStation> putStations;
    private final List<MetroPlatform> putPlatforms;
    private final List<MetroRouter> putRouters;
    private final List<MetroLine> removedLines;
    private final List<MetroStation> removedStations;
    private final List<MetroPlatform> removedPlatforms;
    private final List<MetroRouter> removedRouters;
    private final List<MetroPlatform> signRefreshPlatforms;
    private final List<MetroRouter> signRefreshRouters;

    private RegistryDelta(Builder builder) {
        this.putLines = freeze(builder.putLines);
        this.putStations = freeze(builder.putStations);
        this.putPlatforms = freeze(builder.putPlatforms);
        this.putRouters = freeze(builder.putRouters);
        this.removedLines = freeze(builder.removedLines);
        this.removedStations = freeze(builder.removedStations);
        this.removedPlatforms = freeze(builder.removedPlatforms);
        this.removedRouters = freeze(builder.removedRouters);
        this.signRefreshPlatforms = freeze(builder.signRefreshPlatforms);
        this.signRefreshRouters = freeze(builder.signRefreshRouters);
    }

    private static <T> List<T> freeze(Map<UUID, T> map) {
        if (map.isEmpty()) {
            return Collections.emptyList();
        }
        return Collections.unmodifiableList(new ArrayList<T>(map.values()));
    }

    public static RegistryDelta empty() {
        return EMPTY;
    }

    public static Builder builder() {
        return new Builder();
    }

    public List<MetroLine> putLines() {
        return putLines;
    }

    public List<MetroStation> putStations() {
        return putStations;
    }

    public List<MetroPlatform> putPlatforms() {
        return putPlatforms;
    }

    public List<MetroRouter> putRouters() {
        return putRouters;
    }

    public List<MetroLine> removedLines() {
        return removedLines;
    }

    public List<MetroStation> removedStations() {
        return removedStations;
    }

    public List<MetroPlatform> removedPlatforms() {
        return removedPlatforms;
    }

    public List<MetroRouter> removedRouters() {
        return removedRouters;
    }

    /**
     * Platforms that still exist in the new state and whose signs need re-rendering
     * (newly created, selected destination changed, or parent station index shifted).
     */
    public List<MetroPlatform> signRefreshPlatforms() {
        return signRefreshPlatforms;
    }

    /**
     * Routers that still exist in the new state and whose signs need re-rendering
     * (newly created or rule rows shifted/updated).
     */
    public List<MetroRouter> signRefreshRouters() {
        return signRefreshRouters;
    }

    public boolean isEmpty() {
        return putLines.isEmpty()
                && putStations.isEmpty()
                && putPlatforms.isEmpty()
                && putRouters.isEmpty()
                && removedLines.isEmpty()
                && removedStations.isEmpty()
                && removedPlatforms.isEmpty()
                && removedRouters.isEmpty();
    }

    public static final class Builder {
        private final Map<UUID, MetroLine> putLines = new LinkedHashMap<UUID, MetroLine>();
        private final Map<UUID, MetroStation> putStations = new LinkedHashMap<UUID, MetroStation>();
        private final Map<UUID, MetroPlatform> putPlatforms = new LinkedHashMap<UUID, MetroPlatform>();
        private final Map<UUID, MetroRouter> putRouters = new LinkedHashMap<UUID, MetroRouter>();
        private final Map<UUID, MetroLine> removedLines = new LinkedHashMap<UUID, MetroLine>();
        private final Map<UUID, MetroStation> removedStations = new LinkedHashMap<UUID, MetroStation>();
        private final Map<UUID, MetroPlatform> removedPlatforms = new LinkedHashMap<UUID, MetroPlatform>();
        private final Map<UUID, MetroRouter> removedRouters = new LinkedHashMap<UUID, MetroRouter>();
        private final Map<UUID, MetroPlatform> signRefreshPlatforms = new LinkedHashMap<UUID, MetroPlatform>();
        private final Map<UUID, MetroRouter> signRefreshRouters = new LinkedHashMap<UUID, MetroRouter>();

        Builder() {
        }

        public Builder putLine(MetroLine line) {
            putLines.put(line.id(), line);
            return this;
        }

        public Builder putStation(MetroStation station) {
            putStations.put(station.id(), station);
            return this;
        }

        public Builder putPlatform(MetroPlatform platform) {
            putPlatforms.put(platform.id(), platform);
            return this;
        }

        public Builder putRouter(MetroRouter router) {
            putRouters.put(router.id(), router);
            return this;
        }

        public Builder removeLine(MetroLine line) {
            removedLines.put(line.id(), line);
            return this;
        }

        public Builder removeStation(MetroStation station) {
            removedStations.put(station.id(), station);
            return this;
        }

        public Builder removePlatform(MetroPlatform platform) {
            removedPlatforms.put(platform.id(), platform);
            return this;
        }

        public Builder removeRouter(MetroRouter router) {
            removedRouters.put(router.id(), router);
            return this;
        }

        public Builder refreshPlatformSign(MetroPlatform platform) {
            signRefreshPlatforms.put(platform.id(), platform);
            return this;
        }

        public Builder refreshRouterSign(MetroRouter router) {
            signRefreshRouters.put(router.id(), router);
            return this;
        }

        public RegistryDelta build() {
            return new RegistryDelta(this);
        }
    }
}
