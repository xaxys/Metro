package com.github.xaxys.metro.compat;

import com.github.xaxys.metro.compat.reflect.SemanticVersion;
import com.github.xaxys.metro.compat.reflect.ServerEnvironment;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * Binary-safe sound playback across MC 1.11.2 through 26.x.
 *
 * <p>Uses only the string-key {@code playSound(Location, String, float, float)} overloads and never
 * references {@code org.bukkit.Sound}, which changed from an enum to an interface in MC 1.21.3.
 * Maps the station bell sound key cleanly by Minecraft version:</p>
 * <ul>
 *   <li>{@code >= 1.13.0}: {@value #BELL_SOUND_MODERN}</li>
 *   <li>{@code 1.12.0 .. 1.12.99}: {@value #BELL_SOUND_1_12}</li>
 *   <li>{@code < 1.12.0} (MC 1.11.2): {@value #BELL_SOUND_LEGACY}</li>
 * </ul>
 * <p>Iron door sounds ({@code block.iron_door.open} / {@code block.iron_door.close}) are identical
 * from MC 1.11.2 through 26.x and pass through unchanged.</p>
 */
public final class SoundCompat {

    public static final String BELL_SOUND_MODERN = "block.note_block.bell";
    public static final String BELL_SOUND_1_12 = "block.note.bell";
    public static final String BELL_SOUND_LEGACY = "block.note.pling";

    private static final String MINECRAFT_BELL_SOUND_MODERN = "minecraft:" + BELL_SOUND_MODERN;
    private static final SemanticVersion V1_13 = SemanticVersion.of(1, 13, 0);
    private static final SemanticVersion V1_12 = SemanticVersion.of(1, 12, 0);

    private final String bellSoundKey;

    /** Creates a default instance using modern (1.13+) sound keys. */
    public SoundCompat() {
        this((SemanticVersion) null);
    }

    /** Creates a version-aware instance from the detected {@link ServerEnvironment}. */
    public SoundCompat(ServerEnvironment environment) {
        this(environment == null ? null : environment.minecraftVersion().orElse(null));
    }

    /** Creates a version-aware instance for the given Minecraft {@link SemanticVersion}. */
    public SoundCompat(SemanticVersion minecraftVersion) {
        this.bellSoundKey = resolveBellSoundKey(minecraftVersion);
    }

    /** Resolves the Minecraft version-appropriate station bell sound key. */
    public static String resolveBellSoundKey(SemanticVersion minecraftVersion) {
        if (minecraftVersion == null || minecraftVersion.compareTo(V1_13) >= 0) {
            return BELL_SOUND_MODERN;
        }
        if (minecraftVersion.compareTo(V1_12) >= 0) {
            return BELL_SOUND_1_12;
        }
        return BELL_SOUND_LEGACY;
    }

    /** Returns the resolved bell sound key for this server version. */
    public String bellSoundKey() {
        return bellSoundKey;
    }

    /**
     * Translates a canonical sound key for the running Minecraft version (mapping
     * {@value #BELL_SOUND_MODERN} to {@value #BELL_SOUND_1_12} on 1.12.x and
     * {@value #BELL_SOUND_LEGACY} on &lt; 1.12.0; all other keys pass through unchanged).
     */
    public String resolveSoundKey(String soundKey) {
        if (soundKey == null) {
            return null;
        }
        if (BELL_SOUND_MODERN.equals(soundKey) || MINECRAFT_BELL_SOUND_MODERN.equals(soundKey)) {
            return bellSoundKey;
        }
        return soundKey;
    }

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
        player.playSound(location, resolveSoundKey(soundKey), volume, pitch);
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
        player.playSound(player.getLocation(), resolveSoundKey(soundKey), volume, pitch);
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
        world.playSound(location, resolveSoundKey(soundKey), volume, pitch);
    }

    private static boolean isEmpty(String value) {
        return value == null || value.trim().isEmpty();
    }
}
