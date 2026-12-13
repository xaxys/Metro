package com.github.xaxys.metro.psd;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.config.PsdConfig;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.PlatformBound;

class GlassDoorScannerTest {

    private static final UUID WORLD_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");

    private World world;
    private Map<BlockPos, Block> blocks;
    private BlockCompat blockCompat;
    private DoorMaterialMatcher defaultMatcher;

    @BeforeEach
    void setUp() {
        world = mock(World.class);
        blocks = new HashMap<BlockPos, Block>();
        blockCompat = BlockCompat.createDefault();
        defaultMatcher = new DoorMaterialMatcher(PsdConfig.DEFAULT_DOOR_MATERIALS);

        when(world.getUID()).thenReturn(WORLD_ID);
        when(world.getName()).thenReturn("world");
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(inv -> {
            BlockPos pos = new BlockPos(WORLD_ID, inv.getArgument(0), inv.getArgument(1), inv.getArgument(2));
            Block existing = blocks.get(pos);
            return existing != null ? existing : makeBlock(pos.x(), pos.y(), pos.z(), Material.AIR, mock(BlockData.class));
        });
    }

    @Test
    void wildcardMatcherMatchesAllowedGlassAndRejectsNonDoorMaterials() {
        assertTrue(defaultMatcher.matches(Material.GLASS));
        assertTrue(defaultMatcher.matches(Material.GLASS_PANE));
        assertTrue(defaultMatcher.matches(Material.LIGHT_BLUE_STAINED_GLASS_PANE));
        assertTrue(defaultMatcher.matches(Material.WHITE_STAINED_GLASS));
        assertTrue(defaultMatcher.matches(Material.IRON_BARS));
        assertTrue(defaultMatcher.matchesName("THIN_GLASS"));
        assertTrue(defaultMatcher.matchesName("STAINED_GLASS"));
        assertTrue(defaultMatcher.matchesName("STAINED_GLASS_PANE"));
        assertTrue(defaultMatcher.matchesName("IRON_FENCE"));

        assertFalse(defaultMatcher.matches(Material.STONE));
        assertFalse(defaultMatcher.matches(Material.AIR));
        assertFalse(defaultMatcher.matches(Material.OAK_PLANKS));
        assertFalse(defaultMatcher.matchesName("LEGACY_GLASS"));
    }

    @Test
    void floodFillsFramed4x3DoorWithCenterOutwardAndReverseClosingWaves() {
        // Frame pillar at x=0, z=0; wall sign on SOUTH face (0, 65, 1) facing SOUTH.
        // Glass door at x=1..4, y=64..66, z=0 (4 wide x 3 tall = 12 blocks), bounded by stone at x=5, y=63, y=67.
        putBlock(0, 64, 0, Material.STONE);
        putBlock(0, 65, 0, Material.STONE);
        putBlock(0, 66, 0, Material.STONE);
        Block gateSign = putWallSign(0, 65, 1, BlockFace.SOUTH);

        for (int x = 1; x <= 4; x++) {
            putBlock(x, 63, 0, Material.STONE);
            putBlock(x, 67, 0, Material.STONE);
            for (int y = 64; y <= 66; y++) {
                putBlock(x, y, 0, Material.LIGHT_BLUE_STAINED_GLASS_PANE);
            }
        }
        for (int y = 64; y <= 66; y++) {
            putBlock(5, y, 0, Material.STONE);
        }
        // Perpendicular decorative glass wall touching corner at x=4, z=-1 must NOT be included (1-block thick!)
        for (int y = 64; y <= 66; y++) {
            putBlock(4, y, -1, Material.LIGHT_BLUE_STAINED_GLASS_PANE);
            putBlock(4, y, -2, Material.LIGHT_BLUE_STAINED_GLASS_PANE);
        }

        GlassDoorScanner.ScanResult res = GlassDoorScanner.scan(
                gateSign, blockCompat, defaultMatcher, 24, Collections.<BlockPos>emptySet());

        assertEquals(GlassDoorScanner.Status.FOUND, res.status());
        assertEquals(GlassDoorScanner.HorizontalAxis.X, res.axis());
        assertEquals(12, res.blocks().size());

        // 4 columns (x=1,2,3,4) -> Wave 0: center columns {2, 3} (6 blocks), Wave 1: outer columns {1, 4} (6 blocks)
        assertEquals(2, res.openWaves().size());
        assertEquals(setOf(2, 3), xCoordsOf(res.openWaves().get(0)));
        assertEquals(setOf(1, 4), xCoordsOf(res.openWaves().get(1)));

        // Closing waves must be exact outer-to-center reverse
        assertEquals(2, res.closeWaves().size());
        assertEquals(setOf(1, 4), xCoordsOf(res.closeWaves().get(0)));
        assertEquals(setOf(2, 3), xCoordsOf(res.closeWaves().get(1)));
    }

