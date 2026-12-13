package com.github.xaxys.metro.compat.v1_12;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyByte;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.github.xaxys.metro.compat.BlockAccess;
import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.compat.CompatLayer;
import com.github.xaxys.metro.compat.SoundCompat;
import com.github.xaxys.metro.compat.reflect.Reflect;
import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.SemanticVersion;
import com.github.xaxys.metro.compat.reflect.ServerEnvironment;
import com.github.xaxys.metro.compat.reflect.VersionedDispatcher;
import com.github.xaxys.metro.config.PsdConfig;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.RailShape;
import com.github.xaxys.metro.psd.DoorMaterialMatcher;
import java.util.Arrays;
import java.util.Collections;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.junit.jupiter.api.Test;

/**
 * Tests executed directly on the genuine {@code spigot-api:1.12.2-R0.1-SNAPSHOT} classpath (where
 * {@code org.bukkit.block.data.*} and {@code Material.RAIL} do not exist in the JVM).
 */
@SuppressWarnings("deprecation")
class LegacyBlockAccessV112Test {

    @Test
    void dispatcherSelectsLegacyBlockAccessAndBlockCompatClassifies1_12Materials() {
        assertFalse(Reflect.hasClass(BlockAccess.BLOCK_DATA_CLASS),
                "v1_12Test classpath must genuinely lack org.bukkit.block.data.BlockData");

        SelectionContext ctx112 = SelectionContext.of(
                SemanticVersion.of(1, 12, 2), Collections.<String, String>emptyMap());
        VersionedDispatcher<BlockAccess> dispatcher = BlockAccess.createDispatcher();
        BlockAccess access = dispatcher.require(ctx112);
        assertEquals("legacy-v1_12", dispatcher.bindingStatus());
        assertTrue(access instanceof LegacyBlockAccess);

        BlockCompat blocks = BlockCompat.createDefault(access);
        // On 1.11.2 - 1.12.2: SIGN_POST and WALL_SIGN are blocks; SIGN is the item and must be excluded!
        assertTrue(blocks.isSign(Material.WALL_SIGN));
        assertTrue(blocks.isWallSign(Material.WALL_SIGN));
        assertTrue(blocks.isSign(Material.SIGN_POST));
        assertTrue(blocks.isStandingSign(Material.SIGN_POST));
        assertFalse(blocks.isSign(Material.SIGN), "Pre-1.13 Material.SIGN is an item, not a block");
        assertTrue(blocks.hangingSignMaterials().isEmpty());

        // Rail resolution uses Material.RAILS seamlessly
        assertEquals(Material.RAILS, BlockCompat.defaultRailMaterial());
        assertEquals(Material.RAILS, BlockCompat.resolveMaterial("RAIL", "RAILS"));
        assertEquals(Material.IRON_FENCE, BlockCompat.resolveMaterial("IRON_BARS", "IRON_FENCE"));
        assertEquals(Material.THIN_GLASS, BlockCompat.resolveMaterial("GLASS_PANE", "THIN_GLASS"));
        assertTrue(blocks.isRail(Material.RAILS));
        assertTrue(blocks.isRegularRail(Material.RAILS));
        assertTrue(blocks.isRail(Material.POWERED_RAIL));
        assertTrue(blocks.isPoweredRail(Material.POWERED_RAIL));
        assertFalse(blocks.isRegularRail(Material.POWERED_RAIL));

        // PSD default door matcher matches pre-1.13 glass/pane/iron fence materials
        DoorMaterialMatcher matcher = new DoorMaterialMatcher(PsdConfig.DEFAULT_DOOR_MATERIALS);
        assertTrue(matcher.matches(Material.GLASS));
        assertTrue(matcher.matches(Material.THIN_GLASS));
        assertTrue(matcher.matches(Material.STAINED_GLASS));
        assertTrue(matcher.matches(Material.STAINED_GLASS_PANE));
        assertTrue(matcher.matches(Material.IRON_FENCE));
        assertFalse(matcher.matches(Material.STONE));

        // CompatLayer initializes cleanly on 1.12.2 and maps bell sound to block.note.bell
        ServerEnvironment env = ServerEnvironment.builder()
                .minecraftVersion(SemanticVersion.of(1, 12, 2))
                .bukkitVersion("1.12.2-R0.1-SNAPSHOT")
                .javaVersion(8)
                .build();
        CompatLayer layer = CompatLayer.initialize(env, ctx112, blocks);
        assertEquals("legacy-v1_12", layer.blockAccessDispatcher().bindingStatus());
        assertEquals(SoundCompat.BELL_SOUND_1_12, layer.sounds().bellSoundKey());
    }

