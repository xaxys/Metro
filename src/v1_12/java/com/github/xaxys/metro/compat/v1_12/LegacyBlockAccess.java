package com.github.xaxys.metro.compat.v1_12;

import com.github.xaxys.metro.compat.BlockAccess;
import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.model.RailShape;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Dispenser;
import org.bukkit.block.Dropper;
import org.bukkit.block.NoteBlock;

/**
 * {@link BlockAccess} implementation for MC 1.11.2 - 1.12.x using pre-flattening material constants
 * ({@code RAILS}, {@code SIGN_POST}, {@code WALL_SIGN}, {@code LEVER}) and raw block metadata bytes
 * ({@link Block#getData()} / {@link Block#setData(byte, boolean)}).
 *
 * <p>Compiled in the {@code v1_12} source set against {@code spigot-api:1.12.2-R0.1-SNAPSHOT} and
 * loaded reflectively only when {@code org.bukkit.block.data.BlockData} is absent.</p>
 */
@SuppressWarnings("deprecation")
public final class LegacyBlockAccess implements BlockAccess {

    private static final int POWERED_BIT = 0x08;
    private static final int REDSTONE_RAIL_SHAPE_MASK = 0x07;
    private static final int REGULAR_RAIL_SHAPE_MASK = 0x0F;
    private static final int LEVER_ORIENTATION_MASK = 0x07;

    private static final BlockFace[] HORIZONTAL_FACES = {
        BlockFace.NORTH,
        BlockFace.SOUTH,
        BlockFace.EAST,
        BlockFace.WEST
    };

