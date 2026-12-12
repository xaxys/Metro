package com.github.xaxys.metro.compat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Rail;
import org.bukkit.block.data.type.RedstoneRail;

/**
 * Version-portable block helpers covering MC 1.13 through 26.x:
 *
 * <ul>
 *   <li>Sign material sets built by name at startup ({@code SIGN}, {@code *_SIGN}, excluding
 *       {@code LEGACY_*}, including hanging signs when present on 1.20+).</li>
 *   <li>Wall-sign and hanging-sign classification plus support-block resolution.</li>
 *   <li>{@code isChunkLoaded}-safe block and neighbour lookups that never force-load chunks.</li>
 *   <li>Rail and powered-rail ({@link RedstoneRail#isPowered()}) helpers.</li>
 * </ul>
 */
public final class BlockCompat {

    private static final BlockFace[] HORIZONTAL_FACES = {
        BlockFace.NORTH,
        BlockFace.SOUTH,
        BlockFace.EAST,
        BlockFace.WEST,
    };

    private static final EnumSet<Material> RAIL_MATERIALS = EnumSet.of(
            Material.RAIL,
            Material.POWERED_RAIL,
            Material.DETECTOR_RAIL,
            Material.ACTIVATOR_RAIL
    );

    private final EnumSet<Material> allSigns;
    private final EnumSet<Material> wallSigns;
    private final EnumSet<Material> standingSigns;
    private final EnumSet<Material> hangingSigns;
    private final EnumSet<Material> wallHangingSigns;
    private final EnumSet<Material> ceilingHangingSigns;

    private final Set<Material> allSignsView;
    private final Set<Material> wallSignsView;
    private final Set<Material> standingSignsView;
    private final Set<Material> hangingSignsView;
    private final Set<Material> wallHangingSignsView;
    private final Set<Material> ceilingHangingSignsView;
    private final Set<Material> railsView;

    /**
     * Builds the sign material sets from the given candidate materials.
     *
     * @param materials candidate materials (typically {@link Material#values()})
     */
    public BlockCompat(Collection<Material> materials) {
        Objects.requireNonNull(materials, "materials");
        this.allSigns = EnumSet.noneOf(Material.class);
        this.wallSigns = EnumSet.noneOf(Material.class);
        this.standingSigns = EnumSet.noneOf(Material.class);
        this.hangingSigns = EnumSet.noneOf(Material.class);
        this.wallHangingSigns = EnumSet.noneOf(Material.class);
        this.ceilingHangingSigns = EnumSet.noneOf(Material.class);

        for (Material material : materials) {
            if (material == null) {
                continue;
            }
            String name = material.name();
            if (!isSignMaterialName(name)) {
                continue;
            }
            allSigns.add(material);
            if (isWallHangingSignMaterialName(name)) {
                hangingSigns.add(material);
                wallHangingSigns.add(material);
            } else if (isCeilingHangingSignMaterialName(name)) {
                hangingSigns.add(material);
                ceilingHangingSigns.add(material);
            } else if (isWallSignMaterialName(name)) {
                wallSigns.add(material);
            } else {
                standingSigns.add(material);
            }
        }

        this.allSignsView = Collections.unmodifiableSet(allSigns);
        this.wallSignsView = Collections.unmodifiableSet(wallSigns);
        this.standingSignsView = Collections.unmodifiableSet(standingSigns);
        this.hangingSignsView = Collections.unmodifiableSet(hangingSigns);
        this.wallHangingSignsView = Collections.unmodifiableSet(wallHangingSigns);
        this.ceilingHangingSignsView = Collections.unmodifiableSet(ceilingHangingSigns);
        this.railsView = Collections.unmodifiableSet(RAIL_MATERIALS);
    }

    /** Creates an instance scanning {@link Material#values()} of the running server. */
    public static BlockCompat createDefault() {
        return new BlockCompat(Arrays.asList(Material.values()));
    }

