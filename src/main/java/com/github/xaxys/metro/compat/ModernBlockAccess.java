package com.github.xaxys.metro.compat;

import com.github.xaxys.metro.model.RailShape;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Dispenser;
import org.bukkit.block.Dropper;
import org.bukkit.block.data.AnaloguePowerable;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Lightable;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.Powerable;
import org.bukkit.block.data.Rail;
import org.bukkit.block.data.Rotatable;
import org.bukkit.block.data.type.Comparator;
import org.bukkit.block.data.type.Door;
import org.bukkit.block.data.type.Gate;
import org.bukkit.block.data.type.Hopper;
import org.bukkit.block.data.type.NoteBlock;
import org.bukkit.block.data.type.RedstoneRail;
import org.bukkit.block.data.type.Repeater;
import org.bukkit.block.data.type.Switch;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.entity.Player;

/**
 * {@link BlockAccess} implementation for MC 1.13 through 26.x backed by {@code org.bukkit.block.data.*}.
 *
 * <p>Loaded reflectively via {@link BlockAccess#createDispatcher(Server)} only after probing for
 * {@code org.bukkit.block.data.BlockData}; never loaded on MC 1.11.2 - 1.12.x servers.</p>
 */
public final class ModernBlockAccess implements BlockAccess {

    private static final BlockFace[] HORIZONTAL_FACES = {
        BlockFace.NORTH,
        BlockFace.SOUTH,
        BlockFace.EAST,
        BlockFace.WEST
    };

    private static final String[] LEGACY_DYE_COLORS = {
        "WHITE",
        "ORANGE",
        "MAGENTA",
        "LIGHT_BLUE",
        "YELLOW",
        "LIME",
        "PINK",
        "GRAY",
        "LIGHT_GRAY",
        "CYAN",
        "PURPLE",
        "BLUE",
        "BROWN",
        "GREEN",
        "RED",
        "BLACK"
    };

    private final Function<String, BlockData> blockDataParser;

    public ModernBlockAccess() {
        this((Server) null);
    }

    public ModernBlockAccess(final Server server) {
        this(server != null ? server::createBlockData : Bukkit::createBlockData);
    }

    public ModernBlockAccess(Function<String, BlockData> blockDataParser) {
        this.blockDataParser = Objects.requireNonNull(blockDataParser, "blockDataParser");
    }

    // -------------------------------------------------------------------------
    // Rail operations
    // -------------------------------------------------------------------------

    @Override
    public boolean isRail(Material material) {
        return material != null && BlockCompat.isRailMaterialName(material.name());
    }

    @Override
    public boolean isRail(Block block) {
        return block != null && isRail(block.getType());
    }

    @Override
    public boolean isRegularRail(Material material) {
        return material != null && BlockCompat.isRegularRailMaterialName(material.name());
    }

    @Override
    public boolean isRegularRail(Block block) {
        return block != null && isRegularRail(block.getType());
    }

    @Override
    public boolean isPoweredRail(Material material) {
        return material != null && BlockCompat.isPoweredRailMaterialName(material.name());
    }

    @Override
    public boolean isPoweredRail(Block block) {
        return block != null && isPoweredRail(block.getType());
    }

    @Override
    public boolean isRedstoneRailPowered(Block block) {
        if (block == null) {
            return false;
        }
        BlockData data = block.getBlockData();
        return data instanceof RedstoneRail && ((RedstoneRail) data).isPowered();
    }

    @Override
    public boolean isPoweredRailLit(Block block) {
        return isPoweredRail(block) && isRedstoneRailPowered(block);
    }

