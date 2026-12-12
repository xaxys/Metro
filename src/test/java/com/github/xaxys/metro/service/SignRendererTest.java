package com.github.xaxys.metro.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.logging.Logger;

import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;
import org.bukkit.block.data.Rotatable;
import org.bukkit.block.data.type.WallSign;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.compat.SignAccess;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.config.SignConfig;
import com.github.xaxys.metro.i18n.CatalogLoader;
import com.github.xaxys.metro.i18n.LocaleCatalog;
import com.github.xaxys.metro.i18n.LocaleResolver;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.i18n.MessageTemplate;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.model.RouterRule;
import com.github.xaxys.metro.state.MetroRegistry;

class SignRendererTest {

    private static final UUID WORLD_ID = UUID.fromString("00000000-0000-0000-0000-000000000101");

    private MetroRegistry registry;
    private World world;
    private WorldLookup worlds;
    private BlockCompat blockCompat;
    private MessageService messages;
    private MetroConfig config;
    private AuditGateway audit;
    private SignAccess signAccess;

    @BeforeEach
    void setUp() {
        registry = new MetroRegistry();
        world = mock(World.class);
        when(world.getUID()).thenReturn(WORLD_ID);
        when(world.getName()).thenReturn("world");
        worlds = new WorldLookup() {
            @Override
            public World getWorld(UUID worldId) {
                return WORLD_ID.equals(worldId) ? world : null;
            }
        };
        blockCompat = BlockCompat.createDefault();
        messages = createMessages("en_us");
        config = MetroConfig.defaults();
        audit = mock(AuditGateway.class);
        signAccess = createWaxCapableSignAccess();
    }

    @Test
    void rendersPlatformAndRouterSignTemplatesInDefaultLocale() {
        UUID lineId = UUID.randomUUID();
        UUID s0Id = UUID.randomUUID();
        UUID s1Id = UUID.randomUUID();
        MetroLine line = new MetroLine(lineId, "Red", LineMode.NORMAL, 0.4, null);
        MetroStation s0 = new MetroStation(s0Id, lineId, 0, "Alpha");
        MetroStation s1 = new MetroStation(s1Id, lineId, 1, "Beta");
        List<MetroStation> stations = Arrays.asList(s0, s1);

        MetroPlatform forwardP = new MetroPlatform(
                UUID.randomUUID(), s0Id, 1, new BlockPos(WORLD_ID, 0, 65, 0),
                Direction.SOUTH, Direction.EAST, PlatformBound.FORWARD, s1Id);
        MetroPlatform arrivalOnlyP = new MetroPlatform(
                UUID.randomUUID(), s0Id, 2, new BlockPos(WORLD_ID, 0, 65, 2),
                Direction.NORTH, Direction.WEST, PlatformBound.BACKWARD, null);
        MetroRouter router = new MetroRouter(
                UUID.randomUUID(), lineId, 1, new BlockPos(WORLD_ID, 5, 63, 0),
                Direction.WEST, RouterRule.parse("0,2-5E"), RouterRule.matchAll(Direction.NORTH));

        SignRenderer renderer = newRenderer();
        String[] activeLines = renderer.renderPlatformLines(line, s0, forwardP, stations);
        assertEquals(ChatColor.translateAlternateColorCodes('&', "&a[&3&lMetro&a]"), activeLines[0]);
        assertEquals(ChatColor.translateAlternateColorCodes('&', "Red &7[0+]"), activeLines[1]);
        assertEquals(ChatColor.translateAlternateColorCodes('&', "&8> &5Beta &8<"), activeLines[2]);
        assertEquals("Alpha", activeLines[3]);

        String[] arrivalLines = renderer.renderPlatformLines(line, s0, arrivalOnlyP, stations);
        assertEquals(ChatColor.translateAlternateColorCodes('&', "Red &7[0-]"), arrivalLines[1]);
        assertEquals(ChatColor.translateAlternateColorCodes('&', "&7[Arrival Only]"), arrivalLines[2]);

        String[] routerLines = renderer.renderRouterLines(line, router);
        assertEquals(ChatColor.translateAlternateColorCodes('&', "&a[&3&lMetro&a]"), routerLines[0]);
        assertEquals("Red", routerLines[1]);
        assertEquals(ChatColor.translateAlternateColorCodes('&', "&l0,2-5E"), routerLines[2]);
        assertEquals(ChatColor.translateAlternateColorCodes('&', "&l[*]N"), routerLines[3]);
    }