    @Test
    void oddWidthDoorOpensSingleCenterColumnFirstThenPairsOutward() {
        // Sign facing EAST at (1, 65, 0) attached to pillar (0, 65, 0); Z-plane glass at x=0, z=1..5, y=64..65 (5x2 = 10)
        putBlock(0, 65, 0, Material.STONE);
        Block gateSign = putWallSign(1, 65, 0, BlockFace.EAST);
        for (int z = 1; z <= 5; z++) {
            putBlock(0, 64, z, Material.GLASS);
            putBlock(0, 65, z, Material.GLASS);
        }

        GlassDoorScanner.ScanResult res = GlassDoorScanner.scan(
                gateSign, blockCompat, defaultMatcher, 24, Collections.<BlockPos>emptySet());

        assertEquals(GlassDoorScanner.Status.FOUND, res.status());
        assertEquals(GlassDoorScanner.HorizontalAxis.Z, res.axis());
        assertEquals(10, res.blocks().size());
        assertEquals(3, res.openWaves().size());
        assertEquals(setOf(3), zCoordsOf(res.openWaves().get(0)));
        assertEquals(setOf(2, 4), zCoordsOf(res.openWaves().get(1)));
        assertEquals(setOf(1, 5), zCoordsOf(res.openWaves().get(2)));
        assertEquals(setOf(1, 5), zCoordsOf(res.closeWaves().get(0)));
        assertEquals(setOf(2, 4), zCoordsOf(res.closeWaves().get(1)));
        assertEquals(setOf(3), zCoordsOf(res.closeWaves().get(2)));
    }

    @Test
    void rejectsOversizedGlassWallExceedingMaxDoorBlocks() {
        putBlock(0, 65, 0, Material.STONE);
        Block gateSign = putWallSign(0, 65, 1, BlockFace.SOUTH);
        // 7 wide x 4 tall = 28 blocks > 24 limit
        for (int x = 1; x <= 7; x++) {
            for (int y = 64; y <= 67; y++) {
                putBlock(x, y, 0, Material.GLASS_PANE);
            }
        }

        GlassDoorScanner.ScanResult tooLarge = GlassDoorScanner.scan(
                gateSign, blockCompat, defaultMatcher, 24, Collections.<BlockPos>emptySet());
        assertEquals(GlassDoorScanner.Status.TOO_LARGE, tooLarge.status());
        assertEquals(24, tooLarge.maxLimit());

        // With cap raised to 28, same door succeeds.
        GlassDoorScanner.ScanResult fits = GlassDoorScanner.scan(
                gateSign, blockCompat, defaultMatcher, 28, Collections.<BlockPos>emptySet());
        assertEquals(GlassDoorScanner.Status.FOUND, fits.status());
        assertEquals(28, fits.blocks().size());
    }

    @Test
    void neverIncludesSupportBlockEvenWhenGateSignIsMountedOnGlass() {
        // Gate sign mounted directly onto a glass block at (0, 65, 0)
        putBlock(0, 65, 0, Material.GLASS);
        Block gateSign = putWallSign(0, 65, 1, BlockFace.SOUTH);
        putBlock(1, 65, 0, Material.GLASS);
        putBlock(2, 65, 0, Material.GLASS);

        GlassDoorScanner.ScanResult res = GlassDoorScanner.scan(
                gateSign, blockCompat, defaultMatcher, 24, Collections.<BlockPos>emptySet());

        assertEquals(GlassDoorScanner.Status.FOUND, res.status());
        assertEquals(2, res.blocks().size());
        assertFalse(res.blocks().contains(new BlockPos(WORLD_ID, 0, 65, 0)));
        assertFalse(res.blocks().contains(new BlockPos(WORLD_ID, 0, 65, 1)));
    }

