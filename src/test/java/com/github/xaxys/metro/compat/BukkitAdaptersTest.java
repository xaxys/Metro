package com.github.xaxys.metro.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.SemanticVersion;
import com.github.xaxys.metro.compat.reflect.ServerEnvironment;
import com.github.xaxys.metro.compat.reflect.VersionedDispatcher;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.BaseComponent;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Rail;
import org.bukkit.block.data.type.RedstoneRail;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.entity.Player;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

class BukkitAdaptersTest {

    @Test
    @SuppressWarnings("deprecation")
    void buildsSignMaterialEnumSetExcludingLegacyMaterials() {
        BlockCompat blocks = BlockCompat.createDefault();
        assertTrue(blocks.isSign(Material.SIGN));
        assertTrue(blocks.isStandingSign(Material.SIGN));
        assertFalse(blocks.isWallSign(Material.SIGN));

        assertTrue(blocks.isSign(Material.WALL_SIGN));
        assertTrue(blocks.isWallSign(Material.WALL_SIGN));
        assertTrue(blocks.isWallOrHangingSign(Material.WALL_SIGN));
        assertFalse(blocks.isStandingSign(Material.WALL_SIGN));

        // Legacy constants must never enter the sign sets
        assertFalse(blocks.isSign(Material.LEGACY_SIGN));
        assertFalse(blocks.isSign(Material.LEGACY_WALL_SIGN));
        assertFalse(blocks.isSign(Material.LEGACY_SIGN_POST));
        assertFalse(blocks.isSign(Material.STONE));
        assertFalse(blocks.isSign((Material) null));

        // Also test explicit filtered construction
        BlockCompat subset = new BlockCompat(Arrays.asList(
                Material.WALL_SIGN, Material.LEGACY_WALL_SIGN, Material.STONE, null));
        assertEquals(Collections.singleton(Material.WALL_SIGN), subset.allSignMaterials());
        assertEquals(Collections.singleton(Material.WALL_SIGN), subset.wallSignMaterials());
        assertTrue(subset.standingSignMaterials().isEmpty());
        assertTrue(subset.hangingSignMaterials().isEmpty());
    }

    @Test
    void classifiesSignMaterialNamesAcrossMc1_13Through26x() {
        // 1.13 standing & wall
        assertTrue(BlockCompat.isStandingSignMaterialName("SIGN"));
        assertTrue(BlockCompat.isWallSignMaterialName("WALL_SIGN"));

        // 1.14 - 1.19 wood variants
        assertTrue(BlockCompat.isStandingSignMaterialName("OAK_SIGN"));
        assertTrue(BlockCompat.isWallSignMaterialName("CRIMSON_WALL_SIGN"));
        assertFalse(BlockCompat.isHangingSignMaterialName("CRIMSON_WALL_SIGN"));

        // 1.20 - 26.x hanging signs (ceiling and wall)
        assertTrue(BlockCompat.isSignMaterialName("CHERRY_HANGING_SIGN"));
        assertTrue(BlockCompat.isHangingSignMaterialName("CHERRY_HANGING_SIGN"));
        assertTrue(BlockCompat.isCeilingHangingSignMaterialName("CHERRY_HANGING_SIGN"));
        assertFalse(BlockCompat.isWallHangingSignMaterialName("CHERRY_HANGING_SIGN"));
        assertFalse(BlockCompat.isWallSignMaterialName("CHERRY_HANGING_SIGN"));

        assertTrue(BlockCompat.isSignMaterialName("BAMBOO_WALL_HANGING_SIGN"));
        assertTrue(BlockCompat.isHangingSignMaterialName("BAMBOO_WALL_HANGING_SIGN"));
        assertTrue(BlockCompat.isWallHangingSignMaterialName("BAMBOO_WALL_HANGING_SIGN"));
        assertFalse(BlockCompat.isCeilingHangingSignMaterialName("BAMBOO_WALL_HANGING_SIGN"));
        assertFalse(BlockCompat.isWallSignMaterialName("BAMBOO_WALL_HANGING_SIGN"));

        assertTrue(BlockCompat.isWallSignMaterialName("PALE_OAK_WALL_SIGN"));
        assertTrue(BlockCompat.isCeilingHangingSignMaterialName("PALE_OAK_HANGING_SIGN"));

        // Exclusions
        assertFalse(BlockCompat.isSignMaterialName("LEGACY_SIGN"));
        assertFalse(BlockCompat.isSignMaterialName("LEGACY_WALL_SIGN"));
        assertFalse(BlockCompat.isSignMaterialName("LEGACY_SIGN_POST"));
        assertFalse(BlockCompat.isSignMaterialName("OAK_PLANKS"));
        assertFalse(BlockCompat.isSignMaterialName("REDSTONE_DESIGN"));
        assertFalse(BlockCompat.isSignMaterialName(""));
        assertFalse(BlockCompat.isSignMaterialName(null));
    }

