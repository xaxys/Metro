package com.github.xaxys.metro.service;

import java.util.Objects;
import java.util.UUID;

import org.bukkit.Server;
import org.bukkit.World;

/**
 * Indirection for resolving Bukkit {@link World} instances by UUID without depending on static
 * {@code Bukkit.getServer()} lookups.
 */
@FunctionalInterface
public interface WorldLookup {

    /**
     * Returns the loaded world with the given UUID, or {@code null} if not loaded.
     *
     * @param worldId world UUID
     * @return loaded world or {@code null}
     */
    World getWorld(UUID worldId);

    /**
     * Returns the world's display name if loaded, otherwise the UUID string.
     *
     * @param worldId world UUID
     * @return non-null display name
     */
    default String worldName(UUID worldId) {
        if (worldId == null) {
            return "";
        }
        World world = getWorld(worldId);
        return world != null ? world.getName() : worldId.toString();
    }

    /**
     * Adapts a live Bukkit {@link Server}.
     *
     * @param server Bukkit server
     * @return lookup backed by {@link Server#getWorld(UUID)}
     */
    static WorldLookup fromServer(final Server server) {
        Objects.requireNonNull(server, "server");
        return new WorldLookup() {
            @Override
            public World getWorld(UUID worldId) {
                return worldId == null ? null : server.getWorld(worldId);
            }
        };
    }
}