    @Test
    void railShapes0Through9AndPoweredRailBit0x8RoundTripCorrectly() {
        LegacyBlockAccess access = new LegacyBlockAccess();

        // Regular RAILS: all 10 vanilla shapes (0..9)
        RailShape[] expected = {
            RailShape.NORTH_SOUTH,
            RailShape.EAST_WEST,
            RailShape.ASCENDING_EAST,
            RailShape.ASCENDING_WEST,
            RailShape.ASCENDING_NORTH,
            RailShape.ASCENDING_SOUTH,
            RailShape.SOUTH_EAST,
            RailShape.SOUTH_WEST,
            RailShape.NORTH_WEST,
            RailShape.NORTH_EAST
        };
        for (int code = 0; code < expected.length; code++) {
            final byte[] raw = new byte[] {(byte) code};
            Block rail = mockLegacyBlock(null, 0, 64, 0, Material.RAILS, raw);
            assertEquals(Optional.of(expected[code]), access.getRailShape(rail));

            // Write another shape then write back expected[code]
            RailShape other = expected[(code + 1) % expected.length];
            assertTrue(access.setRailShape(rail, other, false));
            assertEquals((byte) other.legacyData(), raw[0]);
            assertEquals(Optional.of(other), access.getRailShape(rail));

            assertTrue(access.setRailShape(rail, expected[code], true));
            assertEquals((byte) code, raw[0]);
        }

        // Powered rail: bit 0x8 is powered state, lower 3 bits (0..5) are shape; curves (6..9) rejected
        final byte[] litPoweredRaw = new byte[] {(byte) (0x08 | 1)}; // lit EAST_WEST
        Block powered = mockLegacyBlock(null, 1, 64, 0, Material.POWERED_RAIL, litPoweredRaw);
        assertTrue(access.isRedstoneRailPowered(powered));
        assertTrue(access.isPoweredRailLit(powered));
        assertEquals(Optional.of(RailShape.EAST_WEST), access.getRailShape(powered));

        // Changing shape on lit powered rail preserves bit 0x8
        assertTrue(access.setRailShape(powered, RailShape.ASCENDING_NORTH, false));
        assertEquals((byte) (0x08 | 4), litPoweredRaw[0]);
        assertTrue(access.isPoweredRailLit(powered));
        assertEquals(Optional.of(RailShape.ASCENDING_NORTH), access.getRailShape(powered));

        // Curved shape on powered rail rejected without touching setData
        assertFalse(access.setRailShape(powered, RailShape.SOUTH_EAST, false));
        assertFalse(access.setRailShape(powered, RailShape.NORTH_EAST, false));
        assertEquals((byte) (0x08 | 4), litPoweredRaw[0]);

        // Unlit powered rail: bit 0x8 clear
        final byte[] unlitRaw = new byte[] {(byte) 0};
        Block unlit = mockLegacyBlock(null, 2, 64, 0, Material.POWERED_RAIL, unlitRaw);
        assertFalse(access.isRedstoneRailPowered(unlit));
        assertFalse(access.isPoweredRailLit(unlit));
        assertEquals(Optional.of(RailShape.NORTH_SOUTH), access.getRailShape(unlit));

        // Lit detector rail isRedstoneRailPowered=true, isPoweredRailLit=false
        Block detector = mockLegacyBlock(null, 3, 64, 0, Material.DETECTOR_RAIL, new byte[] {(byte) (0x08 | 1)});
        assertTrue(access.isRedstoneRailPowered(detector));
        assertFalse(access.isPoweredRailLit(detector));
    }

