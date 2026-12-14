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

    boolean isRedstoneLamp(Block block);

    boolean isRedstoneLampLit(Block block);

    /**
     * Updates a redstone lamp's lit state directly, triggering neighbour updates so observers
     * detect state transitions cleanly.
     *
     * @return {@code true} when {@code block} is a valid redstone lamp
     */
    boolean setRedstoneLampLit(Block block, boolean lit);

    /** Returns {@code true} when {@code block} is a redstone torch mounted onto {@code supportFace} (where {@code supportFace} points from the support block toward the torch). */
    boolean isRedstoneTorchAttachedTo(Block block, BlockFace fromSupportFace);

    /** Updates a redstone torch's lit state with redstone physics updates. */
    boolean setRedstoneTorchLit(Block block, boolean lit);

    /** Returns {@code true} when {@code block} is redstone wire (dust). */
    boolean isRedstoneWire(Block block);

    /** Updates redstone wire signal power ({@code 0..15}) with redstone physics updates. */
    boolean setRedstoneWirePower(Block block, int power);

    /** Returns {@code true} when {@code block} is an unlocked redstone repeater whose input faces back toward the support block (output pointing in {@code fromSupportFace}). */
    boolean isRepeaterDrawingFrom(Block block, BlockFace fromSupportFace);

    /** Updates a redstone repeater's powered state and notifies the block in front of it. */
    boolean setRepeaterPowered(Block block, boolean powered);

    /** Returns {@code true} when {@code block} is a redstone comparator whose rear input faces back toward the support block (output pointing in {@code fromSupportFace}). */
    boolean isComparatorDrawingFrom(Block block, BlockFace fromSupportFace);

    /** Updates a redstone comparator's powered state and output signal (0..15) and notifies the block in front of it. */
    boolean setComparatorOutput(Block block, boolean powered, int outputSignal);

    /** Keeps a comparator's underlying tile-entity output signal at {@code outputSignal} during {@code BlockRedstoneEvent}. */
    default void reinforceComparatorOutput(Block block, int outputSignal) {
    }

    /** Returns {@code true} when {@code block} is a copper bulb (MC 1.21+). */
    boolean isCopperBulb(Block block);

    /** Updates a copper bulb's powered state, toggling its lit state on a rising edge. */
    boolean setCopperBulbPowered(Block block, boolean powered, boolean risingEdge);

    /** Returns {@code true} when {@code block} is a powered rail or activator rail (excludes detector rail). */
    boolean isActivableRedstoneRail(Block block);

    /** Updates a powered/activator rail's powered state with physics updates. */
    boolean setActivableRedstoneRailPowered(Block block, boolean powered);

    /** Returns {@code true} when {@code block} is a door, trapdoor, or fence gate. */
    boolean isRedstoneOpenable(Block block);

    /** Returns the other half of a two-block door if {@code block} is a door, otherwise empty. */
    Optional<Block> getDoorPartnerHalf(Block block);

    /** Updates a door (both halves), trapdoor, or fence gate open & powered state with physics updates. */
    boolean setRedstoneOpenablePowered(Block block, boolean powered);

    /** Returns {@code true} when {@code block} is a note block. */
    boolean isNoteBlock(Block block);

    /** Updates a note block's powered state and plays its tuned note on a rising edge. */
    boolean setNoteBlockPowered(Block block, boolean powered, boolean risingEdge);

    /** Returns {@code true} when {@code block} is a bell (MC 1.14+). */
    boolean isBell(Block block);

    /** Updates a bell's powered state and rings it on a rising edge. */
    boolean setBellPowered(Block block, boolean powered, boolean risingEdge);

    /** Returns {@code true} when {@code block} is a dispenser or dropper. */
    boolean isDispenserOrDropper(Block block);

    /** Triggers a dispenser or dropper once on a rising edge. */
    boolean triggerDispenserOrDropper(Block block);

    /** Returns {@code true} when {@code block} is a hopper. */
    boolean isHopper(Block block);

    /** Locks ({@code locked=true}, enabled=false) or unlocks a hopper. */
    boolean setHopperLocked(Block block, boolean locked);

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