    @Test
    void ceilingHangingSignExcludesSupportBlockAboveEvenWhenGlass() {
        // Ceiling hanging sign at (0, 65, 0) hanging beneath glass block at (0, 66, 0),
        // with glass screen door blocks at (1, 66, 0) and (2, 66, 0)
        putBlock(0, 66, 0, Material.GLASS);
        putBlock(1, 66, 0, Material.GLASS);
        putBlock(2, 66, 0, Material.GLASS);
        Block hangingSign = putBlock(0, 65, 0, Material.SIGN);

        BlockCompat spied = spy(blockCompat);
        doReturn(true).when(spied).isCeilingHangingSign(hangingSign);
        doReturn(false).when(spied).isWallSign(hangingSign);

        GlassDoorScanner.ScanResult res = GlassDoorScanner.scan(
                hangingSign, spied, defaultMatcher, 24, Collections.<BlockPos>emptySet());

        assertEquals(GlassDoorScanner.Status.FOUND, res.status());
        assertEquals(2, res.blocks().size());
        assertFalse(res.blocks().contains(new BlockPos(WORLD_ID, 0, 66, 0)),
                "Support block directly above ceiling hanging sign must never be cleared");
        assertFalse(res.blocks().contains(new BlockPos(WORLD_ID, 0, 65, 0)));
    }

    @Test
    void excludesGlassBlocksSupportingOtherAttachedWallOrCeilingSigns() {
        putBlock(0, 65, 0, Material.STONE);
        Block gateSign = putWallSign(0, 65, 1, BlockFace.SOUTH);
        // Glass door at x=1..3, y=65, z=0; another wall sign is attached to glass at (2, 65, 0) on NORTH face,
        // and a ceiling hanging sign hangs beneath glass at (3, 65, 0).
        putBlock(1, 65, 0, Material.GLASS);
        putBlock(2, 65, 0, Material.GLASS);
        putWallSign(2, 65, -1, BlockFace.NORTH);
        putBlock(3, 65, 0, Material.GLASS);
        Block ceilingSign = putBlock(3, 64, 0, Material.SIGN);

        BlockCompat spied = spy(blockCompat);
        doReturn(true).when(spied).isCeilingHangingSign(ceilingSign);

        GlassDoorScanner.ScanResult res = GlassDoorScanner.scan(
                gateSign, spied, defaultMatcher, 24, Collections.<BlockPos>emptySet());
        assertEquals(GlassDoorScanner.Status.FOUND, res.status());
        assertEquals(Collections.singletonList(new BlockPos(WORLD_ID, 1, 65, 0)), res.blocks(),
                "Blocks supporting other wall or ceiling signs must be excluded from glass door scan");
    }

    @Test
    void singleColumnDoorTouchingLargePerpendicularGlassWallKeepsPrimaryDoor() {
        // Gate sign on SOUTH face of pillar (0, 65, 0) -> preferredAxis = X.
        // Valid 1-column x 2-high glass door at x=1, y=64..65, z=0 (2 blocks along X),
        // touching a huge perpendicular glass wall along Z at x=1, z=1..15, y=64..65 (32 blocks > max 12).
        putBlock(0, 65, 0, Material.STONE);
        Block gateSign = putWallSign(0, 65, 1, BlockFace.SOUTH);
        putBlock(1, 64, 0, Material.GLASS);
        putBlock(1, 65, 0, Material.GLASS);
        for (int z = 1; z <= 15; z++) {
            putBlock(1, 64, z, Material.GLASS);
            putBlock(1, 65, z, Material.GLASS);
        }

        GlassDoorScanner.ScanResult res = GlassDoorScanner.scan(
                gateSign, blockCompat, defaultMatcher, 12, Collections.<BlockPos>emptySet());
        assertEquals(GlassDoorScanner.Status.FOUND, res.status(),
                "Oversized perpendicular partition must not reject valid 1-column primary door");
        assertEquals(GlassDoorScanner.HorizontalAxis.X, res.axis());
        assertEquals(2, res.blocks().size());
    }

