package com.github.xaxys.metro.compat;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * Binary-safe sound playback across MC 1.13 through 26.x.
 *
 * <p>Uses only the string-key {@code playSound(Location, String, float, float)} overloads and never
 * references {@code org.bukkit.Sound}, which changed from an enum to an interface in MC 1.21.3.
 */
public final class SoundCompat {

    /**
     * Plays a namespaced sound key (for example {@code block.note_block.bell}) to a single player.
     *
     * @param player recipient player
     * @param location sound origin
     * @param soundKey Minecraft sound key
     * @param volume sound volume
     * @param pitch sound pitch
     */
    public void playSound(Player player, Location location, String soundKey, float volume, float pitch) {
        if (player == null || location == null || isEmpty(soundKey)) {
            return;
        }
        player.playSound(location, soundKey, volume, pitch);
    }

    /**
     * Plays a namespaced sound key to a single player at their current location.
     *
     * @param player recipient player
     * @param soundKey Minecraft sound key
     * @param volume sound volume
     * @param pitch sound pitch
     */
    public void playSound(Player player, String soundKey, float volume, float pitch) {
        if (player == null || isEmpty(soundKey)) {
            return;
        }
        player.playSound(player.getLocation(), soundKey, volume, pitch);
    }

    /**
     * Plays a namespaced sound key to all nearby players in the world at {@code location}.
     *
     * @param location sound origin (must have a non-null world)
     * @param soundKey Minecraft sound key
     * @param volume sound volume
     * @param pitch sound pitch
     */
    public void playSound(Location location, String soundKey, float volume, float pitch) {
        if (location == null || isEmpty(soundKey)) {
            return;
        }
        World world = location.getWorld();
        if (world == null) {
            return;
        }
        world.playSound(location, soundKey, volume, pitch);
    }

    private static boolean isEmpty(String value) {
        return value == null || value.trim().isEmpty();
    }
}