    /**
     * Classifies whether a Bukkit {@link Material} constant name denotes a modern (non-legacy) sign.
     * Handles both 1.13 ({@code SIGN}, {@code WALL_SIGN}) and 1.14+ ({@code OAK_SIGN},
     * {@code OAK_WALL_SIGN}, {@code OAK_HANGING_SIGN}, {@code OAK_WALL_HANGING_SIGN}, ...).
     *
     * @param materialName enum constant name
     * @return true when it is a non-legacy sign material
     */
    public static boolean isSignMaterialName(String materialName) {
        if (materialName == null || materialName.isEmpty() || materialName.startsWith("LEGACY_")) {
            return false;
        }
        return "SIGN".equals(materialName) || materialName.endsWith("_SIGN");
    }

    /** @return true for non-hanging wall signs ({@code WALL_SIGN}, {@code *_WALL_SIGN}) */
    public static boolean isWallSignMaterialName(String materialName) {
        if (!isSignMaterialName(materialName)) {
            return false;
        }
        return "WALL_SIGN".equals(materialName) || materialName.endsWith("_WALL_SIGN");
    }

    /** @return true for any hanging sign ({@code *_HANGING_SIGN}, ceiling or wall) */
    public static boolean isHangingSignMaterialName(String materialName) {
        if (!isSignMaterialName(materialName)) {
            return false;
        }
        return "HANGING_SIGN".equals(materialName) || materialName.endsWith("_HANGING_SIGN");
    }

    /** @return true for wall-mounted hanging signs ({@code *_WALL_HANGING_SIGN}) */
    public static boolean isWallHangingSignMaterialName(String materialName) {
        if (!isSignMaterialName(materialName)) {
            return false;
        }
        return "WALL_HANGING_SIGN".equals(materialName) || materialName.endsWith("_WALL_HANGING_SIGN");
    }

    /** @return true for ceiling-mounted hanging signs ({@code *_HANGING_SIGN} excluding wall variants) */
    public static boolean isCeilingHangingSignMaterialName(String materialName) {
        return isHangingSignMaterialName(materialName) && !isWallHangingSignMaterialName(materialName);
    }

    /** @return true for standing post signs ({@code SIGN}, {@code *_SIGN} excluding wall/hanging) */
    public static boolean isStandingSignMaterialName(String materialName) {
        return isSignMaterialName(materialName)
                && !isWallSignMaterialName(materialName)
                && !isHangingSignMaterialName(materialName);
    }

    public Set<Material> allSignMaterials() {
        return allSignsView;
    }

    public Set<Material> wallSignMaterials() {
        return wallSignsView;
    }

    public Set<Material> standingSignMaterials() {
        return standingSignsView;
    }

    public Set<Material> hangingSignMaterials() {
        return hangingSignsView;
    }

    public Set<Material> wallHangingSignMaterials() {
        return wallHangingSignsView;
    }

    public Set<Material> ceilingHangingSignMaterials() {
        return ceilingHangingSignsView;
    }

    public Set<Material> railMaterials() {
        return railsView;
    }

    public boolean isSign(Material material) {
        return material != null && allSigns.contains(material);
    }

    public boolean isSign(Block block) {
        return block != null && isSign(block.getType());
    }

    public boolean isWallSign(Material material) {
        return material != null && wallSigns.contains(material);
    }

    public boolean isWallSign(Block block) {
        return block != null && isWallSign(block.getType());
    }

    public boolean isStandingSign(Material material) {
        return material != null && standingSigns.contains(material);
    }

    public boolean isStandingSign(Block block) {
        return block != null && isStandingSign(block.getType());
    }

    public boolean isHangingSign(Material material) {
        return material != null && hangingSigns.contains(material);
    }

    public boolean isHangingSign(Block block) {
        return block != null && isHangingSign(block.getType());
    }

    public boolean isWallHangingSign(Material material) {
        return material != null && wallHangingSigns.contains(material);
    }

    public boolean isWallHangingSign(Block block) {
        return block != null && isWallHangingSign(block.getType());
    }

    public boolean isCeilingHangingSign(Material material) {
        return material != null && ceilingHangingSigns.contains(material);
    }

    public boolean isCeilingHangingSign(Block block) {
        return block != null && isCeilingHangingSign(block.getType());
    }

    /** @return true for wall signs and hanging signs (the sign types supported by Metro) */
    public boolean isWallOrHangingSign(Material material) {
        return isWallSign(material) || isHangingSign(material);
    }

