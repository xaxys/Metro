package com.github.xaxys.metro.compat;

import com.github.xaxys.metro.compat.reflect.Reflect;
import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.SemanticVersion;
import com.github.xaxys.metro.model.RailShape;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;

/**
 * Version-portable block helpers covering MC 1.11.2 through 26.x:
 *
 * <ul>
 *   <li>Sign material sets built by name at startup ({@code SIGN}, {@code SIGN_POST},
 *       {@code *_SIGN}, excluding {@code LEGACY_*} and non-block items such as pre-1.13
 *       {@code Material.SIGN}, including hanging signs when present on 1.20+).</li>
 *   <li>Wall-sign and hanging-sign classification plus support-block resolution.</li>
 *   <li>{@code isChunkLoaded}-safe block and neighbour lookups that never force-load chunks.</li>
 *   <li>Rail, powered-rail, lever, and block-state snapshot/restore helpers delegated to
 *       {@link BlockAccess} (zero direct {@code org.bukkit.block.data.*} or {@code Material.RAIL}
 *       linkage in this class).</li>
 *   <li>Pre-1.12.2 safe {@link #isItemMaterial(Material)} and cross-version
 *       {@link #resolveMaterial(String...)} helpers.</li>
 * </ul>
 */
public final class BlockCompat {

    private static final BlockFace[] HORIZONTAL_FACES = {
        BlockFace.NORTH,
        BlockFace.SOUTH,
        BlockFace.EAST,
        BlockFace.WEST,
    };

    /**
     * Exact set of 52 pre-1.13 non-item technical blocks matching Spigot 1.12.2
     * {@code Material#isItem()}, used as a fallback on MC 1.11.2 and 1.12.0 where
     * {@code Material#isItem()} does not exist.
     */
    private static final Set<String> NON_ITEM_LEGACY_MATERIALS = Collections.unmodifiableSet(
            new HashSet<String>(Arrays.asList(
                    "ACACIA_DOOR",
                    "BED_BLOCK",
                    "BEETROOT_BLOCK",
                    "BIRCH_DOOR",
                    "BREWING_STAND",
                    "BURNING_FURNACE",
                    "CAKE_BLOCK",
                    "CARROT",
                    "CAULDRON",
                    "COCOA",
                    "CROPS",
                    "DARK_OAK_DOOR",
                    "DAYLIGHT_DETECTOR_INVERTED",
                    "DIODE_BLOCK_OFF",
                    "DIODE_BLOCK_ON",
                    "DOUBLE_STEP",
                    "DOUBLE_STONE_SLAB2",
                    "ENDER_PORTAL",
                    "END_GATEWAY",
                    "FIRE",
                    "FLOWER_POT",
                    "FROSTED_ICE",
                    "GLOWING_REDSTONE_ORE",
                    "IRON_DOOR_BLOCK",
                    "JUNGLE_DOOR",
                    "LAVA",
                    "MELON_STEM",
                    "NETHER_WARTS",
                    "PISTON_EXTENSION",
                    "PISTON_MOVING_PIECE",
                    "PORTAL",
                    "POTATO",
                    "PUMPKIN_STEM",
                    "PURPUR_DOUBLE_SLAB",
                    "REDSTONE_COMPARATOR_OFF",
                    "REDSTONE_COMPARATOR_ON",
                    "REDSTONE_LAMP_ON",
                    "REDSTONE_TORCH_OFF",
                    "REDSTONE_WIRE",
                    "SIGN_POST",
                    "SKULL",
                    "SPRUCE_DOOR",
                    "STANDING_BANNER",
                    "STATIONARY_LAVA",
                    "STATIONARY_WATER",
                    "SUGAR_CANE_BLOCK",
                    "TRIPWIRE",
                    "WALL_BANNER",
                    "WALL_SIGN",
                    "WATER",
                    "WOODEN_DOOR",
                    "WOOD_DOUBLE_STEP")));

    private static final MethodHandle MATERIAL_IS_ITEM_HANDLE = resolveMaterialIsItemHandle();

    private static final Material REGULAR_RAIL_MATERIAL = resolveMaterial("RAIL", "RAILS");
    private static final Material POWERED_RAIL_MATERIAL = resolveMaterial("POWERED_RAIL");
    private static final Material LEVER_MATERIAL = resolveMaterial("LEVER");
    private static final EnumSet<Material> RAIL_MATERIALS = resolveRailMaterials();

