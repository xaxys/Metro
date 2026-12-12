package com.github.xaxys.metro.listener;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Rail;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.compat.ChatCompat;
import com.github.xaxys.metro.compat.LegacySignAccess;
import com.github.xaxys.metro.compat.SignAccess;
import com.github.xaxys.metro.compat.SoundCompat;
import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.SemanticVersion;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.CatalogLoader;
import com.github.xaxys.metro.i18n.LocaleCatalog;
import com.github.xaxys.metro.i18n.LocaleResolver;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.runtime.CartService;
import com.github.xaxys.metro.runtime.SchedulerAdapter;
import com.github.xaxys.metro.service.AuditGateway;
import com.github.xaxys.metro.service.MetroService;
import com.github.xaxys.metro.service.SignRenderer;
import com.github.xaxys.metro.service.WorldLookup;
import com.github.xaxys.metro.state.MetroRegistry;
import com.github.xaxys.metro.storage.MetroStorage;
import com.github.xaxys.metro.storage.PersistenceExecutor;
import com.github.xaxys.metro.storage.StorageLogger;
import com.github.xaxys.metro.storage.StorageOp;
import com.github.xaxys.metro.storage.StorageSnapshot;

/**
 * Shared mock Bukkit world, registry, service, and runtime fixture for listener tests.
 */
final class ListenerTestHarness {

    final UUID worldId = UUID.fromString("44444444-4444-4444-4444-444444444444");
    final World world;
    final Map<BlockPos, Block> blocks = new HashMap<BlockPos, Block>();
    final MetroRegistry registry = new MetroRegistry();
    final AtomicReference<MetroConfig> configRef = new AtomicReference<MetroConfig>(MetroConfig.defaults());
    final BlockCompat blockCompat = BlockCompat.createDefault();
    final LocaleResolver localeResolver = new LocaleResolver();
    final MessageService messages;
    final FakeScheduler scheduler = new FakeScheduler();
    final AtomicLong clockMillis = new AtomicLong(100_000L);
    final WorldLookup worldLookup;
    final PersistenceExecutor persistence;
    MetroService metroService;
    CartService cartService;

    ListenerTestHarness() {
        world = mock(World.class);
        when(world.getUID()).thenReturn(worldId);
        when(world.getName()).thenReturn("world");
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(inv -> {
            BlockPos pos = new BlockPos(worldId, inv.getArgument(0), inv.getArgument(1), inv.getArgument(2));
            Block existing = blocks.get(pos);
            return existing != null ? existing : mockBlock(pos.x(), pos.y(), pos.z(), Material.AIR, mock(BlockData.class));
        });
        worldLookup = id -> worldId.equals(id) ? world : null;

        CatalogLoader loader = new CatalogLoader(new File("unused"),
                path -> ListenerTestHarness.class.getClassLoader().getResourceAsStream(path));
        LocaleCatalog catalog = LocaleCatalog.of(loader.loadJarDefaults(new ArrayList<LocalizedMessage>()));
        Logger logger = Logger.getLogger("listener-test");
        logger.setUseParentHandlers(false);
        messages = new MessageService(catalog, "en_us", localeResolver, logger);

        MetroStorage noopStorage = new MetroStorage() {
            @Override
            public String backendName() {
                return "memory-test";
            }

            @Override
            public StorageSnapshot loadAll() {
                return StorageSnapshot.empty();
            }

            @Override
            public void apply(List<StorageOp> ops) {
            }

            @Override
            public void close() {
            }
        };
        persistence = new PersistenceExecutor(noopStorage, StorageLogger.NOOP);
        rebuildWithSignAccess(new LegacySignAccess());
    }

    void rebuildWithSignAccess(SignAccess signAccess) {
        SignRenderer renderer = new SignRenderer(
                registry, worldLookup, signAccess, blockCompat, messages, configRef::get, AuditGateway.NOOP);
        metroService = new MetroService(
                registry, persistence, renderer, messages, signAccess, blockCompat, worldLookup, configRef::get);

        SelectionContext ctx = SelectionContext.of(
                SemanticVersion.of(1, 20, 4), Collections.<String, String>emptyMap());
        cartService = new CartService(
                registry, configRef::get, blockCompat, new SoundCompat(), new ChatCompat(ctx),
                messages, scheduler, worldLookup, clockMillis::get);
        metroService.setTripCancelHook(cartService);
    }

    void close() {
        cartService.shutdown();
        try {
            persistence.shutdownAndClose(1000L);
        } catch (Exception ignored) {
        }
    }

    void disableWorld(String worldName) {
        MetroConfig base = configRef.get();
        configRef.set(new MetroConfig(
                base.debug(), base.locale(), base.storage(), base.cart(), base.sign(),
                Collections.singleton(worldName), base.migration(), base.integration(), base.fare(), base.psd()));
    }