    @Test
    void wallSignFacingBytes2Through5AndSupportLookupRespectLoadedChunks() {
        LegacyBlockAccess access = new LegacyBlockAccess();
        assertEquals(BlockFace.NORTH, LegacyBlockAccess.legacyWallSignFacing(2));
        assertEquals(BlockFace.SOUTH, LegacyBlockAccess.legacyWallSignFacing(3));
        assertEquals(BlockFace.WEST, LegacyBlockAccess.legacyWallSignFacing(4));
        assertEquals(BlockFace.EAST, LegacyBlockAccess.legacyWallSignFacing(5));
        assertEquals(null, LegacyBlockAccess.legacyWallSignFacing(0));
        assertEquals(null, LegacyBlockAccess.legacyWallSignFacing(6));

        World world = mock(World.class);
        Block support = mockLegacyBlock(world, 0, 65, 0, Material.STONE, new byte[] {0});
        Block northSign = mockLegacyBlock(world, 0, 65, -1, Material.WALL_SIGN, new byte[] {2}); // facing NORTH
        Block southSign = mockLegacyBlock(world, 0, 65, 1, Material.WALL_SIGN, new byte[] {3});  // facing SOUTH
        Block westSign = mockLegacyBlock(world, -1, 65, 0, Material.WALL_SIGN, new byte[] {4});  // facing WEST (chunk -1,0)
        Block eastUnrelated = mockLegacyBlock(world, 1, 65, 0, Material.WALL_SIGN, new byte[] {2}); // facing NORTH, not attached

        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        when(world.isChunkLoaded(0, -1)).thenReturn(true);
        when(world.isChunkLoaded(-1, 0)).thenReturn(false); // unloaded chunk!
        when(world.getBlockAt(0, 65, 0)).thenReturn(support);
        when(world.getBlockAt(0, 65, -1)).thenReturn(northSign);
        when(world.getBlockAt(0, 65, 1)).thenReturn(southSign);
        when(world.getBlockAt(1, 65, 0)).thenReturn(eastUnrelated);

        assertEquals(Optional.of(BlockFace.NORTH), access.getWallSignFacing(northSign));
        assertEquals(Optional.of(support), access.getWallSignSupportBlock(northSign));
        assertEquals(Optional.of(support), access.getWallSignSupportBlock(southSign));

        // Attached signs skip unloaded west chunk (-1, 0) and unrelated east sign
        assertEquals(Arrays.asList(northSign, southSign), access.getAttachedWallSigns(support));
        verify(world, never()).getBlockAt(-1, 65, 0);

        // Mark (-1, 0) loaded -> westSign now detected!
        when(world.isChunkLoaded(-1, 0)).thenReturn(true);
        when(world.getBlockAt(-1, 65, 0)).thenReturn(westSign);
        assertEquals(Optional.of(support), access.getWallSignSupportBlock(westSign));
        assertEquals(Arrays.asList(northSign, southSign, westSign), access.getAttachedWallSigns(support));

        // Standing sign post rotatable facing
        Block post = mockLegacyBlock(world, 5, 65, 5, Material.SIGN_POST, new byte[] {8});
        assertTrue(access.isStandingSign(post));
        assertEquals(Optional.of(BlockFace.NORTH), access.getRotatableFacing(post));
        assertFalse(access.isHangingSign(post));
        assertFalse(access.isCeilingHangingSign(post));
    }