    @Override
    public Optional<RailShape> getRailShape(Block block) {
        if (block == null) {
            return Optional.empty();
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof Rail)) {
            return Optional.empty();
        }
        Rail.Shape shape = ((Rail) data).getShape();
        return shape == null ? Optional.empty() : Optional.ofNullable(RailShape.fromName(shape.name()));
    }

    @Override
    public boolean setRailShape(Block block, RailShape shape, boolean applyPhysics) {
        if (block == null || shape == null) {
            return false;
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof Rail)) {
            return false;
        }
        Rail rail = (Rail) data;
        Rail.Shape bukkitShape = toBukkitShape(shape);
        if (bukkitShape == null || !rail.getShapes().contains(bukkitShape)) {
            return false;
        }
        if (rail.getShape() != bukkitShape) {
            rail.setShape(bukkitShape);
            block.setBlockData(rail, applyPhysics);
        }
        return true;
    }

    private static Rail.Shape toBukkitShape(RailShape shape) {
        switch (shape) {
            case NORTH_SOUTH:
                return Rail.Shape.NORTH_SOUTH;
            case EAST_WEST:
                return Rail.Shape.EAST_WEST;
            case ASCENDING_EAST:
                return Rail.Shape.ASCENDING_EAST;
            case ASCENDING_WEST:
                return Rail.Shape.ASCENDING_WEST;
            case ASCENDING_NORTH:
                return Rail.Shape.ASCENDING_NORTH;
            case ASCENDING_SOUTH:
                return Rail.Shape.ASCENDING_SOUTH;
            case SOUTH_EAST:
                return Rail.Shape.SOUTH_EAST;
            case SOUTH_WEST:
                return Rail.Shape.SOUTH_WEST;
            case NORTH_WEST:
                return Rail.Shape.NORTH_WEST;
            case NORTH_EAST:
                return Rail.Shape.NORTH_EAST;
            default:
                return null;
        }
    }

    // -------------------------------------------------------------------------
    // Sign operations
    // -------------------------------------------------------------------------

    @Override
    public boolean isWallSign(Block block) {
        if (block == null || block.getType() == null || !block.getType().isBlock()) {
            return false;
        }
        return BlockCompat.isWallSignMaterialName(block.getType().name());
    }

    @Override
    public boolean isStandingSign(Block block) {
        if (block == null || block.getType() == null || !block.getType().isBlock()) {
            return false;
        }
        return BlockCompat.isStandingSignMaterialName(block.getType().name());
    }

    @Override
    public boolean isHangingSign(Block block) {
        if (block == null || block.getType() == null || !block.getType().isBlock()) {
            return false;
        }
        return BlockCompat.isHangingSignMaterialName(block.getType().name());
    }

    @Override
    public boolean isCeilingHangingSign(Block block) {
        if (block == null || block.getType() == null || !block.getType().isBlock()) {
            return false;
        }
        return BlockCompat.isCeilingHangingSignMaterialName(block.getType().name());
    }

    @Override
    public Optional<BlockFace> getWallSignFacing(Block block) {
        if (block == null) {
            return Optional.empty();
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof Directional)) {
            return Optional.empty();
        }
        return Optional.ofNullable(((Directional) data).getFacing());
    }

    @Override
    public Optional<BlockFace> getRotatableFacing(Block block) {
        if (block == null) {
            return Optional.empty();
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof Rotatable)) {
            return Optional.empty();
        }
        return Optional.ofNullable(((Rotatable) data).getRotation());
    }

    @Override
    public Optional<Block> getWallSignSupportBlock(Block signBlock) {
        if (!isWallSign(signBlock)) {
            return Optional.empty();
        }
        Optional<BlockFace> facing = getWallSignFacing(signBlock);
        if (!facing.isPresent()) {
            return Optional.empty();
        }
        return getRelativeIfLoaded(signBlock, facing.get().getOppositeFace());
    }

    @Override
    public List<Block> getAttachedWallSigns(Block supportBlock) {
        if (supportBlock == null) {
            return Collections.emptyList();
        }
        List<Block> attached = new ArrayList<Block>();
        for (BlockFace face : HORIZONTAL_FACES) {
            Optional<Block> neighbour = getRelativeIfLoaded(supportBlock, face);
            if (!neighbour.isPresent()) {
                continue;
            }
            Block candidate = neighbour.get();
            if (!isWallSign(candidate)) {
                continue;
            }
            Optional<BlockFace> facing = getWallSignFacing(candidate);
            if (facing.isPresent() && facing.get() == face) {
                attached.add(candidate);
            }
        }
        return attached;
    }

    // -------------------------------------------------------------------------
    // Lever / Redstone operations
    // -------------------------------------------------------------------------

    @Override
    public boolean isLever(Block block) {
        return block != null && block.getType() == Material.LEVER;
    }

    @Override
    public boolean isLeverPowered(Block block) {
        if (!isLever(block)) {
            return false;
        }
        BlockData data = block.getBlockData();
        return data instanceof Powerable && ((Powerable) data).isPowered();
    }

    @Override
    public boolean setLeverPowered(Block block, boolean powered) {
        if (!isLever(block)) {
            return false;
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof Powerable)) {
            return false;
        }
        Powerable powerable = (Powerable) data;
        if (powerable.isPowered() != powered) {
            powerable.setPowered(powered);
            block.setBlockData(powerable, true);
            notifyLeverSupportBlock(block, data);
        }
        return true;
    }

    @Override
    public boolean isRedstoneLamp(Block block) {
        return block != null && block.getType() == Material.REDSTONE_LAMP;
    }

    @Override
    public boolean isRedstoneLampLit(Block block) {
        if (!isRedstoneLamp(block)) {
            return false;
        }
        BlockData data = block.getBlockData();
        return data instanceof Lightable && ((Lightable) data).isLit();
    }

    @Override
    public boolean setRedstoneLampLit(Block block, boolean lit) {
        if (!isRedstoneLamp(block)) {
            return false;
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof Lightable)) {
            return false;
        }
        Lightable lightable = (Lightable) data;
        if (lightable.isLit() != lit) {
            lightable.setLit(lit);
            block.setBlockData(lightable, true);
        }
        return true;
    }

    @Override
    public boolean isRedstoneTorchAttachedTo(Block block, BlockFace fromSupportFace) {
        if (block == null || fromSupportFace == null) {
            return false;
        }
        Material type = block.getType();
        if (fromSupportFace == BlockFace.UP) {
            return type == Material.REDSTONE_TORCH;
        }
        if (type != Material.REDSTONE_WALL_TORCH) {
            return false;
        }
        BlockData data = block.getBlockData();
        return data instanceof Directional && ((Directional) data).getFacing() == fromSupportFace;
    }

    @Override
    public boolean setRedstoneTorchLit(Block block, boolean lit) {
        if (block == null) {
            return false;
        }
        Material type = block.getType();
        if (type != Material.REDSTONE_TORCH && type != Material.REDSTONE_WALL_TORCH) {
            return false;
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof Lightable)) {
            return false;
        }
        Lightable lightable = (Lightable) data;
        if (lightable.isLit() != lit) {
            lightable.setLit(lit);
            block.setBlockData(lightable, true);
            notifyBlockPhysics(block, BlockFace.UP);
        }
        return true;
    }

    @Override
    public boolean isRedstoneWire(Block block) {
        return block != null && block.getType() == Material.REDSTONE_WIRE;
    }

    @Override
    public boolean setRedstoneWirePower(Block block, int power) {
        if (!isRedstoneWire(block)) {
            return false;
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof AnaloguePowerable)) {
            return false;
        }
        AnaloguePowerable wire = (AnaloguePowerable) data;
        int clamped = Math.max(0, Math.min(wire.getMaximumPower(), power));
        if (wire.getPower() != clamped) {
            wire.setPower(clamped);
            block.setBlockData(wire, true);
            notifyBlockPhysics(block, BlockFace.DOWN);
        }
        return true;
    }

    @Override
    public boolean isRepeaterDrawingFrom(Block block, BlockFace fromSupportFace) {
        if (block == null || fromSupportFace == null || block.getType() != Material.REPEATER) {
            return false;
        }
        if (fromSupportFace != BlockFace.NORTH
                && fromSupportFace != BlockFace.SOUTH
                && fromSupportFace != BlockFace.EAST
                && fromSupportFace != BlockFace.WEST) {
            return false;
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof Repeater)) {
            return false;
        }
        Repeater repeater = (Repeater) data;
        // In Minecraft/Bukkit, Repeater#getFacing() points from the repeater toward its input block.
        return !repeater.isLocked() && repeater.getFacing() == fromSupportFace.getOppositeFace();
    }

    @Override
    public boolean setRepeaterPowered(Block block, boolean powered) {
        if (block == null || block.getType() != Material.REPEATER) {
            return false;
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof Repeater)) {
            return false;
        }
        Repeater repeater = (Repeater) data;
        if (repeater.isLocked()) {
            return false;
        }
        if (repeater.isPowered() != powered) {
            repeater.setPowered(powered);
            block.setBlockData(repeater, true);
            BlockFace facing = repeater.getFacing();
            if (facing != null) {
                notifyBlockPhysics(block, facing.getOppositeFace());
            }
        }
        return true;
    }

    @Override
    public boolean isComparatorDrawingFrom(Block block, BlockFace fromSupportFace) {
        if (block == null || fromSupportFace == null || block.getType() != Material.COMPARATOR) {
            return false;
        }
        if (fromSupportFace != BlockFace.NORTH
                && fromSupportFace != BlockFace.SOUTH
                && fromSupportFace != BlockFace.EAST
                && fromSupportFace != BlockFace.WEST) {
            return false;
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof Comparator)) {
            return false;
        }
        Comparator comparator = (Comparator) data;
        // Same as Repeater: Directional#getFacing() points from the comparator toward its rear input.
        return comparator.getFacing() == fromSupportFace.getOppositeFace();
    }

    @Override
    public boolean setComparatorOutput(Block block, boolean powered, int outputSignal) {
        if (block == null || block.getType() != Material.COMPARATOR) {
            return false;
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof Comparator)) {
            return false;
        }
        Comparator comparator = (Comparator) data;
        int clamped = powered ? Math.max(0, Math.min(15, outputSignal)) : 0;
        setComparatorEntityOutput(block, clamped);
        boolean changed = comparator.isPowered() != powered;
        if (changed) {
            comparator.setPowered(powered);
            block.setBlockData(comparator, true);
        }
        BlockFace facing = comparator.getFacing();
        if (facing != null) {
            notifyBlockPhysics(block, facing.getOppositeFace());
        }
        return true;
    }

    @Override
    public void reinforceComparatorOutput(Block block, int outputSignal) {
        if (block != null && block.getType() == Material.COMPARATOR) {
            setComparatorEntityOutput(block, Math.max(0, Math.min(15, outputSignal)));
        }
    }

    private static void setComparatorEntityOutput(Block block, int outputSignal) {
        try {
            BlockState state = block.getState();
            if (state == null) {
                return;
            }
            Object entity = invokeOptionalNoArg(state, "getBlockEntity");
            if (entity == null) {
                entity = invokeOptionalNoArg(state, "getTileEntity");
            }
            if (entity == null) {
                return;
            }
            Method setter = findMethodInHierarchy(entity.getClass(), "setOutputSignal", int.class);
            if (setter != null) {
                setter.setAccessible(true);
                setter.invoke(entity, Integer.valueOf(outputSignal));
            }
        } catch (Throwable ignored) {
            // Non-Mojang-mapped or mock server: visual powered state still updates cleanly.
        }
    }

    @Override
    public boolean isCopperBulb(Block block) {
        if (block == null || block.getType() == null) {
            return false;
        }
        String name = block.getType().name();
        if (!name.endsWith("COPPER_BULB")) {
            return false;
        }
        BlockData data = block.getBlockData();
        return data instanceof Lightable && data instanceof Powerable;
    }

    @Override
    public boolean setCopperBulbPowered(Block block, boolean powered, boolean risingEdge) {
        if (!isCopperBulb(block)) {
            return false;
        }
        BlockData data = block.getBlockData();
        Powerable powerable = (Powerable) data;
        Lightable lightable = (Lightable) data;
        boolean changed = false;
        if (powered && risingEdge && !powerable.isPowered()) {
            lightable.setLit(!lightable.isLit());
            changed = true;
        }
        if (powerable.isPowered() != powered) {
            powerable.setPowered(powered);
            changed = true;
        }
        if (changed) {
            block.setBlockData(data, true);
        }
        return true;
    }

    @Override
    public boolean isActivableRedstoneRail(Block block) {
        if (block == null) {
            return false;
        }
        Material type = block.getType();
        return type == Material.POWERED_RAIL || type == Material.ACTIVATOR_RAIL;
    }

    @Override
    public boolean setActivableRedstoneRailPowered(Block block, boolean powered) {
        if (!isActivableRedstoneRail(block)) {
            return false;
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof RedstoneRail)) {
            return false;
        }
        RedstoneRail rail = (RedstoneRail) data;
        if (rail.isPowered() != powered) {
            rail.setPowered(powered);
            block.setBlockData(rail, true);
        }
        return true;
    }

    @Override
    public boolean isRedstoneOpenable(Block block) {
        if (block == null) {
            return false;
        }
        BlockData data = block.getBlockData();
        return data instanceof Door || data instanceof TrapDoor || data instanceof Gate;
    }

    @Override
    public Optional<Block> getDoorPartnerHalf(Block block) {
        if (block == null) {
            return Optional.empty();
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof Door)) {
            return Optional.empty();
        }
        Door door = (Door) data;
        BlockFace offset = door.getHalf() == Bisected.Half.BOTTOM ? BlockFace.UP : BlockFace.DOWN;
        Optional<Block> partner = getRelativeIfLoaded(block, offset);
        if (partner.isPresent() && partner.get().getType() == block.getType()) {
            return partner;
        }
        return Optional.empty();
    }

    @Override
    public boolean setRedstoneOpenablePowered(Block block, boolean powered) {
        if (!isRedstoneOpenable(block)) {
            return false;
        }
        BlockData data = block.getBlockData();
        applyOpenablePowered(block, data, powered);
        if (data instanceof Door) {
            Optional<Block> partner = getDoorPartnerHalf(block);
            if (partner.isPresent()) {
                Block pBlock = partner.get();
                BlockData pData = pBlock.getBlockData();
                if (pData instanceof Door) {
                    applyOpenablePowered(pBlock, pData, powered);
                }
            }
        }
        return true;
    }

    private static void applyOpenablePowered(Block block, BlockData data, boolean powered) {
        boolean changed = false;
        if (data instanceof Openable) {
            Openable openable = (Openable) data;
            if (openable.isOpen() != powered) {
                openable.setOpen(powered);
                changed = true;
            }
        }
        if (data instanceof Powerable) {
            Powerable powerable = (Powerable) data;
            if (powerable.isPowered() != powered) {
                powerable.setPowered(powered);
                changed = true;
            }
        }
        if (changed) {
            block.setBlockData(data, true);
        }
    }

    @Override
    public boolean isNoteBlock(Block block) {
        return block != null && block.getType() == Material.NOTE_BLOCK;
    }

    @Override
    public boolean setNoteBlockPowered(Block block, boolean powered, boolean risingEdge) {
        if (!isNoteBlock(block)) {
            return false;
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof NoteBlock)) {
            return false;
        }
        NoteBlock noteBlock = (NoteBlock) data;
        boolean shouldPlay = powered && risingEdge && !noteBlock.isPowered();
        if (noteBlock.isPowered() != powered) {
            noteBlock.setPowered(powered);
            block.setBlockData(noteBlock, true);
        }
        if (shouldPlay && block.getWorld() != null) {
            Optional<Block> above = getRelativeIfLoaded(block, BlockFace.UP);
            if (!above.isPresent() || above.get().getType() == Material.AIR) {
                Location loc = block.getLocation();
                for (Player player : block.getWorld().getPlayers()) {
                    if (player != null && player.getLocation().distanceSquared(loc) <= 48.0 * 48.0) {
                        player.playNote(loc, noteBlock.getInstrument(), noteBlock.getNote());
                    }
                }
            }
        }
        return true;
    }

    @Override
    public boolean isBell(Block block) {
        return block != null && block.getType() != null && "BELL".equals(block.getType().name());
    }

    @Override
    public boolean setBellPowered(Block block, boolean powered, boolean risingEdge) {
        if (!isBell(block)) {
            return false;
        }
        BlockData data = block.getBlockData();
        boolean wasPowered = false;
        if (data instanceof Powerable) {
            Powerable powerable = (Powerable) data;
            wasPowered = powerable.isPowered();
            if (wasPowered != powered) {
                powerable.setPowered(powered);
                block.setBlockData(powerable, true);
            }
        }
        if (powered && risingEdge && !wasPowered) {
            try {
                BlockState state = block.getState();
                if (state != null) {
                    invokeOptionalNoArg(state, "ring");
                }
            } catch (Throwable ignored) {
                // Pre-1.19.4 Bell#ring() unavailable; powered state still updates cleanly.
            }
        }
        return true;
    }

    @Override
    public boolean isDispenserOrDropper(Block block) {
        if (block == null) {
            return false;
        }
        Material type = block.getType();
        return type == Material.DISPENSER || type == Material.DROPPER;
    }

    @Override
    public boolean triggerDispenserOrDropper(Block block) {
        if (!isDispenserOrDropper(block)) {
            return false;
        }
        BlockState state = block.getState();
        if (state instanceof Dispenser) {
            return ((Dispenser) state).dispense();
        }
        if (state instanceof Dropper) {
            ((Dropper) state).drop();
            return true;
        }
        return false;
    }

    @Override
    public boolean isHopper(Block block) {
        return block != null && block.getType() == Material.HOPPER;
    }

    @Override
    public boolean setHopperLocked(Block block, boolean locked) {
        if (!isHopper(block)) {
            return false;
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof Hopper)) {
            return false;
        }
        Hopper hopper = (Hopper) data;
        boolean desiredEnabled = !locked;
        if (hopper.isEnabled() != desiredEnabled) {
            hopper.setEnabled(desiredEnabled);
            block.setBlockData(hopper, false);
        }
        return true;
    }

    private static Object invokeOptionalNoArg(Object target, String methodName) {
        if (target == null) {
            return null;
        }
        Method m = findMethodInHierarchy(target.getClass(), methodName);
        if (m == null) {
            return null;
        }
        try {
            m.setAccessible(true);
            return m.invoke(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Method findMethodInHierarchy(Class<?> cls, String name, Class<?>... params) {
        for (Class<?> cur = cls; cur != null; cur = cur.getSuperclass()) {
            try {
                return cur.getDeclaredMethod(name, params);
            } catch (NoSuchMethodException ignored) {
                // Keep walking up
            }
        }
        for (Class<?> iface : cls.getInterfaces()) {
            try {
                return iface.getMethod(name, params);
            } catch (NoSuchMethodException ignored) {
                // Keep checking interfaces
            }
        }
        return null;
    }

    private static void notifyBlockPhysics(Block origin, BlockFace face) {
        Optional<Block> targetOpt = getRelativeIfLoaded(origin, face);
        if (!targetOpt.isPresent()) {
            return;
        }
        Block target = targetOpt.get();
        if (target.getType() == Material.AIR) {
            return;
        }
        BlockState state = target.getState();
        if (state != null) {
            state.update(true, true);
        }
        BlockData targetData = target.getBlockData();
        if (targetData != null) {
            target.setBlockData(targetData, true);
        }
    }

    /**
     * Triggers a neighbor redstone/physics update on the solid block a lever is mounted onto,
     * since Spigot's {@code leverBlock.setBlockData(powerable, true)} only notifies direct
     * neighbors of the lever and misses redstone behind the wall.
     */
    private static void notifyLeverSupportBlock(Block leverBlock, BlockData leverData) {
        BlockFace supportFace = resolveLeverSupportFace(leverData);
        if (supportFace == null) {
            return;
        }
        Optional<Block> supportOpt = getRelativeIfLoaded(leverBlock, supportFace);
        if (!supportOpt.isPresent()) {
            return;
        }
        Block support = supportOpt.get();
        if (support.getType() == Material.AIR) {
            return;
        }
        BlockState state = support.getState();
        if (state != null) {
            state.update(true, true);
        }
        BlockData supportData = support.getBlockData();
        if (supportData != null) {
            support.setBlockData(supportData, true);
        }
    }

    private static BlockFace resolveLeverSupportFace(BlockData data) {
        if (data instanceof Switch) {
            Switch sw = (Switch) data;
            Switch.Face face = sw.getFace();
            if (face == Switch.Face.FLOOR) {
                return BlockFace.DOWN;
            }
            if (face == Switch.Face.CEILING) {
                return BlockFace.UP;
            }
            if (face == Switch.Face.WALL) {
                BlockFace facing = sw.getFacing();
                return facing != null ? facing.getOppositeFace() : null;
            }
        }
        if (data instanceof Directional) {
            BlockFace facing = ((Directional) data).getFacing();
            return facing != null ? facing.getOppositeFace() : null;
        }
        return null;
    }

    // -------------------------------------------------------------------------
    // Block snapshot / restore
    // -------------------------------------------------------------------------

    @Override
    public String serializeBlockState(Block block) {
        if (block == null) {
            return null;
        }
        BlockData data = block.getBlockData();
        return data != null ? data.getAsString() : null;
    }

    @Override
    public boolean restoreBlockState(Block block, String serialized) {
        if (block == null || serialized == null || serialized.isEmpty()) {
            return false;
        }
        if (serialized.startsWith(LEGACY_STATE_PREFIX)) {
            return restoreLegacyState(block, serialized);
        }
        BlockData parsed = blockDataParser.apply(serialized);
        if (parsed == null) {
            return false;
        }
        block.setBlockData(parsed, false);
        return true;
    }

    private static boolean restoreLegacyState(Block block, String serialized) {
        String body = serialized.substring(LEGACY_STATE_PREFIX.length());
        int sep = body.lastIndexOf(':');
        if (sep <= 0 || sep >= body.length() - 1) {
            throw new IllegalArgumentException("Malformed legacy block state: " + serialized);
        }
        String matName = body.substring(0, sep).trim().toUpperCase(Locale.ROOT);
        int legacyData = Integer.parseInt(body.substring(sep + 1).trim());
        if (legacyData < 0 || legacyData > 255) {
            throw new IllegalArgumentException("Legacy block data out of range: " + legacyData);
        }
        Material target = mapLegacyMaterialToModern(matName, legacyData);
        if (target == null || !target.isBlock()) {
            return false;
        }
        block.setType(target, false);
        return true;
    }

    static Material mapLegacyMaterialToModern(String legacyMaterialName, int legacyData) {
        if (legacyMaterialName == null || legacyMaterialName.isEmpty()
                || legacyMaterialName.startsWith("LEGACY_")) {
            return null;
        }
        if ("THIN_GLASS".equals(legacyMaterialName)) {
            return BlockCompat.resolveMaterial("GLASS_PANE");
        }
        if ("IRON_FENCE".equals(legacyMaterialName)) {
            return BlockCompat.resolveMaterial("IRON_BARS");
        }
        if ("STAINED_GLASS".equals(legacyMaterialName) || "STAINED_GLASS_PANE".equals(legacyMaterialName)) {
            String color = (legacyData >= 0 && legacyData < LEGACY_DYE_COLORS.length)
                    ? LEGACY_DYE_COLORS[legacyData]
                    : "WHITE";
            return BlockCompat.resolveMaterial(color + "_" + legacyMaterialName);
        }
        return BlockCompat.resolveMaterial(legacyMaterialName);
    }

    private static Optional<Block> getRelativeIfLoaded(Block origin, BlockFace face) {
        if (origin == null || face == null) {
            return Optional.empty();
        }
        World world = origin.getWorld();
        if (world == null) {
            return Optional.empty();
        }
        int nx = origin.getX() + face.getModX();
        int ny = origin.getY() + face.getModY();
        int nz = origin.getZ() + face.getModZ();
        if (!world.isChunkLoaded(nx >> 4, nz >> 4)) {
            return Optional.empty();
        }
        return Optional.of(world.getBlockAt(nx, ny, nz));
    }
}
