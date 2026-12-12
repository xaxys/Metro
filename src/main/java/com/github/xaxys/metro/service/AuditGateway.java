package com.github.xaxys.metro.service;

import org.bukkit.Location;
import org.bukkit.block.BlockState;

/**
 * Decoupled SPI for optional audit-logging integrations (such as CoreProtect).
 *
 * <p>Defaults to {@link #NOOP} until an audit hook is wired.
 */
public interface AuditGateway {

    /**
     * Default no-op implementation used when no audit plugin is active.
     */
    AuditGateway NOOP = new AuditGateway() {
        @Override
        public void logSignEdit(String actor, BlockState oldState, BlockState newState) {
        }

        @Override
        public void logSignRemoval(String actor, BlockState oldState) {
        }

        @Override
        public void logCartSpawn(String playerName, Location signLocation) {
        }
    };

    /**
     * Records a plugin-managed sign edit with before and after snapshots.
     *
     * @param actor player name or configured system actor (for example {@code #metro})
     * @param oldState block state snapshot before the edit (may be {@code null})
     * @param newState block state snapshot after the edit (may be {@code null})
     */
    void logSignEdit(String actor, BlockState oldState, BlockState newState);

    /**
     * Records a plugin-managed sign removal.
     *
     * @param actor player name or configured system actor
     * @param oldState block state snapshot before removal
     */
    void logSignRemoval(String actor, BlockState oldState);

    /**
     * Records a player spawning a metro cart from a platform sign.
     *
     * @param playerName player name
     * @param signLocation platform sign location
     */
    void logCartSpawn(String playerName, Location signLocation);
}