    @Test
    void parserAndMetaRecordsHandleAllValidAndInvalidFormats() {
        PsdSignParser.ParseResult nearest = PsdSignParser.parse(
                new String[] {"[Metro:gate]", "Line1", "Central", ""});
        assertTrue(nearest.isSuccess());
        assertEquals(PsdSignParser.Kind.GATE, nearest.value().kind());
        assertEquals(PsdSignParser.BindingMode.NEAREST, nearest.value().bindingMode());

        PsdSignParser.ParseResult fwd = PsdSignParser.parse(
                new String[] {"[metro:signal]", "Line1", "#0", "+"});
        assertTrue(fwd.isSuccess());
        assertEquals(PsdSignParser.Kind.SIGNAL, fwd.value().kind());
        assertEquals(PsdSignParser.BindingMode.BOUND, fwd.value().bindingMode());
        assertEquals(PlatformBound.FORWARD, fwd.value().boundFilter());

        PsdSignParser.ParseResult tag = PsdSignParser.parse(
                new String[] {"[Metro:gate]", "Line1", "Central", "P2"});
        assertTrue(tag.isSuccess());
        assertEquals(PsdSignParser.BindingMode.TAG, tag.value().bindingMode());
        assertEquals(2, tag.value().platformTagNumber());

        PsdSignParser.ParseResult badBinding = PsdSignParser.parse(
                new String[] {"[Metro:gate]", "Line1", "Central", "INVALID"});
        assertFalse(badBinding.isSuccess());
        assertEquals("psd.invalid-binding", badBinding.error().key());

        // Meta serialization round-trip
        BlockPos pos = new BlockPos(WORLD_ID, -12, 65, 34);
        GateRecord gate = new GateRecord(UUID.randomUUID(), UUID.randomUUID(), pos);
        assertEquals(gate, GateRecord.fromMeta(gate.toMetaKey(), gate.toMetaValue()));
        assertNull(GateRecord.fromMeta("signal:bad", gate.toMetaValue()));

        SignalRecord signal = new SignalRecord(UUID.randomUUID(), UUID.randomUUID(), pos);
        assertEquals(signal, SignalRecord.fromMeta(signal.toMetaKey(), signal.toMetaValue()));
        assertNotNull(SignalRecord.fromMeta(signal.toMetaKey(), signal.toMetaValue()));
        assertNull(SignalRecord.fromMeta(signal.toMetaKey(), "not-a-uuid"));
    }

    private Block putBlock(int x, int y, int z, Material material) {
        Block block = makeBlock(x, y, z, material, mock(BlockData.class));
        blocks.put(new BlockPos(WORLD_ID, x, y, z), block);
        return block;
    }

    private Block putWallSign(int x, int y, int z, BlockFace facing) {
        Directional data = mock(Directional.class);
        when(data.getFacing()).thenReturn(facing);
        Material wallSignMat = blockCompat.wallSignMaterials().iterator().next();
        Block block = makeBlock(x, y, z, wallSignMat, data);
        blocks.put(new BlockPos(WORLD_ID, x, y, z), block);
        return block;
    }

    private Block makeBlock(int x, int y, int z, Material material, BlockData data) {
        Block block = mock(Block.class);
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(x);
        when(block.getY()).thenReturn(y);
        when(block.getZ()).thenReturn(z);
        when(block.getType()).thenReturn(material);
        when(block.getBlockData()).thenReturn(data);
        return block;
    }

    private static Set<Integer> xCoordsOf(List<BlockPos> wave) {
        Set<Integer> xs = new HashSet<Integer>();
        for (BlockPos p : wave) {
            xs.add(Integer.valueOf(p.x()));
        }
        return xs;
    }

    private static Set<Integer> zCoordsOf(List<BlockPos> wave) {
        Set<Integer> zs = new HashSet<Integer>();
        for (BlockPos p : wave) {
            zs.add(Integer.valueOf(p.z()));
        }
        return zs;
    }

    private static Set<Integer> setOf(Integer... vals) {
        return new HashSet<Integer>(Arrays.asList(vals));
    }
}