    @Test
    void leverBit0x8TogglePreservesOrientationAndNotifiesAttachedSupportBlock() {
        LegacyBlockAccess access = new LegacyBlockAccess();

        // Exhaustively verify all 8 orientation codes (0..7)
        BlockFace[] expectedSupport = {
            BlockFace.UP,    // 0: ceiling X
            BlockFace.WEST,  // 1: wall facing EAST -> support WEST
            BlockFace.EAST,  // 2: wall facing WEST -> support EAST
            BlockFace.NORTH, // 3: wall facing SOUTH -> support NORTH
            BlockFace.SOUTH, // 4: wall facing NORTH -> support SOUTH
            BlockFace.DOWN,  // 5: floor Z
            BlockFace.DOWN,  // 6: floor X
            BlockFace.UP     // 7: ceiling Z
        };
        for (int orient = 0; orient < 8; orient++) {
            assertEquals(expectedSupport[orient], LegacyBlockAccess.legacyLeverSupportFace(orient),
                    "Orientation " + orient);

            World world = mock(World.class);
            when(world.isChunkLoaded(0, 0)).thenReturn(true);
            when(world.isChunkLoaded(-1, 0)).thenReturn(true);
            when(world.isChunkLoaded(0, -1)).thenReturn(true);

            final byte[] leverRaw = new byte[] {(byte) orient};
            Block lever = mockLegacyBlock(world, 0, 65, 0, Material.LEVER, leverRaw);

            BlockFace sf = expectedSupport[orient];
            int sx = sf.getModX();
            int sy = 65 + sf.getModY();
            int sz = sf.getModZ();
            final byte[] supportRaw = new byte[] {0};
            Block support = mockLegacyBlock(world, sx, sy, sz, Material.STONE, supportRaw);
            AtomicInteger supportUpdates = new AtomicInteger(0);
            BlockState supportState = mock(BlockState.class);
            when(supportState.update(true, true)).thenAnswer(inv -> {
                supportUpdates.incrementAndGet();
                return true;
            });
            when(support.getState()).thenReturn(supportState);
            when(world.getBlockAt(sx, sy, sz)).thenReturn(support);

            assertFalse(access.isLeverPowered(lever));
            assertTrue(access.setLeverPowered(lever, true));
            assertTrue(access.isLeverPowered(lever));
            assertEquals((byte) (orient | 0x08), leverRaw[0]);
            verify(lever).setData((byte) (orient | 0x08), true);
            verify(support).setData((byte) 0, true);
            assertEquals(1, supportUpdates.get());

            // Toggling OFF clears bit 0x8 and preserves orientation bits
            assertTrue(access.setLeverPowered(lever, false));
            assertFalse(access.isLeverPowered(lever));
            assertEquals((byte) orient, leverRaw[0]);
            verify(lever).setData((byte) orient, true);
            assertEquals(2, supportUpdates.get());
        }
    }

    @Test
    void legacyAndModernBlockStateSerializationRoundTripsCleanly() {
        LegacyBlockAccess access = new LegacyBlockAccess();

        final byte[] raw = new byte[] {3};
        Block pane = mockLegacyBlock(null, 1, 65, 2, Material.STAINED_GLASS_PANE, raw);
        String serialized = access.serializeBlockState(pane);
        assertEquals("legacy:STAINED_GLASS_PANE:3", serialized);

        // Simulate clearing to air then restoring from legacy string
        final Material[] currentType = new Material[] {Material.AIR};
        final byte[] currentData = new byte[] {0};
        Block target = mock(Block.class);
        when(target.getType()).thenAnswer(inv -> currentType[0]);
        when(target.getData()).thenAnswer(inv -> currentData[0]);
        doAnswer(inv -> {
            currentType[0] = inv.getArgument(0);
            return null;
        }).when(target).setType(org.mockito.ArgumentMatchers.any(Material.class), anyBoolean());
        doAnswer(inv -> {
            currentData[0] = inv.getArgument(0);
            return null;
        }).when(target).setData(anyByte(), anyBoolean());

        assertTrue(access.restoreBlockState(target, serialized));
        assertEquals(Material.STAINED_GLASS_PANE, currentType[0]);
        assertEquals((byte) 3, currentData[0]);
        verify(target).setType(Material.STAINED_GLASS_PANE, false);
        verify(target).setData((byte) 3, false);

        // Also supports restoring modern 1.13+ BlockData strings onto 1.12.2 blocks!
        assertTrue(access.restoreBlockState(target, "minecraft:red_stained_glass_pane[east=true,west=true]"));
        assertEquals(Material.STAINED_GLASS_PANE, currentType[0]);
        assertEquals((byte) 14, currentData[0]);

        assertTrue(access.restoreBlockState(target, "minecraft:glass_pane[north=true]"));
        assertEquals(Material.THIN_GLASS, currentType[0]);
        assertEquals((byte) 0, currentData[0]);

        assertTrue(access.restoreBlockState(target, "minecraft:iron_bars"));
        assertEquals(Material.IRON_FENCE, currentType[0]);
        assertEquals((byte) 0, currentData[0]);

        assertThrows(IllegalArgumentException.class, () -> access.restoreBlockState(target, "legacy:BADFORMAT"));
        assertThrows(IllegalArgumentException.class, () -> access.restoreBlockState(target, "legacy:GLASS:notanint"));
    }