    private final BlockAccess blockAccess;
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
     * Builds the sign material sets from the given candidate materials using the default
     * capability-probed {@link BlockAccess}.
     *
     * @param materials candidate materials (typically {@link Material#values()})
     */
    public BlockCompat(Collection<Material> materials) {
        this(materials, defaultBlockAccess());
    }

    /**
     * Builds the sign material sets from the given candidate materials backed by an explicit
     * {@link BlockAccess}.
     *
     * @param materials candidate materials (typically {@link Material#values()})
     * @param blockAccess block-state adapter
     */
    public BlockCompat(Collection<Material> materials, BlockAccess blockAccess) {
        Objects.requireNonNull(materials, "materials");
        this.blockAccess = Objects.requireNonNull(blockAccess, "blockAccess");
        this.allSigns = EnumSet.noneOf(Material.class);
        this.wallSigns = EnumSet.noneOf(Material.class);
        this.standingSigns = EnumSet.noneOf(Material.class);
        this.hangingSigns = EnumSet.noneOf(Material.class);
        this.wallHangingSigns = EnumSet.noneOf(Material.class);
        this.ceilingHangingSigns = EnumSet.noneOf(Material.class);

        for (Material material : materials) {
            if (material == null || !material.isBlock()) {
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
        return new BlockCompat(Arrays.asList(Material.values()), defaultBlockAccess());
    }

    /** Creates an instance scanning {@link Material#values()} backed by {@code blockAccess}. */
    public static BlockCompat createDefault(BlockAccess blockAccess) {
        return new BlockCompat(Arrays.asList(Material.values()), blockAccess);
    }

    private static BlockAccess defaultBlockAccess() {
        SelectionContext ctx = SelectionContext.of((SemanticVersion) null, Collections.<String, String>emptyMap());
        return BlockAccess.createDispatcher().require(ctx);
    }

    public BlockAccess blockAccess() {
        return blockAccess;
    }

    // -------------------------------------------------------------------------
    // Cross-version material helpers
    // -------------------------------------------------------------------------

    /**
     * Resolves the first existing non-legacy Bukkit {@link Material} matching any of the given
     * candidate names (for example {@code resolveMaterial("RAIL", "RAILS")} or
     * {@code resolveMaterial("IRON_BARS", "IRON_FENCE")}).
     */
    public static Material resolveMaterial(String... candidates) {
        if (candidates == null) {
            return null;
        }
        for (int i = 0; i < candidates.length; i++) {
            String raw = candidates[i];
            if (raw == null) {
                continue;
            }
            String trimmed = raw.trim().toUpperCase(Locale.ROOT);
            if (trimmed.startsWith("MINECRAFT:")) {
                trimmed = trimmed.substring("MINECRAFT:".length());
            }
            if (trimmed.isEmpty() || trimmed.startsWith("LEGACY_")) {
                continue;
            }
            Material matched = Material.getMaterial(trimmed);
            if (matched == null) {
                matched = Material.matchMaterial(trimmed);
            }
            if (matched != null && !matched.name().startsWith("LEGACY_")) {
                return matched;
            }
        }
        return null;
    }

    /**
     * Returns the running server's regular rail material ({@code RAIL} on 1.13+, {@code RAILS} on
     * 1.11.2 - 1.12.x), falling back to {@code POWERED_RAIL} or {@code AIR} only if absent.
     */
    public static Material defaultRailMaterial() {
        if (REGULAR_RAIL_MATERIAL != null) {
            return REGULAR_RAIL_MATERIAL;
        }
        if (POWERED_RAIL_MATERIAL != null) {
            return POWERED_RAIL_MATERIAL;
        }
        return Material.AIR;
    }

    /**
     * Returns {@code true} when {@code material} can be held in a player inventory as a valid
     * non-air, non-legacy item. Uses {@code Material#isItem()} via cached {@link MethodHandle} on
     * MC 1.12.2+ and falls back safely to the exact pre-1.13 non-item block table on MC 1.11.2 / 1.12.0.
     */
    public static boolean isItemMaterial(Material material) {
        if (material == null) {
            return false;
        }
        String name = material.name();
        if (name.startsWith("LEGACY_") || "AIR".equals(name) || "CAVE_AIR".equals(name) || "VOID_AIR".equals(name)) {
            return false;
        }
        if (MATERIAL_IS_ITEM_HANDLE != null) {
            try {
                return (boolean) MATERIAL_IS_ITEM_HANDLE.invoke(material);
            } catch (Throwable ignored) {
                // Fall through to name-based check
            }
        }
        return isLegacyItemMaterialName(name);
    }

    /** Name-based fallback for {@link #isItemMaterial(Material)} when {@code Material#isItem()} is absent. */
    public static boolean isLegacyItemMaterialName(String materialName) {
        if (materialName == null || materialName.isEmpty()) {
            return false;
        }
        String upper = materialName.trim().toUpperCase(Locale.ROOT);
        if (upper.isEmpty() || upper.startsWith("LEGACY_")
                || "AIR".equals(upper) || "CAVE_AIR".equals(upper) || "VOID_AIR".equals(upper)) {
            return false;
        }
        return !NON_ITEM_LEGACY_MATERIALS.contains(upper);
    }

    private static MethodHandle resolveMaterialIsItemHandle() {
        Optional<Method> method = Reflect.findMethod(Material.class, "isItem");
        if (!method.isPresent()) {
            return null;
        }
        try {
            return MethodHandles.publicLookup().unreflect(method.get()).asFixedArity();
        } catch (IllegalAccessException | LinkageError ignored) {
            return null;
        }
    }

    private static EnumSet<Material> resolveRailMaterials() {
        EnumSet<Material> set = EnumSet.noneOf(Material.class);
        addIfPresent(set, REGULAR_RAIL_MATERIAL);
        addIfPresent(set, POWERED_RAIL_MATERIAL);
        addIfPresent(set, resolveMaterial("DETECTOR_RAIL"));
        addIfPresent(set, resolveMaterial("ACTIVATOR_RAIL"));
        return set;
    }

    private static void addIfPresent(EnumSet<Material> set, Material material) {
        if (material != null) {
            set.add(material);
        }
    }

    // -------------------------------------------------------------------------
    // Material name classification
    // -------------------------------------------------------------------------

    /**
     * Classifies whether a Bukkit {@link Material} constant name denotes a non-legacy sign.
     * Handles 1.11.2 - 1.12.x ({@code SIGN_POST}, {@code WALL_SIGN}), 1.13 ({@code SIGN},
     * {@code WALL_SIGN}), and 1.14 - 26.x ({@code OAK_SIGN}, {@code OAK_WALL_SIGN},
     * {@code OAK_HANGING_SIGN}, {@code OAK_WALL_HANGING_SIGN}, ...).
     *
     * @param materialName enum constant name
     * @return true when it is a non-legacy sign material name
     */
    public static boolean isSignMaterialName(String materialName) {
        if (materialName == null || materialName.isEmpty() || materialName.startsWith("LEGACY_")) {
            return false;
        }
        return "SIGN".equals(materialName)
                || "SIGN_POST".equals(materialName)
                || materialName.endsWith("_SIGN");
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

    /** @return true for standing post signs ({@code SIGN}, {@code SIGN_POST}, {@code *_SIGN} excluding wall/hanging) */
    public static boolean isStandingSignMaterialName(String materialName) {
        return isSignMaterialName(materialName)
                && !isWallSignMaterialName(materialName)
                && !isHangingSignMaterialName(materialName);
    }

    /** @return true for regular switchable rails ({@code RAIL} on 1.13+, {@code RAILS} on 1.11.2 - 1.12.x) */
    public static boolean isRegularRailMaterialName(String materialName) {
        return "RAIL".equals(materialName) || "RAILS".equals(materialName);
    }

    /** @return true for powered rails ({@code POWERED_RAIL}) */
    public static boolean isPoweredRailMaterialName(String materialName) {
        return "POWERED_RAIL".equals(materialName);
    }

    /** @return true for any non-legacy rail material ({@code RAIL}/{@code RAILS}, {@code POWERED_RAIL}, {@code DETECTOR_RAIL}, {@code ACTIVATOR_RAIL}) */
    public static boolean isRailMaterialName(String materialName) {
        return isRegularRailMaterialName(materialName)
                || "POWERED_RAIL".equals(materialName)
                || "DETECTOR_RAIL".equals(materialName)
                || "ACTIVATOR_RAIL".equals(materialName);
    }

    // -------------------------------------------------------------------------
    // Sign sets and predicates
    // -------------------------------------------------------------------------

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
        return blockAccess.getWallSignFacing(block);
    }

    /** Alias for {@link #getDirectionalFacing(Block)}. */
    public Optional<BlockFace> getWallSignFacing(Block block) {
        return blockAccess.getWallSignFacing(block);
    }

    /**
     * Returns the rotation facing of a rotatable sign (ceiling hanging sign or standing sign post).
     */
    public Optional<BlockFace> getRotatableFacing(Block block) {
        return blockAccess.getRotatableFacing(block);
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
            Optional<BlockFace> facing = getDirectionalFacing(candidate);
            if (facing.isPresent() && facing.get() == face) {
                attached.add(candidate);
            }
        }
        return attached;
    }

    // -------------------------------------------------------------------------
    // Chunk-safe block lookups
    // -------------------------------------------------------------------------

    /**
     * Checks whether the chunk containing block coordinates {@code (blockX, blockZ)} is loaded.
     */
    public boolean isChunkLoadedAt(World world, int blockX, int blockZ) {
        return world != null && world.isChunkLoaded(blockX >> 4, blockZ >> 4);
    }

    /**
     * Returns the block at {@code (x, y, z)} only if its chunk is already loaded.
     */
    public Optional<Block> getBlockIfLoaded(World world, int x, int y, int z) {
        if (!isChunkLoadedAt(world, x, z)) {
            return Optional.empty();
        }
        return Optional.of(world.getBlockAt(x, y, z));
    }

    /**
     * Returns the block at {@code location} only if its chunk is already loaded.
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
     */
    public Optional<Block> getRelativeIfLoaded(Block origin, BlockFace face) {
        if (origin == null || face == null) {
            return Optional.empty();
        }
        return getRelativeIfLoaded(origin, face.getModX(), face.getModY(), face.getModZ());
    }

    /**
     * Returns the block {@code distance} steps toward {@code face} only if its chunk is loaded.
     */
    public Optional<Block> getRelativeIfLoaded(Block origin, BlockFace face, int distance) {
        if (origin == null || face == null) {
            return Optional.empty();
        }
        return getRelativeIfLoaded(origin, face.getModX() * distance, face.getModY() * distance,
                face.getModZ() * distance);
    }

    // -------------------------------------------------------------------------
    // Rail operations
    // -------------------------------------------------------------------------

    public boolean isRail(Material material) {
        return material != null && RAIL_MATERIALS.contains(material);
    }

    public boolean isRail(Block block) {
        return block != null && isRail(block.getType());
    }

    public boolean isRegularRail(Material material) {
        return material != null && material == REGULAR_RAIL_MATERIAL;
    }

    public boolean isRegularRail(Block block) {
        return block != null && isRegularRail(block.getType());
    }

    public boolean isPoweredRail(Material material) {
        return material != null && material == POWERED_RAIL_MATERIAL;
    }

    public boolean isPoweredRail(Block block) {
        return block != null && isPoweredRail(block.getType());
    }

    /**
     * Returns true when {@code block} is a redstone rail (powered, detector or activator) whose
     * powered state is currently active.
     */
    public boolean isRedstoneRailPowered(Block block) {
        return blockAccess.isRedstoneRailPowered(block);
    }

    /**
     * Returns true when {@code block} is specifically a {@code POWERED_RAIL} that is currently lit.
     */
    public boolean isPoweredRailLit(Block block) {
        return blockAccess.isPoweredRailLit(block);
    }

    /** Alias for {@link #isPoweredRailLit(Block)}. */
    public boolean isActivePoweredRail(Block block) {
        return blockAccess.isPoweredRailLit(block);
    }

    /**
     * Reads the current {@link RailShape} of a rail block.
     */
    public Optional<RailShape> getRailShape(Block block) {
        return blockAccess.getRailShape(block);
    }

    /**
     * Sets the shape of a rail block without applying neighbour physics, rejecting shapes unsupported
     * by that rail type (for example curved shapes on powered rails).
     */
    public boolean setRailShape(Block block, RailShape shape) {
        return blockAccess.setRailShape(block, shape, false);
    }

    /**
     * Sets the shape of a rail block, rejecting shapes unsupported by that rail type.
     */
    public boolean setRailShape(Block block, RailShape shape, boolean applyPhysics) {
        return blockAccess.setRailShape(block, shape, applyPhysics);
    }

    // -------------------------------------------------------------------------
    // Lever / Redstone operations
    // -------------------------------------------------------------------------

    public boolean isLever(Block block) {
        return block != null && block.getType() == LEVER_MATERIAL && LEVER_MATERIAL != null;
    }

    public boolean isLeverPowered(Block block) {
        return blockAccess.isLeverPowered(block);
    }

    public boolean setLeverPowered(Block block, boolean powered) {
        return blockAccess.setLeverPowered(block, powered);
    }

    public boolean isRedstoneLamp(Block block) {
        return blockAccess.isRedstoneLamp(block);
    }

    public boolean isRedstoneLampLit(Block block) {
        return blockAccess.isRedstoneLampLit(block);
    }

    public boolean setRedstoneLampLit(Block block, boolean lit) {
        return blockAccess.setRedstoneLampLit(block, lit);
    }

    public boolean isRedstoneTorchAttachedTo(Block block, BlockFace fromSupportFace) {
        return blockAccess.isRedstoneTorchAttachedTo(block, fromSupportFace);
    }

    public boolean setRedstoneTorchLit(Block block, boolean lit) {
        return blockAccess.setRedstoneTorchLit(block, lit);
    }

    public boolean isRedstoneWire(Block block) {
        return blockAccess.isRedstoneWire(block);
    }

    public boolean setRedstoneWirePower(Block block, int power) {
        return blockAccess.setRedstoneWirePower(block, power);
    }

    public boolean isRepeaterDrawingFrom(Block block, BlockFace fromSupportFace) {
        return blockAccess.isRepeaterDrawingFrom(block, fromSupportFace);
    }

    public boolean setRepeaterPowered(Block block, boolean powered) {
        return blockAccess.setRepeaterPowered(block, powered);
    }

    public boolean isComparatorDrawingFrom(Block block, BlockFace fromSupportFace) {
        return blockAccess.isComparatorDrawingFrom(block, fromSupportFace);
    }

    public boolean setComparatorOutput(Block block, boolean powered, int outputSignal) {
        return blockAccess.setComparatorOutput(block, powered, outputSignal);
    }

    public void reinforceComparatorOutput(Block block, int outputSignal) {
        blockAccess.reinforceComparatorOutput(block, outputSignal);
    }

    public boolean isCopperBulb(Block block) {
        return blockAccess.isCopperBulb(block);
    }

    public boolean setCopperBulbPowered(Block block, boolean powered, boolean risingEdge) {
        return blockAccess.setCopperBulbPowered(block, powered, risingEdge);
    }

    public boolean isActivableRedstoneRail(Block block) {
        return blockAccess.isActivableRedstoneRail(block);
    }

    public boolean setActivableRedstoneRailPowered(Block block, boolean powered) {
        return blockAccess.setActivableRedstoneRailPowered(block, powered);
    }

    public boolean isRedstoneOpenable(Block block) {
        return blockAccess.isRedstoneOpenable(block);
    }

    public Optional<Block> getDoorPartnerHalf(Block block) {
        return blockAccess.getDoorPartnerHalf(block);
    }

    public boolean setRedstoneOpenablePowered(Block block, boolean powered) {
        return blockAccess.setRedstoneOpenablePowered(block, powered);
    }

    public boolean isNoteBlock(Block block) {
        return blockAccess.isNoteBlock(block);
    }

    public boolean setNoteBlockPowered(Block block, boolean powered, boolean risingEdge) {
        return blockAccess.setNoteBlockPowered(block, powered, risingEdge);
    }

    public boolean isBell(Block block) {
        return blockAccess.isBell(block);
    }

    public boolean setBellPowered(Block block, boolean powered, boolean risingEdge) {
        return blockAccess.setBellPowered(block, powered, risingEdge);
    }

    public boolean isDispenserOrDropper(Block block) {
        return blockAccess.isDispenserOrDropper(block);
    }

    public boolean triggerDispenserOrDropper(Block block) {
        return blockAccess.triggerDispenserOrDropper(block);
    }

    public boolean isHopper(Block block) {
        return blockAccess.isHopper(block);
    }

    public boolean setHopperLocked(Block block, boolean locked) {
        return blockAccess.setHopperLocked(block, locked);
    }

    // -------------------------------------------------------------------------
    // Block snapshot / restore (ScreenDoor)
    // -------------------------------------------------------------------------

    public String serializeBlockState(Block block) {
        return blockAccess.serializeBlockState(block);
    }

    public boolean restoreBlockState(Block block, String serialized) {
        return blockAccess.restoreBlockState(block, serialized);
    }
}