    @Test
    void resolvesWallSignSupportAndAttachedSignsWithoutLoadingUnloadedChunks() {
        BlockCompat blocks = BlockCompat.createDefault();
        World world = mock(World.class);

        // Support block at (-16, 64, 0) in chunk (-1, 0); wall sign at (-17, 64, 0) in chunk (-2, 0) facing WEST
        Block support = mock(Block.class);
        when(support.getWorld()).thenReturn(world);
        when(support.getX()).thenReturn(-16);
        when(support.getY()).thenReturn(64);
        when(support.getZ()).thenReturn(0);
        when(support.getType()).thenReturn(Material.STONE);

        Block westSign = mockWallSign(world, -17, 64, 0, BlockFace.WEST);
        Block eastUnrelatedSign = mockWallSign(world, -15, 64, 0, BlockFace.NORTH);
        Block northSign = mockWallSign(world, -16, 64, -1, BlockFace.NORTH);
        Block southAir = mock(Block.class);
        when(southAir.getType()).thenReturn(Material.AIR);

        // Unloaded chunk (-2, 0): must NOT call world.getBlockAt for (-17, 64, 0)
        when(world.isChunkLoaded(-1, 0)).thenReturn(true);
        when(world.isChunkLoaded(-2, 0)).thenReturn(false);
        when(world.isChunkLoaded(-1, -1)).thenReturn(true);
        when(world.getBlockAt(-16, 64, 0)).thenReturn(support);
        when(world.getBlockAt(-15, 64, 0)).thenReturn(eastUnrelatedSign);
        when(world.getBlockAt(-16, 64, -1)).thenReturn(northSign);
        when(world.getBlockAt(-16, 64, 1)).thenReturn(southAir);

        assertFalse(blocks.getRelativeIfLoaded(support, BlockFace.WEST).isPresent());
        verify(world, never()).getBlockAt(-17, 64, 0);

        // Attached signs from support skips unloaded west chunk and ignores non-attached east sign
        List<Block> attached = blocks.getAttachedWallSigns(support);
        assertEquals(Collections.singletonList(northSign), attached);

        // Now mark chunk (-2, 0) loaded: support lookup and attached detection both work
        when(world.isChunkLoaded(-2, 0)).thenReturn(true);
        when(world.getBlockAt(-17, 64, 0)).thenReturn(westSign);
        assertEquals(Optional.of(support), blocks.getWallSignSupportBlock(westSign));
        assertEquals(Arrays.asList(northSign, westSign), blocks.getAttachedWallSigns(support));
    }

    @Test
    void checksRailsPoweredRailsAndSafeRailShapeUpdates() {
        BlockCompat blocks = BlockCompat.createDefault();

        assertTrue(blocks.isRail(Material.RAIL));
        assertTrue(blocks.isRail(Material.POWERED_RAIL));
        assertTrue(blocks.isRail(Material.DETECTOR_RAIL));
        assertTrue(blocks.isRail(Material.ACTIVATOR_RAIL));
        assertFalse(blocks.isRail(Material.STONE));
        assertTrue(blocks.isPoweredRail(Material.POWERED_RAIL));
        assertFalse(blocks.isPoweredRail(Material.RAIL));

        Block poweredRailBlock = mock(Block.class);
        RedstoneRail poweredData = mock(RedstoneRail.class);
        when(poweredRailBlock.getType()).thenReturn(Material.POWERED_RAIL);
        when(poweredRailBlock.getBlockData()).thenReturn(poweredData);
        when(poweredData.isPowered()).thenReturn(true);
        when(poweredData.getShape()).thenReturn(Rail.Shape.NORTH_SOUTH);
        when(poweredData.getShapes()).thenReturn(EnumSet.of(
                Rail.Shape.NORTH_SOUTH, Rail.Shape.EAST_WEST,
                Rail.Shape.ASCENDING_NORTH, Rail.Shape.ASCENDING_SOUTH,
                Rail.Shape.ASCENDING_EAST, Rail.Shape.ASCENDING_WEST));

        assertTrue(blocks.isRedstoneRailPowered(poweredRailBlock));
        assertTrue(blocks.isActivePoweredRail(poweredRailBlock));
        assertEquals(Optional.of(Rail.Shape.NORTH_SOUTH), blocks.getRailShape(poweredRailBlock));

        // Curved shape unsupported on powered rail -> rejected safely
        assertFalse(blocks.setRailShape(poweredRailBlock, Rail.Shape.NORTH_EAST));
        verify(poweredData, never()).setShape(any());
        verify(poweredRailBlock, never()).setBlockData(any(), anyBoolean());

        // Supported shape applied without neighbour physics by default
        assertTrue(blocks.setRailShape(poweredRailBlock, Rail.Shape.EAST_WEST));
        verify(poweredData).setShape(Rail.Shape.EAST_WEST);
        verify(poweredRailBlock).setBlockData(poweredData, false);

        // Unpowered detector rail is not an active powered rail
        Block detector = mock(Block.class);
        RedstoneRail detectorData = mock(RedstoneRail.class);
        when(detector.getType()).thenReturn(Material.DETECTOR_RAIL);
        when(detector.getBlockData()).thenReturn(detectorData);
        when(detectorData.isPowered()).thenReturn(true);
        assertTrue(blocks.isRedstoneRailPowered(detector));
        assertFalse(blocks.isActivePoweredRail(detector));
    }

