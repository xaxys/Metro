package com.github.xaxys.metro.compat;

import com.github.xaxys.metro.model.RailShape;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Powerable;
import org.bukkit.block.data.Rail;
import org.bukkit.block.data.Rotatable;
import org.bukkit.block.data.type.RedstoneRail;
import org.bukkit.block.data.type.Switch;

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
