package com.github.xaxys.metro.integration.worldedit;

import java.util.Objects;

import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.extent.AbstractDelegateExtent;
import com.sk89q.worldedit.extent.Extent;
import com.sk89q.worldedit.function.operation.Operation;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.world.block.BlockStateHolder;

/**
 * Lightweight WorldEdit {@link AbstractDelegateExtent} forwarding every {@code setBlock} through
 * {@link WorldEditSessionTracker} for O(1) Metro block tracking and optional sign protection.
 */
final class MetroWorldEditExtent extends AbstractDelegateExtent {

    private final WorldEditSessionTracker tracker;

    MetroWorldEditExtent(Extent extent, WorldEditSessionTracker tracker) {
        super(extent);
        this.tracker = Objects.requireNonNull(tracker, "tracker");
    }

    @Override
    public <T extends BlockStateHolder<T>> boolean setBlock(BlockVector3 position, T block)
            throws WorldEditException {
        if (position != null && !tracker.onSetBlock(position.getBlockX(), position.getBlockY(), position.getBlockZ())) {
            return false;
        }
        return super.setBlock(position, block);
    }

    @Override
    protected Operation commitBefore() {
        tracker.onCommit();
        return super.commitBefore();
    }
}