    @Test
    void legacySignAccessHandlesLinesWaxingAndNoOpProtector() {
        LegacySignAccess access = new LegacySignAccess();
        Sign sign = mock(Sign.class);
        when(sign.getLines()).thenReturn(new String[] {"[Metro]", "L1", null, "Central"});
        when(sign.getLine(1)).thenReturn("L1");
        when(sign.getLine(2)).thenReturn(null);

        assertArrayEquals(new String[] {"[Metro]", "L1", "", "Central"}, access.getFrontLines(sign));
        assertEquals("L1", access.getFrontLine(sign, 1));
        assertEquals("", access.getFrontLine(sign, 2));

        access.setFrontLines(sign, new String[] {"A", null, "C"});
        verify(sign).setLine(0, "A");
        verify(sign).setLine(1, "");
        verify(sign).setLine(2, "C");
        verify(sign).setLine(3, "");

        assertFalse(access.supportsWaxing());
        assertFalse(access.isWaxed(sign));
        access.setWaxed(sign, true);

        SignChangeEvent event = mock(SignChangeEvent.class);
        assertEquals(SignAccess.Side.FRONT, access.getEditedSide(event));

        Plugin plugin = mock(Plugin.class);
        assertFalse(access.registerSignOpenProtector(plugin, (UUID w, int x, int y, int z) -> true).isPresent());
    }

    @Test
    void signAccessDispatcherProbesSideIndependentlyOfPlayerSignOpenEvent() throws Exception {
        // Verify SignAccess dispatcher only probes Side (not PlayerSignOpenEvent) so Spigot 1.20.0
        // still selects ModernSignAccess (with graceful no-op sign-open protector when the event is absent).
        VersionedDispatcher<SignAccess> dispatcher = SignAccess.createDispatcher();
        java.lang.reflect.Field candidatesField = VersionedDispatcher.class.getDeclaredField("candidates");
        candidatesField.setAccessible(true);
        java.util.List<?> candidates = (java.util.List<?>) candidatesField.get(dispatcher);
        assertEquals(2, candidates.size());
        Object modernCandidate = candidates.get(0);
        java.lang.reflect.Field probesField = modernCandidate.getClass().getDeclaredField("probes");
        probesField.setAccessible(true);
        java.util.List<?> probes = (java.util.List<?>) probesField.get(modernCandidate);
        assertEquals(1, probes.size(), "modern-v1_20 must probe only Side, not PlayerSignOpenEvent");

        SelectionContext sp1200 = SelectionContext.of(
                SemanticVersion.of(1, 20, 0), Collections.<String, String>emptyMap());
        SignAccess resolved = dispatcher.require(sp1200);
        assertEquals("legacy-v1_13", dispatcher.bindingStatus());
        assertFalse(resolved.supportsWaxing());
        assertEquals("modern-v1_20", dispatcher.attempts().get(0).candidateId());
        assertEquals(VersionedDispatcher.Outcome.SKIPPED_PROBE, dispatcher.attempts().get(0).outcome());
    }

    @Test
    void soundCompatPlaysStringKeysAndIgnoresBlankKeys() {
        SoundCompat sounds = new SoundCompat();
        World world = mock(World.class);
        Location loc = new Location(world, 10, 64, 20);
        Player player = mock(Player.class);
        when(player.getLocation()).thenReturn(loc);

        sounds.playSound(player, loc, "block.note_block.bell", 1.0f, 1.2f);
        verify(player).playSound(loc, "block.note_block.bell", 1.0f, 1.2f);

        sounds.playSound(player, "entity.minecart.riding", 0.5f, 1.0f);
        verify(player).playSound(loc, "entity.minecart.riding", 0.5f, 1.0f);

        sounds.playSound(loc, "block.lever.click", 0.8f, 0.9f);
        verify(world).playSound(loc, "block.lever.click", 0.8f, 0.9f);

        sounds.playSound(player, loc, "  ", 1.0f, 1.0f);
        sounds.playSound(new Location(null, 0, 0, 0), "block.lever.click", 1.0f, 1.0f);
    }