    @Test
    void rendersSignWithWaxAndAuditLogAndSkipsRedundantWrites() {
        BlockPos pos = new BlockPos(WORLD_ID, 10, 65, 10);
        MetroPlatform platform = registerTwoStationLine(pos, new BlockPos(WORLD_ID, 40, 65, 10));

        SignHolder holder = mockWallSign(pos, BlockFace.SOUTH, new String[] {"[Metro]", "L1", "0E+", "A"}, false);
        when(world.isChunkLoaded(pos.chunkX(), pos.chunkZ())).thenReturn(true);

        SignRenderer renderer = newRenderer();
        SignRenderer.RenderStatus first = renderer.renderPlatformSign(platform, "Steve", false);
        assertEquals(SignRenderer.RenderStatus.UPDATED, first);
        assertTrue(holder.waxed);
        assertEquals(ChatColor.translateAlternateColorCodes('&', "&a[&3&lMetro&a]"), holder.lines[0]);
        verify(holder.sign, times(1)).update();
        verify(audit, times(1)).logSignEdit(eq("Steve"), any(BlockState.class), any(BlockState.class));

        // Second render with identical lines and wax state -> UNCHANGED, no write, no duplicate audit
        SignRenderer.RenderStatus second = renderer.renderPlatformSign(platform, "Steve", false);
        assertEquals(SignRenderer.RenderStatus.UNCHANGED, second);
        verify(holder.sign, times(1)).update();
        verify(audit, times(1)).logSignEdit(eq("Steve"), any(BlockState.class), any(BlockState.class));
    }

    @Test
    void clearSignBlanksLinesUnwaxesKeepsSignBlockAndLogsAudit() {
        BlockPos pos = new BlockPos(WORLD_ID, 12, 65, 12);
        SignHolder holder = mockWallSign(pos, BlockFace.SOUTH, new String[] {"Title", "L1 [0]", "> B <", "A"}, true);
        when(world.isChunkLoaded(pos.chunkX(), pos.chunkZ())).thenReturn(true);

        SignRenderer renderer = newRenderer();
        SignRenderer.ClearResult result = renderer.clearSigns(Collections.singletonList(pos), "Admin", false);
        assertEquals(1, result.cleared());
        assertEquals(0, result.missing());
        assertArrayEquals(new String[] {"", "", "", ""}, holder.lines);
        assertFalse(holder.waxed);
        verify(holder.sign, times(1)).update();
        // MUST keep the sign block intact (never setType)
        verify(holder.block, never()).setType(any(Material.class));
        verify(audit, times(1)).logSignEdit(eq("Admin"), any(BlockState.class), any(BlockState.class));
    }

    @Test
    void neverRecreatesMissingBlocksAndRespectsChunkLoadFlag() {
        BlockPos missingPos = new BlockPos(WORLD_ID, 2, 65, 2);
        BlockPos unloadedPos = new BlockPos(WORLD_ID, 160, 65, 160);
        MetroPlatform p1 = registerTwoStationLine(missingPos, unloadedPos);
        MetroPlatform p2 = registry.platformAtSign(unloadedPos);

        // Missing sign block is AIR in loaded chunk
        Block airBlock = mock(Block.class);
        when(airBlock.getType()).thenReturn(Material.AIR);
        when(world.isChunkLoaded(missingPos.chunkX(), missingPos.chunkZ())).thenReturn(true);
        when(world.getBlockAt(missingPos.x(), missingPos.y(), missingPos.z())).thenReturn(airBlock);

        // Second sign is in an unloaded chunk
        SignHolder unloadedHolder = mockWallSign(
                unloadedPos, BlockFace.SOUTH, new String[] {"old", "old", "old", "old"}, false);
        when(world.isChunkLoaded(unloadedPos.chunkX(), unloadedPos.chunkZ())).thenReturn(false);

        SignRenderer renderer = newRenderer();

        // Event path: allowChunkLoad = false -> must NOT call world.getBlockAt for unloadedPos!
        SignRenderer.BatchResult eventBatch = renderer.refreshPositions(
                Arrays.asList(missingPos, unloadedPos), "Steve", false);
        assertEquals(1, eventBatch.missingSigns());
        assertEquals(1, eventBatch.skippedSigns());
        assertEquals(0, eventBatch.updatedSigns());
        verify(airBlock, never()).setType(any(Material.class));
        verify(world, never()).getBlockAt(unloadedPos.x(), unloadedPos.y(), unloadedPos.z());

        // Clear on missing block also never recreates block
        assertEquals(SignRenderer.RenderStatus.MISSING_SIGN, renderer.clearSign(missingPos, "Admin", false));
        verify(airBlock, never()).setType(any(Material.class));

        // Admin command path: allowChunkLoad = true -> loads and updates unloadedPos
        SignRenderer.RenderStatus adminStatus = renderer.renderPlatformSign(p2, "Admin", true);
        assertEquals(SignRenderer.RenderStatus.UPDATED, adminStatus);
        assertTrue(unloadedHolder.waxed);
        verify(world, times(1)).getBlockAt(unloadedPos.x(), unloadedPos.y(), unloadedPos.z());

        // Platform p1 still missing without creating anything
        assertEquals(SignRenderer.RenderStatus.MISSING_SIGN, renderer.renderPlatformSign(p1, "Admin", true));
    }