    /** @return true for wall signs and hanging signs (the sign types supported by Metro) */
    public boolean isWallOrHangingSign(Block block) {
        return block != null && isWallOrHangingSign(block.getType());
    }

    /**
     * Returns the outward facing direction of a directional sign (wall sign or wall hanging sign).
     *
     * @param block sign block
     * @return facing direction, or empty when the block is not directional
     */
    public Optional<BlockFace> getDirectionalFacing(Block block) {
        if (block == null) {
            return Optional.empty();
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof Directional)) {
            return Optional.empty();
        }
        return Optional.of(((Directional) data).getFacing());
    }

    /**
     * Returns the direction from a wall sign toward the block it is attached to.
     *
     * @param signBlock wall sign block
     * @return opposite of the wall sign's facing, or empty if not a wall sign
     */
    public Optional<BlockFace> getWallSignSupportFace(Block signBlock) {
        if (!isWallSign(signBlock)) {
            return Optional.empty();
        }
        return getDirectionalFacing(signBlock).map(BlockFace::getOppositeFace);
    }

    /**
     * Returns the support block behind a wall sign without force-loading chunks.
     *
     * @param signBlock wall sign block
     * @return the support block, or empty if {@code signBlock} is not a wall sign or the support
     *         chunk is not loaded
     */
    public Optional<Block> getWallSignSupportBlock(Block signBlock) {
        Optional<BlockFace> supportFace = getWallSignSupportFace(signBlock);
        if (!supportFace.isPresent()) {
            return Optional.empty();
        }
        return getRelativeIfLoaded(signBlock, supportFace.get());
    }

    /**
     * Finds all wall signs attached directly to {@code supportBlock} across horizontal cardinal
     * faces, checking {@link World#isChunkLoaded(int, int)} before touching neighbouring chunks.
     *
     * @param supportBlock block being inspected (for example about to be broken)
     * @return attached wall sign blocks in loaded chunks
     */
    public List<Block> getAttachedWallSigns(Block supportBlock) {
        if (supportBlock == null) {
            return Collections.emptyList();
        }
        List<Block> attached = new ArrayList<>();
        for (BlockFace face : HORIZONTAL_FACES) {
            Optional<Block> neighbour = getRelativeIfLoaded(supportBlock, face);
            if (!neighbour.isPresent()) {
                continue;
            }
            Block candidate = neighbour.get();
            if (!isWallSign(candidate)) {
                continue;
            }
            Optional<BlockFace> facing = getDirectionalFacing(candidate);
            if (facing.isPresent() && facing.get() == face) {
                attached.add(candidate);
            }
        }
        return attached;
    }

    /**
     * Checks whether the chunk containing block coordinates {@code (blockX, blockZ)} is loaded.
     *
     * @param world world
     * @param blockX block X coordinate
     * @param blockZ block Z coordinate
     * @return true when the chunk is loaded
     */
    public boolean isChunkLoadedAt(World world, int blockX, int blockZ) {
        return world != null && world.isChunkLoaded(blockX >> 4, blockZ >> 4);
    }

    /**
     * Returns the block at {@code (x, y, z)} only if its chunk is already loaded.
     *
     * @param world world
     * @param x block X
     * @param y block Y
     * @param z block Z
     * @return the block, or empty when the chunk is not loaded
     */
    public Optional<Block> getBlockIfLoaded(World world, int x, int y, int z) {
        if (!isChunkLoadedAt(world, x, z)) {
            return Optional.empty();
        }
        return Optional.of(world.getBlockAt(x, y, z));
    }

    /**
     * Returns the block at {@code location} only if its chunk is already loaded.
     *
     * @param location location
     * @return the block, or empty when world is null or chunk is unloaded
     */
    public Optional<Block> getBlockIfLoaded(Location location) {
        if (location == null || location.getWorld() == null) {
            return Optional.empty();
        }
        return getBlockIfLoaded(location.getWorld(), location.getBlockX(), location.getBlockY(), location.getBlockZ());
    }

    /**
     * Returns the block offset by {@code (dx, dy, dz)} from {@code origin} only if its chunk is
     * already loaded.
     *
     * @param origin origin block
     * @param dx x offset
     * @param dy y offset
     * @param dz z offset
     * @return the relative block, or empty if unloaded
     */
    public Optional<Block> getRelativeIfLoaded(Block origin, int dx, int dy, int dz) {
        if (origin == null) {
            return Optional.empty();
        }
        World world = origin.getWorld();
        int nx = origin.getX() + dx;
        int ny = origin.getY() + dy;
        int nz = origin.getZ() + dz;
        return getBlockIfLoaded(world, nx, ny, nz);
    }

    /**
     * Returns the block one step toward {@code face} only if its chunk is already loaded.
     *
     * @param origin origin block
     * @param face direction
     * @return the neighbour block, or empty if unloaded
     */
    public Optional<Block> getRelativeIfLoaded(Block origin, BlockFace face) {
        if (origin == null || face == null) {
            return Optional.empty();
        }
        return getRelativeIfLoaded(origin, face.getModX(), face.getModY(), face.getModZ());
    }

    /**
     * Returns the block {@code distance} steps toward {@code face} only if its chunk is loaded.
     *
     * @param origin origin block
     * @param face direction
     * @param distance step count
     * @return the target block, or empty if unloaded
     */
    public Optional<Block> getRelativeIfLoaded(Block origin, BlockFace face, int distance) {
        if (origin == null || face == null) {
            return Optional.empty();
        }
        return getRelativeIfLoaded(origin, face.getModX() * distance, face.getModY() * distance,
                face.getModZ() * distance);
    }

    public boolean isRail(Material material) {
        return material != null && RAIL_MATERIALS.contains(material);
    }

    public boolean isRail(Block block) {
        return block != null && isRail(block.getType());
    }

    public boolean isPoweredRail(Material material) {
        return material == Material.POWERED_RAIL;
    }

    public boolean isPoweredRail(Block block) {
        return block != null && isPoweredRail(block.getType());
    }

    /**
     * Returns true when {@code block} has {@link RedstoneRail} data and {@link RedstoneRail#isPowered()}
     * is true (applies to powered, detector and activator rails).
     *
     * @param block rail block
     * @return true if powered
     */
    public boolean isRedstoneRailPowered(Block block) {
        if (block == null) {
            return false;
        }
        BlockData data = block.getBlockData();
        return data instanceof RedstoneRail && ((RedstoneRail) data).isPowered();
    }

    /**
     * Returns true when {@code block} is specifically a {@link Material#POWERED_RAIL} that is
     * currently powered.
     *
     * @param block block to test
     * @return true if active booster rail
     */
    public boolean isActivePoweredRail(Block block) {
        return isPoweredRail(block) && isRedstoneRailPowered(block);
    }

    /**
     * Reads the current {@link Rail.Shape} of a rail block.
     *
     * @param block rail block
     * @return shape or empty if not a rail
     */
    public Optional<Rail.Shape> getRailShape(Block block) {
        if (block == null) {
            return Optional.empty();
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof Rail)) {
            return Optional.empty();
        }
        return Optional.of(((Rail) data).getShape());
    }

    /**
     * Sets the shape of a rail block without applying neighbour physics, rejecting shapes unsupported
     * by that rail type (for example curved shapes on powered rails).
     *
     * @param block rail block
     * @param shape desired shape
     * @return true when updated
     */
    public boolean setRailShape(Block block, Rail.Shape shape) {
        return setRailShape(block, shape, false);
    }

    /**
     * Sets the shape of a rail block, rejecting shapes unsupported by that rail type.
     *
     * @param block rail block
     * @param shape desired shape
     * @param applyPhysics whether to notify neighbours
     * @return true when updated
     */
    public boolean setRailShape(Block block, Rail.Shape shape, boolean applyPhysics) {
        if (block == null || shape == null) {
            return false;
        }
        BlockData data = block.getBlockData();
        if (!(data instanceof Rail)) {
            return false;
        }
        Rail rail = (Rail) data;
        if (!rail.getShapes().contains(shape)) {
            return false;
        }
        if (rail.getShape() != shape) {
            rail.setShape(shape);
            block.setBlockData(rail, applyPhysics);
        }
        return true;
    }
}
