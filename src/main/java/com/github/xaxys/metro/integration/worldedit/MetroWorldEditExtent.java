package com.github.xaxys.metro.integration.worldedit;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Objects;

import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.extent.AbstractDelegateExtent;
import com.sk89q.worldedit.extent.Extent;
import com.sk89q.worldedit.function.operation.Operation;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.world.block.BlockStateHolder;

/**
 * Lightweight WorldEdit / FAWE 2.x {@link AbstractDelegateExtent} forwarding both
 * {@code setBlock(BlockVector3, T)} and FAWE 2.x's {@code setBlock(int, int, int, T)} through
 * {@link WorldEditSessionTracker} for O(1) Metro/PSD block tracking and optional protection.
 */
final class MetroWorldEditExtent extends AbstractDelegateExtent {

    private final WorldEditSessionTracker tracker;
    private final Method delegateIntSetBlock;

    MetroWorldEditExtent(Extent extent, WorldEditSessionTracker tracker) {
        super(extent);
        this.tracker = Objects.requireNonNull(tracker, "tracker");
        this.delegateIntSetBlock = findIntSetBlockMethod(extent);
    }

    @Override
    public <T extends BlockStateHolder<T>> boolean setBlock(BlockVector3 position, T block)
            throws WorldEditException {
        if (position != null
                && !tracker.onSetBlock(position.getBlockX(), position.getBlockY(), position.getBlockZ())) {
            return false;
        }
        return getExtent().setBlock(position, block);
    }

    /**
     * FAWE 2.x 3-int {@code setBlock} compatibility overload (intentionally without
     * {@code @Override} so compilation stays compatible with upstream {@code worldedit-core:7.2.15}).
     */
    public <T extends BlockStateHolder<T>> boolean setBlock(int x, int y, int z, T block)
            throws WorldEditException {
        if (!tracker.onSetBlock(x, y, z)) {
            return false;
        }
        if (delegateIntSetBlock != null) {
            try {
                Object result = delegateIntSetBlock.invoke(
                        getExtent(), Integer.valueOf(x), Integer.valueOf(y), Integer.valueOf(z), block);
                return Boolean.TRUE.equals(result);
            } catch (InvocationTargetException ex) {
                Throwable cause = ex.getCause();
                if (cause instanceof WorldEditException) {
                    throw (WorldEditException) cause;
                }
                if (cause instanceof RuntimeException) {
                    throw (RuntimeException) cause;
                }
                if (cause instanceof Error) {
                    throw (Error) cause;
                }
                return getExtent().setBlock(BlockVector3.at(x, y, z), block);
            } catch (IllegalAccessException | IllegalArgumentException ignored) {
                // Fall back to standard BlockVector3 delegation below.
            }
        }
        return getExtent().setBlock(BlockVector3.at(x, y, z), block);
    }

    @Override
    protected Operation commitBefore() {
        tracker.onCommit();
        return super.commitBefore();
    }

    private static Method findIntSetBlockMethod(Extent extent) {
        if (extent == null) {
            return null;
        }
        try {
            return Extent.class.getMethod("setBlock", int.class, int.class, int.class, BlockStateHolder.class);
        } catch (NoSuchMethodException | SecurityException | LinkageError ignored) {
            // Upstream worldedit-core 7.2.15 Extent does not declare 3-int setBlock; check runtime class.
        }
        try {
            return extent.getClass().getMethod("setBlock", int.class, int.class, int.class, BlockStateHolder.class);
        } catch (NoSuchMethodException | SecurityException | LinkageError ignored) {
            return null;
        }
    }
}