    @Test
    void chatCompatSendsActionBarTitleAndFallsBackOnLinkageError() {
        SelectionContext ctx = SelectionContext.of(SemanticVersion.of(1, 20, 4), Collections.emptyMap());
        ChatCompat chat = new ChatCompat(ctx);

        Player player = mock(Player.class);
        Player.Spigot spigot = mock(Player.Spigot.class);
        when(player.spigot()).thenReturn(spigot);

        chat.sendActionBar(player, "Next: Central");
        verify(spigot).sendMessage(eq(ChatMessageType.ACTION_BAR), any(BaseComponent[].class));
        assertEquals("spigot-actionbar", chat.actionBarDispatcher().bindingStatus());

        chat.sendTitle(player, "Central", "Line 1", 5, 30, 10);
        verify(player).sendTitle("Central", "Line 1", 5, 30, 10);

        chat.sendTitle(player, null, null, 0, 10, 0);
        verify(player).sendTitle("", "", 0, 10, 0);

        chat.resetTitle(player);
        verify(player).resetTitle();

        assertEquals(ChatColor.GREEN + "Metro", ChatCompat.translateColorCodes("&aMetro"));

        // LinkageError during action bar delivery falls back to plain chat
        VersionedDispatcher<ChatCompat.ActionBarSender> failing = VersionedDispatcher
                .<ChatCompat.ActionBarSender>builder("action-bar")
                .candidate("broken")
                .factory(() -> (p, m) -> {
                    throw new NoSuchMethodError("spigot");
                })
                .add()
                .fallback("chat-fallback", () -> Player::sendMessage)
                .build();
        ChatCompat fallbackChat = new ChatCompat(ctx, failing);
        fallbackChat.sendActionBar(player, "Fallback text");
        verify(player).sendMessage("Fallback text");
        assertEquals("chat-fallback", fallbackChat.actionBarDispatcher().bindingStatus());
    }

    @Test
    void compatLayerBuildsStructuredKeyValueReport() {
        ServerEnvironment env = ServerEnvironment.builder()
                .minecraftVersion(SemanticVersion.of(1, 20, 4))
                .bukkitVersion("1.20.4-R0.1-SNAPSHOT")
                .paper(true)
                .javaVersion(21)
                .build();
        SelectionContext ctx = SelectionContext.of(SemanticVersion.of(1, 20, 4), Collections.emptyMap());
        CompatLayer layer = CompatLayer.initialize(env, ctx, BlockCompat.createDefault());

        VersionedDispatcher<String> extra = VersionedDispatcher.<String>builder("residence")
                .fallback("residence-v5", () -> "res")
                .build();
        extra.resolve(ctx);

        CompatReport report = layer.report(Collections.singletonList(extra));
        assertEquals(Optional.of("paper"), report.get("server.flavour"));
        assertEquals(Optional.of("1.20.4"), report.get("server.minecraft"));
        assertEquals(Optional.of("21"), report.get("server.java"));
        assertEquals(Optional.of("legacy-v1_13"), report.get("binding.sign-access"));
        assertEquals(Optional.of("spigot-actionbar"), report.get("binding.action-bar"));
        assertEquals(Optional.of("residence-v5"), report.get("binding.residence"));
        assertEquals(Optional.of("false"), report.get("sign.waxing"));
        assertEquals(Optional.of("2"), report.get("sign.materials.total"));
        assertEquals(Optional.of("1"), report.get("sign.materials.wall"));
        assertEquals(Optional.of("0"), report.get("sign.materials.hanging"));
        assertEquals(Optional.of("1"), report.get("sign.materials.standing"));
        assertFalse(report.isEmpty());
        assertTrue(report.size() >= 10);
    }

    private static Block mockWallSign(World world, int x, int y, int z, BlockFace facing) {
        Block block = mock(Block.class);
        WallSign data = mock(WallSign.class);
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(x);
        when(block.getY()).thenReturn(y);
        when(block.getZ()).thenReturn(z);
        when(block.getType()).thenReturn(Material.WALL_SIGN);
        when(block.getBlockData()).thenReturn((BlockData) data);
        when(data.getFacing()).thenReturn(facing);
        return block;
    }
}
