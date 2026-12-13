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
import com.github.xaxys.metro.model.RailShape;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.BaseComponent;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Rail;
import org.bukkit.block.data.type.RedstoneRail;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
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
        // 1.11.2 - 1.12.x standing & wall
        assertTrue(BlockCompat.isSignMaterialName("SIGN_POST"));
        assertTrue(BlockCompat.isStandingSignMaterialName("SIGN_POST"));
        assertFalse(BlockCompat.isWallSignMaterialName("SIGN_POST"));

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
        assertTrue(blocks.isPoweredRailLit(poweredRailBlock));
        assertEquals(Optional.of(RailShape.NORTH_SOUTH), blocks.getRailShape(poweredRailBlock));

        // Curved shape unsupported on powered rail -> rejected safely
        assertFalse(blocks.setRailShape(poweredRailBlock, RailShape.NORTH_EAST));
        verify(poweredData, never()).setShape(any());
        verify(poweredRailBlock, never()).setBlockData(any(), anyBoolean());

        // Supported shape applied without neighbour physics by default
        assertTrue(blocks.setRailShape(poweredRailBlock, RailShape.EAST_WEST));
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
        assertFalse(blocks.isPoweredRailLit(detector));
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
    void soundCompatMapsBellSoundByMinecraftVersionAndKeepsDoorSoundsUnchanged() {
        assertEquals("block.note.pling", SoundCompat.resolveBellSoundKey(SemanticVersion.of(1, 11, 2)));
        assertEquals("block.note.bell", SoundCompat.resolveBellSoundKey(SemanticVersion.of(1, 12, 0)));
        assertEquals("block.note.bell", SoundCompat.resolveBellSoundKey(SemanticVersion.of(1, 12, 2)));
        assertEquals("block.note_block.bell", SoundCompat.resolveBellSoundKey(SemanticVersion.of(1, 13, 0)));
        assertEquals("block.note_block.bell", SoundCompat.resolveBellSoundKey(SemanticVersion.of(1, 13, 2)));
        assertEquals("block.note_block.bell", SoundCompat.resolveBellSoundKey(SemanticVersion.of(26, 4, 0)));
        assertEquals("block.note_block.bell", SoundCompat.resolveBellSoundKey(null));

        World world = mock(World.class);
        Location loc = new Location(world, 0, 64, 0);
        Player player = mock(Player.class);

        SoundCompat sounds111 = new SoundCompat(SemanticVersion.of(1, 11, 2));
        sounds111.playSound(player, loc, SoundCompat.BELL_SOUND_MODERN, 2.0f, 1.0f);
        verify(player).playSound(loc, "block.note.pling", 2.0f, 1.0f);
        sounds111.playSound(loc, "block.iron_door.open", 0.6f, 1.2f);
        verify(world).playSound(loc, "block.iron_door.open", 0.6f, 1.2f);

        SoundCompat sounds112 = new SoundCompat(SemanticVersion.of(1, 12, 2));
        sounds112.playSound(player, loc, SoundCompat.BELL_SOUND_MODERN, 2.0f, 1.0f);
        verify(player).playSound(loc, "block.note.bell", 2.0f, 1.0f);
        sounds112.playSound(loc, "block.iron_door.close", 0.6f, 1.2f);
        verify(world).playSound(loc, "block.iron_door.close", 0.6f, 1.2f);

        SoundCompat sounds113 = new SoundCompat(SemanticVersion.of(1, 13, 2));
        sounds113.playSound(player, loc, SoundCompat.BELL_SOUND_MODERN, 2.0f, 1.0f);
        verify(player).playSound(loc, "block.note_block.bell", 2.0f, 1.0f);
    }

    @Test
    @SuppressWarnings("deprecation")
    void localeCompatSupports1_12GetLocaleAnd1_11SpigotFallbackAndSkipsAbsentEvent() {
        SelectionContext ctx = SelectionContext.of(SemanticVersion.of(1, 12, 2), Collections.emptyMap());
        LocaleCompat modernLocale = new LocaleCompat(ctx);
        assertEquals("bukkit-get-locale", modernLocale.dispatcher().bindingStatus());

        Player player = mock(Player.class);
        when(player.getLocale()).thenReturn("zh_CN");
        assertEquals("zh_CN", modernLocale.getLocale(player));

        // Simulate MC 1.11.2 where Player#getLocale() throws NoSuchMethodError -> falls back to spigot().getLocale()
        Player.Spigot spigot = mock(Player.Spigot.class);
        when(player.spigot()).thenReturn(spigot);
        when(spigot.getLocale()).thenReturn("en_GB");
        VersionedDispatcher<LocaleCompat.LocaleReader> legacyDispatcher = VersionedDispatcher
                .<LocaleCompat.LocaleReader>builder("player-locale")
                .candidate("bukkit-get-locale")
                .factory(() -> p -> {
                    throw new NoSuchMethodError("org.bukkit.entity.Player.getLocale()");
                })
                .add()
                .candidate("spigot-get-locale")
                .probe(LocaleCompat::hasSpigotGetLocale)
                .factory(LocaleCompat::createSpigotLocaleReader)
                .add()
                .fallback("locale-noop", () -> p -> null)
                .build();
        LocaleCompat legacyLocale = new LocaleCompat(
                SelectionContext.of(SemanticVersion.of(1, 11, 2), Collections.emptyMap()),
                legacyDispatcher);
        assertEquals("en_GB", legacyLocale.getLocale(player));
        assertEquals("spigot-get-locale", legacyLocale.dispatcher().bindingStatus());

        // Listener registration skips cleanly when PlayerLocaleChangeEvent is absent (MC 1.11.2)
        Plugin plugin = mock(Plugin.class);
        Server server = mock(Server.class);
        PluginManager pm = mock(PluginManager.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(pm);

        Optional<Listener> skipped = legacyLocale.registerLocaleChangeListener(plugin, (id, loc) -> {}, () -> false);
        assertFalse(skipped.isPresent());
        verify(pm, never()).registerEvents(any(Listener.class), any(Plugin.class));

        // Listener registration succeeds when PlayerLocaleChangeEvent is present (MC 1.12+)
        AtomicReference<String> observed = new AtomicReference<String>();
        Optional<Listener> registered = modernLocale.registerLocaleChangeListener(
                plugin, (id, loc) -> observed.set(loc), () -> true);
        assertTrue(registered.isPresent());
        verify(pm).registerEvents(registered.get(), plugin);
    }

    @Test
    void materialHelpersResolveCrossVersionNamesAndLegacyItemFallback() {
        assertEquals(Material.RAIL, BlockCompat.resolveMaterial("RAIL", "RAILS"));
        assertEquals(Material.IRON_BARS, BlockCompat.resolveMaterial("IRON_BARS", "IRON_FENCE"));
        assertEquals(Material.GLASS_PANE, BlockCompat.resolveMaterial("GLASS_PANE", "THIN_GLASS"));
        assertEquals(Material.RAIL, BlockCompat.defaultRailMaterial());

        assertTrue(BlockCompat.isItemMaterial(Material.EMERALD));
        assertTrue(BlockCompat.isItemMaterial(Material.GOLD_NUGGET));
        assertFalse(BlockCompat.isItemMaterial(Material.AIR));
        assertFalse(BlockCompat.isItemMaterial(Material.WATER));
        assertFalse(BlockCompat.isItemMaterial(null));

        // 1.11.2 / 1.12.0 fallback table verification
        assertTrue(BlockCompat.isLegacyItemMaterialName("EMERALD"));
        assertTrue(BlockCompat.isLegacyItemMaterialName("GOLD_NUGGET"));
        assertTrue(BlockCompat.isLegacyItemMaterialName("SIGN"));
        assertFalse(BlockCompat.isLegacyItemMaterialName("SIGN_POST"));
        assertFalse(BlockCompat.isLegacyItemMaterialName("WALL_SIGN"));
        assertFalse(BlockCompat.isLegacyItemMaterialName("WATER"));
        assertFalse(BlockCompat.isLegacyItemMaterialName("STATIONARY_LAVA"));
        assertFalse(BlockCompat.isLegacyItemMaterialName("PISTON_EXTENSION"));
        assertFalse(BlockCompat.isLegacyItemMaterialName("AIR"));
        assertFalse(BlockCompat.isLegacyItemMaterialName("LEGACY_STONE"));

        // ModernBlockAccess restores legacy:MAT:DATA snapshots cleanly across 1.12 -> 1.13+ upgrades
        ModernBlockAccess access = new ModernBlockAccess(s -> mock(BlockData.class));
        Block target = mock(Block.class);
        assertTrue(access.restoreBlockState(target, "legacy:STAINED_GLASS_PANE:3"));
        verify(target).setType(Material.LIGHT_BLUE_STAINED_GLASS_PANE, false);
        assertTrue(access.restoreBlockState(target, "legacy:THIN_GLASS:0"));
        verify(target).setType(Material.GLASS_PANE, false);
        assertTrue(access.restoreBlockState(target, "legacy:IRON_FENCE:0"));
        verify(target).setType(Material.IRON_BARS, false);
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
        assertEquals(Optional.of("modern-v1_13"), report.get("binding.block-access"));
        assertEquals(Optional.of("legacy-v1_13"), report.get("binding.sign-access"));
        assertEquals(Optional.of("spigot-actionbar"), report.get("binding.action-bar"));
        assertEquals(Optional.of("bukkit-get-locale"), report.get("binding.player-locale"));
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