    @Test
    void coreMetroClassesLoadCleanlyOn1_12ClasspathWithoutBlockData() throws Exception {
        String[] coreClasses = {
            "com.github.xaxys.metro.MetroPlugin",
            "com.github.xaxys.metro.model.Direction",
            "com.github.xaxys.metro.model.RailShape",
            "com.github.xaxys.metro.compat.BlockAccess",
            "com.github.xaxys.metro.compat.BlockCompat",
            "com.github.xaxys.metro.compat.CompatLayer",
            "com.github.xaxys.metro.compat.LocaleCompat",
            "com.github.xaxys.metro.compat.SoundCompat",
            "com.github.xaxys.metro.runtime.ActiveTrip",
            "com.github.xaxys.metro.runtime.CartPhysics",
            "com.github.xaxys.metro.runtime.CartService",
            "com.github.xaxys.metro.listener.WorldListener",
            "com.github.xaxys.metro.i18n.LocaleResolver",
            "com.github.xaxys.metro.fare.FareService",
            "com.github.xaxys.metro.config.PsdConfig",
            "com.github.xaxys.metro.psd.DoorMaterialMatcher",
            "com.github.xaxys.metro.psd.SignalService",
            "com.github.xaxys.metro.psd.ScreenDoor",
            "com.github.xaxys.metro.psd.PsdManager",
            "com.github.xaxys.metro.service.SignRenderer",
            "com.github.xaxys.metro.integration.coreprotect.CoreProtectHook",
            "com.github.xaxys.metro.integration.protection.GriefPreventionHook",
            "com.github.xaxys.metro.integration.protection.TownyHook"
        };
        for (String name : coreClasses) {
            Class<?> cls = Class.forName(name, false, LegacyBlockAccessV112Test.class.getClassLoader());
            assertNotNull(cls);
            // Force verification of all declared method/field signatures!
            assertNotNull(cls.getDeclaredMethods());
            assertNotNull(cls.getDeclaredFields());
        }
        // Also execute Direction <clinit> and rail shape conversion directly on 1.12.2!
        assertEquals(RailShape.EAST_WEST, Direction.EAST.toRailShape());
        assertEquals(Direction.ASCENDING_EAST, Direction.fromRailShape(RailShape.ASCENDING_EAST));
    }

    private static Block mockLegacyBlock(World world, int x, int y, int z, Material type, byte[] dataHolder) {
        Block block = mock(Block.class);
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(x);
        when(block.getY()).thenReturn(y);
        when(block.getZ()).thenReturn(z);
        when(block.getType()).thenReturn(type);
        when(block.getData()).thenAnswer(inv -> dataHolder[0]);
        doAnswer(inv -> {
            dataHolder[0] = inv.getArgument(0);
            return null;
        }).when(block).setData(anyByte(), anyBoolean());
        return block;
    }
}