    Player mockPlayer(String name, boolean createPerm, boolean destroyPerm, boolean usePerm) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getName()).thenReturn(name);
        when(player.getLocale()).thenReturn("en_us");
        when(player.hasPermission(SignListener.PERM_CREATE)).thenReturn(createPerm);
        when(player.hasPermission(SignProtectListener.PERM_DESTROY)).thenReturn(destroyPerm);
        when(player.hasPermission(CartService.PERM_USE)).thenReturn(usePerm);
        when(player.getLocation()).thenReturn(new Location(world, 0.5, 64.0, 0.5));
        return player;
    }

    Block putRail(int x, int y, int z) {
        Rail rail = mock(Rail.class);
        when(rail.getShape()).thenReturn(Rail.Shape.EAST_WEST);
        when(rail.getShapes()).thenReturn(EnumSet.allOf(Rail.Shape.class));
        Block block = mockBlock(x, y, z, Material.RAIL, rail);
        blocks.put(new BlockPos(worldId, x, y, z), block);
        return block;
    }

    Block putSolidBlock(int x, int y, int z, Material material) {
        Block block = mockBlock(x, y, z, material, mock(BlockData.class));
        blocks.put(new BlockPos(worldId, x, y, z), block);
        return block;
    }

    Block putWallSign(int x, int y, int z, BlockFace facing) {
        Directional data = mock(Directional.class);
        when(data.getFacing()).thenReturn(facing);
        Material wallSignMat = blockCompat.wallSignMaterials().iterator().next();
        Block block = mockBlock(x, y, z, wallSignMat, data);
        Sign signState = mock(Sign.class);
        String[] lines = new String[] {"", "", "", ""};
        when(signState.getBlock()).thenReturn(block);
        when(signState.getLocation()).thenReturn(new Location(world, x, y, z));
        when(signState.getLines()).thenAnswer(inv -> lines.clone());
        when(signState.getLine(anyInt())).thenAnswer(inv -> lines[(Integer) inv.getArgument(0)]);
        doAnswer(inv -> {
            lines[(Integer) inv.getArgument(0)] = inv.getArgument(1);
            return null;
        }).when(signState).setLine(anyInt(), anyString());
        when(signState.update()).thenReturn(true);
        when(block.getState()).thenReturn(signState);
        blocks.put(new BlockPos(worldId, x, y, z), block);
        return block;
    }

    private Block mockBlock(int x, int y, int z, Material type, BlockData data) {
        Block block = mock(Block.class);
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(x);
        when(block.getY()).thenReturn(y);
        when(block.getZ()).thenReturn(z);
        when(block.getLocation()).thenReturn(new Location(world, x, y, z));
        when(block.getType()).thenReturn(type);
        when(block.getBlockData()).thenReturn(data);
        return block;
    }

    MockCart installSpawnedCart() {
        MockCart holder = new MockCart();
        Minecart cart = mock(Minecart.class);
        holder.mock = cart;
        when(cart.getUniqueId()).thenReturn(holder.id);
        when(cart.getWorld()).thenReturn(world);
        when(cart.getLocation()).thenReturn(new Location(world, 0.5, 64.0, 0.5));
        when(cart.getScoreboardTags()).thenReturn(holder.tags);
        when(cart.addScoreboardTag(anyString())).thenAnswer(inv -> holder.tags.add(inv.getArgument(0)));
        when(cart.getPassengers()).thenAnswer(inv -> new ArrayList<Entity>(holder.passengers));
        when(cart.isDead()).thenAnswer(inv -> holder.dead);
        when(cart.isValid()).thenAnswer(inv -> !holder.dead);
        doAnswer(inv -> {
            holder.dead = true;
            return null;
        }).when(cart).remove();
        when(cart.getVelocity()).thenAnswer(inv -> holder.velocity.clone());
        doAnswer(inv -> {
            holder.velocity = ((Vector) inv.getArgument(0)).clone();
            return null;
        }).when(cart).setVelocity(any(Vector.class));
        when(cart.getMaxSpeed()).thenAnswer(inv -> holder.maxSpeed);
        doAnswer(inv -> {
            holder.maxSpeed = inv.getArgument(0);
            return null;
        }).when(cart).setMaxSpeed(anyDouble());
        when(world.spawn(any(Location.class), eq(Minecart.class))).thenReturn(cart);
        return holder;
    }

    static final class MockCart {
        final UUID id = UUID.randomUUID();
        final Set<String> tags = new HashSet<String>();
        final List<Entity> passengers = new ArrayList<Entity>();
        Minecart mock;
        Vector velocity = new Vector(0, 0, 0);
        double maxSpeed = 0.4;
        boolean dead;
    }

    static final class FakeScheduler implements SchedulerAdapter {
        boolean enabled = true;
        long tick;
        final List<Entry> entries = new ArrayList<Entry>();

        @Override
        public boolean isEnabled() {
            return enabled;
        }

        @Override
        public ScheduledHandle runLater(long delayTicks, Runnable task) {
            if (!enabled) {
                return ScheduledHandle.NO_OP;
            }
            Entry e = new Entry(tick + Math.max(0L, delayTicks), 0L, task);
            entries.add(e);
            return e;
        }

        @Override
        public ScheduledHandle runRepeating(long delayTicks, long periodTicks, Runnable task) {
            if (!enabled) {
                return ScheduledHandle.NO_OP;
            }
            Entry e = new Entry(tick + Math.max(0L, delayTicks), Math.max(1L, periodTicks), task);
            entries.add(e);
            return e;
        }

        void advanceTicks(int count) {
            for (int i = 0; i < count; i++) {
                tick++;
                for (Entry e : new ArrayList<Entry>(entries)) {
                    if (e.cancelled) {
                        entries.remove(e);
                        continue;
                    }
                    if (e.nextTick <= tick) {
                        e.task.run();
                        if (e.period > 0L && !e.cancelled) {
                            e.nextTick = tick + e.period;
                        } else {
                            entries.remove(e);
                        }
                    }
                }
            }
        }

        private static final class Entry implements ScheduledHandle {
            long nextTick;
            final long period;
            final Runnable task;
            boolean cancelled;

            Entry(long nextTick, long period, Runnable task) {
                this.nextTick = nextTick;
                this.period = period;
                this.task = task;
            }

            @Override
            public void cancel() {
                cancelled = true;
            }
        }
    }
}
