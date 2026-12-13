package com.github.xaxys.metro.service;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;

/**
 * Decoupled SPI for optional third-party region protection plugins (Residence, WorldGuard,
 * GriefPrevention, Towny, Lands, PlotSquared).
 *
 * <p>Core service and runtime classes depend only on this interface; when no protection hook is
 * wired, {@link #ALLOW_ALL} permits every action.
 */
public interface ProtectionGateway {

    /**
     * Protected Metro player action types.
     */
    enum Action {
        CREATE,
        DESTROY,
        USE
    }

    /**
     * Default allow-all implementation used when protection integrations are absent or disabled.
     */
    ProtectionGateway ALLOW_ALL = new ProtectionGateway() {
        @Override
        public boolean allows(Player player, Action action, Location location) {
            return true;
        }

        @Override
        public boolean canEnter(Player player, Location location) {
            return true;
        }
    };

    /**
     * Checks whether {@code player} may perform {@code action} at {@code location}.
     *
     * @param player acting player
     * @param action Metro action
     * @param location target location
     * @return {@code true} if permitted
     */
    boolean allows(Player player, Action action, Location location);

    /**
     * Checks whether {@code player} may enter/move into {@code location} (used for optional
     * destination pre-checks and stalled-entry protection handling).
     *
     * @param player acting player
     * @param location target location
     * @return {@code true} if entry is permitted
     */
    boolean canEnter(Player player, Location location);

    /**
     * Returns {@code true} when {@code event} is a synthetic protection probe fired by Metro
     * itself (for example {@code GenericEventProbeHook}'s probe event) so Metro listeners ignore
     * it without coupling to the protection module.
     *
     * @param event Bukkit event being inspected
     * @return {@code true} if synthetic probe
     */
    default boolean isSyntheticProbe(Event event) {
        return false;
    }

    /**
     * Checks whether a region protection plugin delegates Metro line administration to
     * {@code player} at the line's anchor location (for example Residence {@code metro-admin} or
     * {@code admin} flag, or Residence ownership).
     *
     * @param player acting player
     * @param anchorLocation anchor location of the line (station 0, first platform)
     * @return {@code true} if delegated line administration is granted
     */
    default boolean hasLineAdminDelegation(Player player, Location anchorLocation) {
        return false;
    }
}