    @Test
    void ensureWaxedOnlyWaxesRegisteredLoadedSignWithoutAuditSpam() {
        BlockPos pos = new BlockPos(WORLD_ID, 20, 65, 20);
        registerTwoStationLine(pos, new BlockPos(WORLD_ID, 30, 65, 20));
        SignHolder holder = mockWallSign(pos, BlockFace.EAST, new String[] {"a", "b", "c", "d"}, false);
        when(world.isChunkLoaded(pos.chunkX(), pos.chunkZ())).thenReturn(true);

        SignRenderer renderer = newRenderer();
        assertTrue(renderer.ensureWaxed(pos));
        assertTrue(holder.waxed);
        verify(holder.sign, times(1)).update();
        verify(audit, never()).logSignEdit(any(), any(), any());

        // Already waxed -> false
        assertFalse(renderer.ensureWaxed(pos));

        // Unregistered pos -> false
        assertFalse(renderer.ensureWaxed(new BlockPos(WORLD_ID, 99, 65, 99)));
    }

    @Test
    void resolvesSignTypesAndFacingsIncludingRotatable() {
        SignRenderer renderer = newRenderer();

        Block wallSign = mock(Block.class);
        WallSign wallData = mock(WallSign.class);
        when(wallSign.getType()).thenReturn(Material.WALL_SIGN);
        when(wallSign.getBlockData()).thenReturn(wallData);
        when(wallData.getFacing()).thenReturn(BlockFace.NORTH);
        assertTrue(renderer.isAllowedSignBlock(wallSign));
        assertEquals(Direction.NORTH, renderer.resolveSignFacing(wallSign));
        assertEquals(Direction.NORTH, renderer.resolveCardinalFacing(wallSign));

        Block standingSign = mock(Block.class);
        Rotatable rot = mock(Rotatable.class);
        when(standingSign.getType()).thenReturn(Material.SIGN);
        when(standingSign.getBlockData()).thenReturn(rot);
        when(rot.getRotation()).thenReturn(BlockFace.SOUTH_EAST);
        assertFalse(renderer.isAllowedSignBlock(standingSign));
        assertEquals(Direction.SOUTH_EAST, renderer.resolveSignFacing(standingSign));
        assertNull(renderer.resolveCardinalFacing(standingSign));

        // Disable waxing in config
        config = new MetroConfig(
                false, config.locale(), config.storage(), config.cart(),
                new SignConfig(false, false), config.disabledWorlds(),
                config.migration(), config.integration(), config.fare(), config.psd());
        BlockPos pos = new BlockPos(WORLD_ID, 3, 65, 3);
        MetroPlatform p = registerTwoStationLine(pos, new BlockPos(WORLD_ID, 9, 65, 3));
        SignHolder h = mockWallSign(pos, BlockFace.SOUTH, new String[] {"", "", "", ""}, false);
        when(world.isChunkLoaded(pos.chunkX(), pos.chunkZ())).thenReturn(true);
        renderer.renderPlatformSign(p, "Steve", false);
        assertFalse(h.waxed);
    }

    private MetroPlatform registerTwoStationLine(BlockPos posA, BlockPos posB) {
        final long[] id = {1L};
        Supplier<UUID> ids = new Supplier<UUID>() {
            @Override
            public UUID get() {
                return new UUID(0L, id[0]++);
            }
        };
        MetroRegistry.PlatformPlaceOutcome a = registry.commit(registry.planCreateOrAttachPlatform(
                "Line1", "Alpha", 0, posA, Direction.SOUTH, Direction.EAST,
                PlatformBound.FORWARD, null, 0.4, 2.0, ids)).value();
        registry.commit(registry.planCreateOrAttachPlatform(
                "Line1", "Beta", 1, posB, Direction.SOUTH, Direction.WEST,
                PlatformBound.BACKWARD, null, 0.4, 2.0, ids));
        return registry.platform(a.platform().id());
    }