    private static final BlockFace[] STANDING_SIGN_ROTATIONS = {
        BlockFace.SOUTH,
        BlockFace.SOUTH_SOUTH_WEST,
        BlockFace.SOUTH_WEST,
        BlockFace.WEST_SOUTH_WEST,
        BlockFace.WEST,
        BlockFace.WEST_NORTH_WEST,
        BlockFace.NORTH_WEST,
        BlockFace.NORTH_NORTH_WEST,
        BlockFace.NORTH,
        BlockFace.NORTH_NORTH_EAST,
        BlockFace.NORTH_EAST,
        BlockFace.EAST_NORTH_EAST,
        BlockFace.EAST,
        BlockFace.EAST_SOUTH_EAST,
        BlockFace.SOUTH_EAST,
        BlockFace.SOUTH_SOUTH_EAST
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

    // -------------------------------------------------------------------------
    // Rail operations
    // -------------------------------------------------------------------------

    @Override
    public boolean isRail(Material material) {
        return material == Material.RAILS
                || material == Material.POWERED_RAIL
                || material == Material.DETECTOR_RAIL
                || material == Material.ACTIVATOR_RAIL;
    }

    @Override
    public boolean isRail(Block block) {
        return block != null && isRail(block.getType());
    }

    @Override
    public boolean isRegularRail(Material material) {
        return material == Material.RAILS;
    }

    @Override
    public boolean isRegularRail(Block block) {
        return block != null && block.getType() == Material.RAILS;
    }

    @Override
    public boolean isPoweredRail(Material material) {
        return material == Material.POWERED_RAIL;
    }

    @Override
    public boolean isPoweredRail(Block block) {
        return block != null && block.getType() == Material.POWERED_RAIL;
    }

    private static boolean isRedstoneRail(Material material) {
        return material == Material.POWERED_RAIL
                || material == Material.DETECTOR_RAIL
                || material == Material.ACTIVATOR_RAIL;
    }

    @Override
    public boolean isRedstoneRailPowered(Block block) {
        if (block == null || !isRedstoneRail(block.getType())) {
            return false;
        }
        return (block.getData() & POWERED_BIT) != 0;
    }

    @Override
    public boolean isPoweredRailLit(Block block) {
        return isPoweredRail(block) && (block.getData() & POWERED_BIT) != 0;
    }

    @Override
    public Optional<RailShape> getRailShape(Block block) {
        if (block == null) {
            return Optional.empty();
        }
        Material type = block.getType();
        if (type == Material.RAILS) {
            int code = block.getData() & REGULAR_RAIL_SHAPE_MASK;
            return Optional.ofNullable(RailShape.fromLegacyData(code));
        }
        if (isRedstoneRail(type)) {
            int code = block.getData() & REDSTONE_RAIL_SHAPE_MASK;
            if (code > 5) {
                return Optional.empty();
            }
            return Optional.ofNullable(RailShape.fromLegacyData(code));
        }
        return Optional.empty();
    }

    @Override
    public boolean setRailShape(Block block, RailShape shape, boolean applyPhysics) {
        if (block == null || shape == null) {
            return false;
        }
        Material type = block.getType();
        if (type == Material.RAILS) {
            int currentRaw = block.getData() & 0xFF;
            int desired = shape.legacyData();
            if (currentRaw != desired) {
                block.setData((byte) desired, applyPhysics);
            }
            return true;
        }
        if (isRedstoneRail(type)) {
            if (shape.isCurved()) {
                return false;
            }
            int currentRaw = block.getData() & 0xFF;
            int desired = (currentRaw & POWERED_BIT) | (shape.legacyData() & REDSTONE_RAIL_SHAPE_MASK);
            if (currentRaw != desired) {
                block.setData((byte) desired, applyPhysics);
            }
            return true;
        }
        return false;
    }

    // -------------------------------------------------------------------------
    // Sign operations
    // -------------------------------------------------------------------------

    @Override
    public boolean isWallSign(Block block) {
        return block != null && block.getType() == Material.WALL_SIGN;
    }

    @Override
    public boolean isStandingSign(Block block) {
        return block != null && block.getType() == Material.SIGN_POST;
    }

    @Override
    public boolean isHangingSign(Block block) {
        return false;
    }

    @Override
    public boolean isCeilingHangingSign(Block block) {
        return false;
    }

    @Override
    public Optional<BlockFace> getWallSignFacing(Block block) {
        if (!isWallSign(block)) {
            return Optional.empty();
        }
        return Optional.ofNullable(legacyWallSignFacing(block.getData() & 0xFF));
    }

    @Override
    public Optional<BlockFace> getRotatableFacing(Block block) {
        if (!isStandingSign(block)) {
            return Optional.empty();
        }
        return Optional.ofNullable(legacyStandingSignFacing(block.getData() & 0x0F));
    }

    @Override
    public Optional<Block> getWallSignSupportBlock(Block signBlock) {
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

    /** Maps pre-1.13 {@code WALL_SIGN} metadata bytes ({@code 2..5}) to outward facing {@link BlockFace}. */
    public static BlockFace legacyWallSignFacing(int data) {
        switch (data) {
            case 2:
                return BlockFace.NORTH;
            case 3:
                return BlockFace.SOUTH;
            case 4:
                return BlockFace.WEST;
            case 5:
                return BlockFace.EAST;
            default:
                return null;
        }
    }

    /** Maps pre-1.13 {@code SIGN_POST} metadata bytes ({@code 0..15}) to {@link BlockFace}. */
    public static BlockFace legacyStandingSignFacing(int data) {
        if (data < 0 || data >= STANDING_SIGN_ROTATIONS.length) {
            return null;
        }
        return STANDING_SIGN_ROTATIONS[data];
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
        return isLever(block) && (block.getData() & POWERED_BIT) != 0;
    }

    @Override
    public boolean setLeverPowered(Block block, boolean powered) {
        if (!isLever(block)) {
            return false;
        }
        int raw = block.getData() & 0xFF;
        boolean currentlyPowered = (raw & POWERED_BIT) != 0;
        if (currentlyPowered != powered) {
            byte nextData = (byte) (powered ? (raw | POWERED_BIT) : (raw & ~POWERED_BIT));
            block.setData(nextData, true);
            notifyLeverSupportBlock(block, raw & LEVER_ORIENTATION_MASK);
        }
        return true;
    }

    @Override
    public boolean isRedstoneLamp(Block block) {
        if (block == null) {
            return false;
        }
        Material type = block.getType();
        return type == Material.REDSTONE_LAMP_OFF || type == Material.REDSTONE_LAMP_ON;
    }

    @Override
    public boolean isRedstoneLampLit(Block block) {
        return block != null && block.getType() == Material.REDSTONE_LAMP_ON;
    }

    @Override
    public boolean setRedstoneLampLit(Block block, boolean lit) {
        if (!isRedstoneLamp(block)) {
            return false;
        }
        Material target = lit ? Material.REDSTONE_LAMP_ON : Material.REDSTONE_LAMP_OFF;
        if (block.getType() != target) {
            block.setType(target, true);
        }
        return true;
    }

    @Override
    public boolean isRedstoneTorchAttachedTo(Block block, BlockFace fromSupportFace) {
        if (block == null || fromSupportFace == null) {
            return false;
        }
        Material type = block.getType();
        if (type != Material.REDSTONE_TORCH_OFF && type != Material.REDSTONE_TORCH_ON) {
            return false;
        }
        int data = block.getData() & 0xFF;
        switch (fromSupportFace) {
            case UP:
                return data == 5;
            case EAST:
                return data == 1;
            case WEST:
                return data == 2;
            case SOUTH:
                return data == 3;
            case NORTH:
                return data == 4;
            default:
                return false;
        }
    }

    @Override
    public boolean setRedstoneTorchLit(Block block, boolean lit) {
        if (block == null) {
            return false;
        }
        Material type = block.getType();
        if (type != Material.REDSTONE_TORCH_OFF && type != Material.REDSTONE_TORCH_ON) {
            return false;
        }
        Material target = lit ? Material.REDSTONE_TORCH_ON : Material.REDSTONE_TORCH_OFF;
        if (type != target) {
            byte data = block.getData();
            block.setType(target, false);
            block.setData(data, true);
            notifyLegacyBlockPhysics(block, BlockFace.UP);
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
        byte clamped = (byte) Math.max(0, Math.min(15, power));
        if (block.getData() != clamped) {
            block.setData(clamped, true);
            notifyLegacyBlockPhysics(block, BlockFace.DOWN);
        }
        return true;
    }

    @Override
    public boolean isRepeaterDrawingFrom(Block block, BlockFace fromSupportFace) {
        if (block == null || fromSupportFace == null) {
            return false;
        }
        Material type = block.getType();
        if (type != Material.DIODE_BLOCK_OFF && type != Material.DIODE_BLOCK_ON) {
            return false;
        }
        int orient = block.getData() & 0x03;
        switch (fromSupportFace) {
            case NORTH:
                return orient == 0;
            case EAST:
                return orient == 1;
            case SOUTH:
                return orient == 2;
            case WEST:
                return orient == 3;
            default:
                return false;
        }
    }

    @Override
    public boolean setRepeaterPowered(Block block, boolean powered) {
        if (block == null) {
            return false;
        }
        Material type = block.getType();
        if (type != Material.DIODE_BLOCK_OFF && type != Material.DIODE_BLOCK_ON) {
            return false;
        }
        Material target = powered ? Material.DIODE_BLOCK_ON : Material.DIODE_BLOCK_OFF;
        if (type != target) {
            byte data = block.getData();
            block.setType(target, false);
            block.setData(data, true);
            BlockFace outputFace = legacyRepeaterOutputFace(data & 0x03);
            if (outputFace != null) {
                notifyLegacyBlockPhysics(block, outputFace);
            }
        }
        return true;
    }

    private static void notifyLegacyBlockPhysics(Block origin, BlockFace face) {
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
        target.setData(target.getData(), true);
    }

    private static BlockFace legacyRepeaterOutputFace(int orient) {
        switch (orient & 0x03) {
            case 0:
                return BlockFace.NORTH;
            case 1:
                return BlockFace.EAST;
            case 2:
                return BlockFace.SOUTH;
            case 3:
                return BlockFace.WEST;
            default:
                return null;
        }
    }

    @Override
    public boolean isComparatorDrawingFrom(Block block, BlockFace fromSupportFace) {
        if (block == null || fromSupportFace == null) {
            return false;
        }
        Material type = block.getType();
        if (type != Material.REDSTONE_COMPARATOR_OFF && type != Material.REDSTONE_COMPARATOR_ON) {
            return false;
        }
        return legacyRepeaterOutputFace(block.getData() & 0x03) == fromSupportFace;
    }

    @Override
    public boolean setComparatorOutput(Block block, boolean powered, int outputSignal) {
        if (block == null) {
            return false;
        }
        Material type = block.getType();
        if (type != Material.REDSTONE_COMPARATOR_OFF && type != Material.REDSTONE_COMPARATOR_ON) {
            return false;
        }
        Material target = powered ? Material.REDSTONE_COMPARATOR_ON : Material.REDSTONE_COMPARATOR_OFF;
        byte data = block.getData();
        byte nextData = (byte) (powered ? (data | POWERED_BIT) : (data & ~POWERED_BIT));
        if (type != target || data != nextData) {
            block.setType(target, false);
            block.setData(nextData, true);
            BlockFace outputFace = legacyRepeaterOutputFace(data & 0x03);
            if (outputFace != null) {
                notifyLegacyBlockPhysics(block, outputFace);
            }
        }
        return true;
    }

    @Override
    public boolean isCopperBulb(Block block) {
        return false;
    }

    @Override
    public boolean setCopperBulbPowered(Block block, boolean powered, boolean risingEdge) {
        return false;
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
        int raw = block.getData() & 0xFF;
        boolean cur = (raw & POWERED_BIT) != 0;
        if (cur != powered) {
            byte next = (byte) (powered ? (raw | POWERED_BIT) : (raw & ~POWERED_BIT));
            block.setData(next, true);
        }
        return true;
    }

    @Override
    public boolean isRedstoneOpenable(Block block) {
        if (block == null) {
            return false;
        }
        Material type = block.getType();
        return isLegacyDoor(type) || isLegacyTrapDoor(type) || isLegacyFenceGate(type);
    }

    @Override
    public Optional<Block> getDoorPartnerHalf(Block block) {
        if (block == null || !isLegacyDoor(block.getType())) {
            return Optional.empty();
        }
        boolean isTop = (block.getData() & 0x08) != 0;
        Optional<Block> partner = getRelativeIfLoaded(block, isTop ? BlockFace.DOWN : BlockFace.UP);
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
        Material type = block.getType();
        if (isLegacyDoor(type)) {
            Block bottom = (block.getData() & 0x08) != 0
                    ? getRelativeIfLoaded(block, BlockFace.DOWN).orElse(null)
                    : block;
            if (bottom != null && bottom.getType() == type) {
                int raw = bottom.getData() & 0xFF;
                int next = powered ? (raw | 0x04) : (raw & ~0x04);
                if (raw != next) {
                    bottom.setData((byte) next, true);
                }
            }
            return true;
        }
        int raw = block.getData() & 0xFF;
        int next = powered ? (raw | 0x04) : (raw & ~0x04);
        if (raw != next) {
            block.setData((byte) next, true);
        }
        return true;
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
        if (powered && risingEdge) {
            BlockState state = block.getState();
            if (state instanceof NoteBlock) {
                ((NoteBlock) state).play();
            }
        }
        return true;
    }

    @Override
    public boolean isBell(Block block) {
        return false;
    }

    @Override
    public boolean setBellPowered(Block block, boolean powered, boolean risingEdge) {
        return false;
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
        int raw = block.getData() & 0xFF;
        int next = locked ? (raw | POWERED_BIT) : (raw & ~POWERED_BIT);
        if (raw != next) {
            block.setData((byte) next, false);
        }
        return true;
    }

    private static boolean isLegacyDoor(Material type) {
        return type == Material.WOODEN_DOOR
                || type == Material.IRON_DOOR_BLOCK
                || type == Material.SPRUCE_DOOR
                || type == Material.BIRCH_DOOR
                || type == Material.JUNGLE_DOOR
                || type == Material.ACACIA_DOOR
                || type == Material.DARK_OAK_DOOR;
    }

    private static boolean isLegacyTrapDoor(Material type) {
        return type == Material.TRAP_DOOR || type == Material.IRON_TRAPDOOR;
    }

    private static boolean isLegacyFenceGate(Material type) {
        return type == Material.FENCE_GATE
                || type == Material.SPRUCE_FENCE_GATE
                || type == Material.BIRCH_FENCE_GATE
                || type == Material.JUNGLE_FENCE_GATE
                || type == Material.DARK_OAK_FENCE_GATE
                || type == Material.ACACIA_FENCE_GATE;
    }

    /**
     * Maps pre-1.13 {@code LEVER} orientation bits ({@code data & 0x7}, values {@code 0..7}) to the
     * {@link BlockFace} pointing from the lever toward its attached support block.
     */
    public static BlockFace legacyLeverSupportFace(int orientationBits) {
        switch (orientationBits & LEVER_ORIENTATION_MASK) {
            case 0:
            case 7:
                return BlockFace.UP;
            case 1:
                return BlockFace.WEST;
            case 2:
                return BlockFace.EAST;
            case 3:
                return BlockFace.NORTH;
            case 4:
                return BlockFace.SOUTH;
            case 5:
            case 6:
                return BlockFace.DOWN;
            default:
                return null;
        }
    }

    private static void notifyLeverSupportBlock(Block leverBlock, int orientationBits) {
        BlockFace supportFace = legacyLeverSupportFace(orientationBits);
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
        support.setData(support.getData(), true);
    }

    // -------------------------------------------------------------------------
    // Block snapshot / restore
    // -------------------------------------------------------------------------

    @Override
    public String serializeBlockState(Block block) {
        if (block == null || block.getType() == null) {
            return null;
        }
        return LEGACY_STATE_PREFIX + block.getType().name() + ":" + (block.getData() & 0xFF);
    }

    @Override
    public boolean restoreBlockState(Block block, String serialized) {
        if (block == null || serialized == null || serialized.isEmpty()) {
            return false;
        }
        if (serialized.startsWith(LEGACY_STATE_PREFIX)) {
            return restoreLegacyState(block, serialized);
        }
        return restoreModernState(block, serialized);
    }

    private static boolean restoreLegacyState(Block block, String serialized) {
        String body = serialized.substring(LEGACY_STATE_PREFIX.length());
        int sep = body.lastIndexOf(':');
        if (sep <= 0 || sep >= body.length() - 1) {
            throw new IllegalArgumentException("Malformed legacy block state: " + serialized);
        }
        String matName = body.substring(0, sep).trim().toUpperCase(Locale.ROOT);
        int rawData = Integer.parseInt(body.substring(sep + 1).trim());
        if (rawData < 0 || rawData > 255) {
            throw new IllegalArgumentException("Legacy block data out of range: " + rawData);
        }
        Material material = BlockCompat.resolveMaterial(matName);
        if (material == null || !material.isBlock()) {
            return false;
        }
        block.setType(material, false);
        block.setData((byte) (rawData & 0xFF), false);
        return true;
    }

    private static boolean restoreModernState(Block block, String serialized) {
        String name = serialized.trim();
        int bracket = name.indexOf('[');
        if (bracket >= 0) {
            name = name.substring(0, bracket);
        }
        int colon = name.indexOf(':');
        if (colon >= 0) {
            name = name.substring(colon + 1);
        }
        String upper = name.trim().toUpperCase(Locale.ROOT);
        if (upper.isEmpty()) {
            return false;
        }

        Material material = null;
        byte data = 0;

        if ("GLASS_PANE".equals(upper)) {
            material = Material.THIN_GLASS;
        } else if ("IRON_BARS".equals(upper)) {
            material = Material.IRON_FENCE;
        } else if (upper.endsWith("_STAINED_GLASS_PANE")) {
            int colorCode = dyeCodeFromPrefix(upper.substring(0, upper.length() - "_STAINED_GLASS_PANE".length()));
            if (colorCode >= 0) {
                material = Material.STAINED_GLASS_PANE;
                data = (byte) colorCode;
            }
        } else if (upper.endsWith("_STAINED_GLASS")) {
            int colorCode = dyeCodeFromPrefix(upper.substring(0, upper.length() - "_STAINED_GLASS".length()));
            if (colorCode >= 0) {
                material = Material.STAINED_GLASS;
                data = (byte) colorCode;
            }
        } else {
            material = BlockCompat.resolveMaterial(upper);
        }

        if (material == null || !material.isBlock()) {
            return false;
        }
        block.setType(material, false);
        block.setData(data, false);
        return true;
    }

    private static int dyeCodeFromPrefix(String colorName) {
        if ("SILVER".equals(colorName)) {
            return 8;
        }
        for (int i = 0; i < LEGACY_DYE_COLORS.length; i++) {
            if (LEGACY_DYE_COLORS[i].equals(colorName)) {
                return i;
            }
        }
        return -1;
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
