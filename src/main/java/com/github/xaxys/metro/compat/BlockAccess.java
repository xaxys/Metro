package com.github.xaxys.metro.compat;

import com.github.xaxys.metro.compat.reflect.Reflect;
import com.github.xaxys.metro.compat.reflect.ReflectException;
import com.github.xaxys.metro.compat.reflect.VersionedDispatcher;
import com.github.xaxys.metro.model.RailShape;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.List;
import java.util.Optional;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;

/**
 * Version-independent access to Bukkit block-state operations across MC 1.11.2 through 26.x.
 *
 * <p>On MC 1.13+ this binds to {@code ModernBlockAccess} ({@code org.bukkit.block.data.*}) after
 * probing for {@value #BLOCK_DATA_CLASS}. On MC 1.11.2 - 1.12.x it binds to
 * {@code LegacyBlockAccess} (compiled in the {@code v1_12} source set against 1.12.2 API, using
 * legacy rail/sign/lever metadata bytes and {@code Block#getData/setData(byte, boolean)}).</p>
 */
public interface BlockAccess {

    String BLOCK_DATA_CLASS = "org.bukkit.block.data.BlockData";
    String MODERN_CLASS = "com.github.xaxys.metro.compat.ModernBlockAccess";
    String LEGACY_CLASS = "com.github.xaxys.metro.compat.v1_12.LegacyBlockAccess";
    String LEGACY_STATE_PREFIX = "legacy:";

    // -------------------------------------------------------------------------
    // Rail operations
    // -------------------------------------------------------------------------

    boolean isRail(Material material);

    boolean isRail(Block block);

    boolean isRegularRail(Material material);

    boolean isRegularRail(Block block);

    boolean isPoweredRail(Material material);

    boolean isPoweredRail(Block block);

    /** Returns true when {@code block} is a powered, detector, or activator rail with its powered bit set. */
    boolean isRedstoneRailPowered(Block block);

    /** Returns true when {@code block} is a {@code POWERED_RAIL} that is currently lit/powered. */
    boolean isPoweredRailLit(Block block);

    /** Reads the current {@link RailShape} of a rail block, or empty if not a rail. */
    Optional<RailShape> getRailShape(Block block);

    /** Sets the shape of a rail block, rejecting shapes unsupported by that rail type. */
    boolean setRailShape(Block block, RailShape shape, boolean applyPhysics);

    /** Sets the shape of a rail block without applying neighbour physics. */
    default boolean setRailShape(Block block, RailShape shape) {
        return setRailShape(block, shape, false);
    }

    // -------------------------------------------------------------------------
    // Sign operations
    // -------------------------------------------------------------------------

    boolean isWallSign(Block block);

    boolean isStandingSign(Block block);

    boolean isHangingSign(Block block);

    boolean isCeilingHangingSign(Block block);

    /** Returns the outward facing direction of a directional sign (wall sign or wall hanging sign). */
    Optional<BlockFace> getWallSignFacing(Block block);

    /** Returns the rotation facing of a rotatable sign (ceiling hanging sign or standing sign post). */
    Optional<BlockFace> getRotatableFacing(Block block);

    /** Returns the support block behind a wall sign without force-loading unloaded chunks. */
    Optional<Block> getWallSignSupportBlock(Block signBlock);

    /** Returns all wall signs attached directly to {@code supportBlock} in loaded chunks. */
    List<Block> getAttachedWallSigns(Block supportBlock);

    // -------------------------------------------------------------------------
    // Lever / Redstone operations
    // -------------------------------------------------------------------------

    boolean isLever(Block block);

    boolean isLeverPowered(Block block);

    /**
     * Updates a lever's powered state and triggers neighbour/support-block redstone physics
     * without force-loading unloaded chunks.
     *
     * @return {@code true} when {@code block} is a valid lever
     */
    boolean setLeverPowered(Block block, boolean powered);

    // -------------------------------------------------------------------------
    // Block snapshot / restore (ScreenDoor / OpenDoorRecord)
    // -------------------------------------------------------------------------

    /**
     * Serializes {@code block}'s current state into a crash-safe persistent string:
     * {@code BlockData#getAsString()} on 1.13+, or {@code "legacy:<MATERIAL>:<DATA>"} on 1.11.2 - 1.12.x.
     */
    String serializeBlockState(Block block);

    /**
     * Restores {@code block} without physics from either a modern {@code BlockData} string or a
     * {@code "legacy:<MATERIAL>:<DATA>"} string.
     *
     * @return {@code true} if restored successfully
     */
    boolean restoreBlockState(Block block, String serialized);

    // -------------------------------------------------------------------------
    // Material helpers
    // -------------------------------------------------------------------------

    default boolean isItemMaterial(Material material) {
        return BlockCompat.isItemMaterial(material);
    }

    default Material resolveMaterial(String... candidates) {
        return BlockCompat.resolveMaterial(candidates);
    }

    // -------------------------------------------------------------------------
    // Dispatcher factories
    // -------------------------------------------------------------------------

    static VersionedDispatcher<BlockAccess> createDispatcher() {
        return createDispatcher(null);
    }

    static VersionedDispatcher<BlockAccess> createDispatcher(final Server server) {
        return VersionedDispatcher.<BlockAccess>builder("block-access")
                .candidate("modern-v1_13")
                .requireClass(BLOCK_DATA_CLASS)
                .factory(() -> instantiateModern(server))
                .add()
                .candidate("legacy-v1_12")
                .implementationClass(LEGACY_CLASS, BlockAccess.class)
                .add()
                .build();
    }

    static BlockAccess instantiateModern(Server server) {
        ClassLoader loader = BlockAccess.class.getClassLoader();
        if (loader == null) {
            loader = Reflect.class.getClassLoader();
        }
        Class<?> cls;
        try {
            cls = Class.forName(MODERN_CLASS, true, loader);
        } catch (ClassNotFoundException missing) {
            throw new ReflectException("compat.reflect.class-missing", missing);
        }
        if (!BlockAccess.class.isAssignableFrom(cls)) {
            throw new ReflectException("compat.reflect.class-type", null);
        }
        try {
            if (server != null) {
                Constructor<?> ctor = cls.getConstructor(Server.class);
                return BlockAccess.class.cast(ctor.newInstance(server));
            }
            Constructor<?> ctor = cls.getConstructor();
            return BlockAccess.class.cast(ctor.newInstance());
        } catch (NoSuchMethodException | InstantiationException | IllegalAccessException failure) {
            throw new ReflectException("compat.reflect.instantiate", failure);
        } catch (InvocationTargetException thrown) {
            Throwable cause = thrown.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw new ReflectException("compat.reflect.target", cause);
        }
    }
}