    private SignRenderer newRenderer() {
        return new SignRenderer(
                registry,
                worlds,
                signAccess,
                blockCompat,
                messages,
                new Supplier<MetroConfig>() {
                    @Override
                    public MetroConfig get() {
                        return config;
                    }
                },
                audit);
    }

    private SignHolder mockWallSign(BlockPos pos, BlockFace facing, String[] initialLines, boolean initialWaxed) {
        Block block = mock(Block.class);
        WallSign data = mock(WallSign.class);
        Sign sign = mock(Sign.class);
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(pos.x());
        when(block.getY()).thenReturn(pos.y());
        when(block.getZ()).thenReturn(pos.z());
        when(block.getType()).thenReturn(Material.WALL_SIGN);
        when(block.getBlockData()).thenReturn(data);
        when(data.getFacing()).thenReturn(facing);
        when(block.getState()).thenReturn(sign);
        when(world.getBlockAt(pos.x(), pos.y(), pos.z())).thenReturn(block);

        SignHolder holder = new SignHolder(block, sign, initialLines, initialWaxed);
        when(sign.getLines()).thenAnswer(inv -> holder.lines.clone());
        when(sign.getLine(org.mockito.ArgumentMatchers.anyInt())).thenAnswer(inv -> {
            int i = inv.getArgument(0);
            return holder.lines[i];
        });
        org.mockito.Mockito.doAnswer(inv -> {
            int i = inv.getArgument(0);
            String val = inv.getArgument(1);
            holder.lines[i] = val == null ? "" : val;
            return null;
        }).when(sign).setLine(org.mockito.ArgumentMatchers.anyInt(), any());
        // Track wax state via sign metadata map on custom SignAccess below
        WAX_STATE.put(sign, holder);
        return holder;
    }

    private final java.util.Map<Sign, SignHolder> WAX_STATE = new java.util.IdentityHashMap<Sign, SignHolder>();

    private SignAccess createWaxCapableSignAccess() {
        return new SignAccess() {
            @Override
            public String[] getFrontLines(Sign sign) {
                SignHolder h = WAX_STATE.get(sign);
                return h != null ? h.lines.clone() : new String[] {"", "", "", ""};
            }

            @Override
            public String getFrontLine(Sign sign, int index) {
                return getFrontLines(sign)[index];
            }

            @Override
            public void setFrontLine(Sign sign, int index, String line) {
                SignHolder h = WAX_STATE.get(sign);
                if (h != null) {
                    h.lines[index] = line == null ? "" : line;
                }
            }

            @Override
            public boolean isWaxed(Sign sign) {
                SignHolder h = WAX_STATE.get(sign);
                return h != null && h.waxed;
            }

            @Override
            public void setWaxed(Sign sign, boolean waxed) {
                SignHolder h = WAX_STATE.get(sign);
                if (h != null) {
                    h.waxed = waxed;
                }
            }

            @Override
            public boolean supportsWaxing() {
                return true;
            }

            @Override
            public Side getEditedSide(org.bukkit.event.block.SignChangeEvent event) {
                return Side.FRONT;
            }

            @Override
            public java.util.Optional<org.bukkit.event.Listener> registerSignOpenProtector(
                    org.bukkit.plugin.Plugin plugin,
                    java.util.function.Predicate<Block> protectedSign) {
                return java.util.Optional.empty();
            }
        };
    }

    static MessageService createMessages(String defaultLocale) {
        CatalogLoader loader = new CatalogLoader(new File("unused"), new java.util.function.Function<String, InputStream>() {
            @Override
            public InputStream apply(String path) {
                return SignRendererTest.class.getClassLoader().getResourceAsStream(path);
            }
        });
        List<LocalizedMessage> issues = new ArrayList<LocalizedMessage>();
        Map<String, Map<String, MessageTemplate>> defaults = loader.loadJarDefaults(issues);
        Logger logger = Logger.getLogger("metro-sign-renderer-test-" + UUID.randomUUID());
        logger.setUseParentHandlers(false);
        return new MessageService(LocaleCatalog.of(defaults), defaultLocale, new LocaleResolver(), logger);
    }

    private static final class SignHolder {
        final Block block;
        final Sign sign;
        final String[] lines;
        boolean waxed;

        SignHolder(Block block, Sign sign, String[] lines, boolean waxed) {
            this.block = block;
            this.sign = sign;
            this.lines = lines.clone();
            this.waxed = waxed;
        }
    }
}
