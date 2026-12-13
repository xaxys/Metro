package com.github.xaxys.metro.integration.protection;

import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * SPI implemented by each optional region-protection plugin hook.
 * <p>
 * Implementations must be isolated in their own class, loaded only after confirming their target
 * plugin is enabled, and resolve reflective handles once during initialization rather than per call.
 */
public interface ProtectionHook {

    /**
     * Human/log name of this hook (typically the target plugin name).
     */
    String name();

    /**
     * Target Bukkit plugin name, or {@code null} for built-in probes not tied to a plugin.
     */
    default String pluginName() {
        return name();
    }

    /**
     * Checks whether {@code player} may perform {@code action} at {@code location}.
     */
    boolean allows(Player player, ProtectionAction action, Location location);

    /**
     * Checks whether {@code player} may enter the region containing {@code location}
     * (for example Residence {@code move} or WorldGuard {@code entry}).
     */
    default boolean canEnter(Player player, Location location) {
        return allows(player, ProtectionAction.ENTER_REGION, location);
    }

    /**
     * Checks whether this protection plugin delegates Metro line administration to {@code player}
     * at the line's anchor location (station 0, first platform).
     */
    default boolean hasLineAdminDelegation(Player player, Location anchorLocation) {
        return false;
    }

    /**
     * Releases any resources held by this hook on disable or reload.
     */
    default void close() {
    }
}
