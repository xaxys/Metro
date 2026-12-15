package com.github.xaxys.metro.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.compat.CompatReport;
import com.github.xaxys.metro.compat.LegacySignAccess;
import com.github.xaxys.metro.compat.SignAccess;
import com.github.xaxys.metro.config.ConfigService;
import com.github.xaxys.metro.config.FareConfig;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.CatalogLoader;
import com.github.xaxys.metro.i18n.LocaleCatalog;
import com.github.xaxys.metro.i18n.LocaleResolver;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.i18n.MessageTemplate;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.model.RouterRule;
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

class MetroCommandAndCompletionsTest {

    private static final UUID WORLD_ID = UUID.fromString("00000000-0000-0000-0000-000000000303");
    private static final UUID ADMIN_ID = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID OWNER_ID = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
    private static final UUID GUEST_ID = UUID.fromString("00000000-0000-0000-0000-0000000000c3");

    private MetroRegistry registry;
    private PersistenceExecutor persistence;
    private MetroService metroService;
    private MessageService messages;
    private PermissionService perms;
    private AtomicReference<MetroConfig> configRef;
    private List<UUID> fareRefreshLineIds;
    private StubPlayerLookup playerLookup;
    private World world;
    private Map<BlockPos, Block> blocks;
    private AtomicBoolean debugEnabled;
    private AtomicInteger reloadCalls;
    private List<String> logs;
    private MetroCommand command;
    private Command bukkitCmd;

    @BeforeEach
    void setUp() {
        registry = new MetroRegistry();
        MetroStorage noopStorage = new MetroStorage() {
            @Override
            public String backendName() {
                return "sqlite";
            }

            @Override
            public StorageSnapshot loadAll() {
                return StorageSnapshot.empty();
            }

            @Override
            public void apply(List<StorageOp> ops) {
            }

            @Override
            public Map<String, String> diagnostics() {
                Map<String, String> d = new LinkedHashMap<String, String>();
                d.put("backend", "sqlite");
                d.put("sqlite.journal_mode", "wal");
                return d;
            }

            @Override
            public void close() {
            }
        };
        persistence = new PersistenceExecutor(noopStorage, StorageLogger.NOOP);

        blocks = new HashMap<BlockPos, Block>();
        world = mock(World.class);
        when(world.getUID()).thenReturn(WORLD_ID);
        when(world.getName()).thenReturn("world");
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(inv -> {
            BlockPos p = new BlockPos(WORLD_ID, inv.getArgument(0), inv.getArgument(1), inv.getArgument(2));
            Block b = blocks.get(p);
            if (b == null) {
                b = mockBlock(Material.AIR);
                blocks.put(p, b);
            }
            return b;
        });

        WorldLookup lookup = new WorldLookup() {
            @Override
            public World getWorld(UUID worldId) {
                return WORLD_ID.equals(worldId) ? world : null;
            }
        };

        logs = new ArrayList<String>();
        messages = createMessages(logs);
        configRef = new AtomicReference<MetroConfig>(MetroConfig.defaults());
        fareRefreshLineIds = new ArrayList<UUID>();
        playerLookup = new StubPlayerLookup();
        Supplier<MetroConfig> cfgSupplier = configRef::get;
        SignAccess signAccess = new LegacySignAccess();
        BlockCompat blockCompat = BlockCompat.createDefault();
        SignRenderer renderer = new SignRenderer(
                registry, lookup, signAccess, blockCompat, cfgSupplier, AuditGateway.NOOP);
        metroService = new MetroService(
                registry, persistence, renderer, messages, signAccess, blockCompat, lookup, cfgSupplier);
        perms = metroService.permissionService();

        debugEnabled = new AtomicBoolean(false);
        reloadCalls = new AtomicInteger(0);
        CommandContext ctx = new CommandContext(
                registry,
                metroService,
                messages,
                perms,
                lookup,
                cfgSupplier,
                new Supplier<CompatReport>() {
                    @Override
                    public CompatReport get() {
                        return CompatReport.builder()
                                .put("server.flavour", "Paper")
                                .put("server.minecraft", "1.21.4")
                                .put("binding.sign-access", "modern-v1_20")
                                .build();
                    }
                },
                new Supplier<String>() {
                    @Override
                    public String get() {
                        return "sqlite";
                    }
                },
                new Supplier<Map<String, String>>() {
                    @Override
                    public Map<String, String> get() {
                        return persistence.diagnostics();
                    }
                },
                new CommandContext.ReloadAction() {
                    @Override
                    public void reload(CommandSender actor) {
                        reloadCalls.incrementAndGet();
                        messages.send(actor, "common.reloaded", "en_us", Integer.valueOf(2));
                    }
                },
                new BooleanSupplier() {
                    @Override
                    public boolean getAsBoolean() {
                        return debugEnabled.get();
                    }
                },
                new Consumer<Boolean>() {
                    @Override
                    public void accept(Boolean enabled) {
                        debugEnabled.set(Boolean.TRUE.equals(enabled));
                    }
                },
                null,
                fareRefreshLineIds::add,
                playerLookup,
                null,
                new ConfigService(configRef::get, configRef::set, null, null, messages));

        command = new MetroCommand(ctx);
        bukkitCmd = mock(Command.class);
    }

    @AfterEach
    void tearDown() throws Exception {
        persistence.shutdownAndClose(5000L);
    }

    @Test
    void handlesHelpUnknownCommandUnclosedQuoteListAndInfoVerbosePermissions() {
        TestSender admin = new TestSender("Admin", ADMIN_ID, PermissionService.ADMIN);
        TestSender basic = new TestSender("Guest", GUEST_ID, PermissionService.INFO);
        TestSender nobody = new TestSender("Nobody", GUEST_ID);

        // Help & unknown subcommand
        command.onCommand(basic.player, bukkitCmd, "metro", new String[0]);
        assertTrue(basic.joinedPlain().contains("Metro Commands"));
        basic.clear();

        command.onCommand(basic.player, bukkitCmd, "metro", new String[] {"bogus"});
        assertTrue(basic.joinedPlain().contains("Unknown sub-command"));
        basic.clear();

        command.onCommand(admin.player, bukkitCmd, "metro", new String[] {"info", "\"unclosed"});
        assertTrue(admin.joinedPlain().contains("Unclosed quote"));
        admin.clear();

        // Empty list & permission denied
        command.onCommand(nobody.player, bukkitCmd, "metro", new String[] {"list"});
        assertTrue(nobody.joinedPlain().contains("do not have permission"));

        command.onCommand(basic.player, bukkitCmd, "metro", new String[] {"list"});
        assertTrue(basic.joinedPlain().contains("No metro lines"));
        basic.clear();

        // Seed line with multi-word stations and router
        seedSampleLines(admin.player);

        command.onCommand(basic.player, bukkitCmd, "metro", new String[] {"list"});
        assertTrue(basic.joinedPlain().contains("Red"));
        assertTrue(basic.joinedPlain().contains("stations: 2"));
        basic.clear();

        // Normal info allowed for basic
        command.onCommand(basic.player, bukkitCmd, "metro", new String[] {"info", "Red"});
        assertTrue(basic.joinedPlain().contains("Central Street"));
        assertTrue(basic.joinedPlain().contains("P1"));
        assertFalse(basic.joinedPlain().contains("R1")); // routers only in verbose!
        basic.clear();

        // Verbose info denied without metro.info.verbose, allowed for admin
        command.onCommand(basic.player, bukkitCmd, "metro", new String[] {"info", "Red", "verbose"});
        assertTrue(basic.joinedPlain().contains("do not have permission"));

        command.onCommand(admin.player, bukkitCmd, "metro", new String[] {"info", "Red", "verbose"});
        String verboseOut = admin.joinedPlain();
        assertTrue(verboseOut.contains("world (0, 65, 0)"));
        assertTrue(verboseOut.contains("R1"));

        // Arrival-only platform renders localized command.info.arrival-only in chat while sign stays English
        placeSignWithRail(pos(30, 65, 0));
        metroService.createOrAttachPlatform(
                admin.player, pos(30, 65, 0), Direction.SOUTH, "Solo", 0, Direction.EAST, PlatformBound.FORWARD, "Only");
        basic.clear();
        command.onCommand(basic.player, bukkitCmd, "metro", new String[] {"info", "Solo"});
        assertTrue(basic.joinedPlain().contains("[Arrival Only]"));

        TestSender zhBasic = new TestSender("ZhGuest", UUID.randomUUID(), PermissionService.INFO);
        when(zhBasic.player.getLocale()).thenReturn("zh_CN");
        command.onCommand(zhBasic.player, bukkitCmd, "metro", new String[] {"info", "Solo"});
        String expectedZhArrival = ChatColor.stripColor(messages.format("zh_cn", "command.info.arrival-only"));
        assertTrue(zhBasic.joinedPlain().contains(expectedZhArrival));
        assertFalse("[Arrival Only]".equals(expectedZhArrival));
    }

    @Test
    void handlesModeSpeedAndUpdateIncludingVerboseLineNameDisambiguation() {
        TestSender admin = new TestSender("Admin", ADMIN_ID, PermissionService.ADMIN);
        TestSender owner = new TestSender("Owner", OWNER_ID, "metro.own.mode", "metro.own.speed", "metro.own.update");
        TestSender guest = new TestSender("Guest", GUEST_ID, PermissionService.INFO);

        seedSampleLines(owner.player); // Owner created "Red"

        // View mode/speed allowed with metro.info; changing denied
        command.onCommand(guest.player, bukkitCmd, "metro", new String[] {"mode", "Red"});
        assertTrue(guest.joinedPlain().contains("normal"));
        guest.clear();
        command.onCommand(guest.player, bukkitCmd, "metro", new String[] {"mode", "Red", "loop"});
        assertTrue(guest.joinedPlain().contains("do not have permission"));
        assertEquals(LineMode.NORMAL, registry.lineByName("Red").mode());

        // Owner can change mode & speed of own line
        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"mode", "Red", "loop"});
        assertEquals(LineMode.LOOP, registry.lineByName("Red").mode());
        owner.clear();

        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"mode", "Red", "invalid_mode"});
        assertTrue(owner.joinedPlain().contains("Invalid mode"));
        owner.clear();

        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"speed", "Red", "notanumber"});
        assertTrue(owner.joinedPlain().contains("Invalid number"));
        owner.clear();

        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"speed", "Red", "1.1"});
        assertEquals(1.1, registry.lineByName("Red").speed(), 0.0001);
        owner.clear();

        // /metro update (all lines) requires global metro.update -> denied for owner!
        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"update"});
        assertTrue(owner.joinedPlain().contains("do not have permission"));
        owner.clear();

        // /metro update Red verbose -> allowed for owner!
        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"update", "Red", "verbose"});
        assertTrue(owner.joinedPlain().contains("Updated line Red"));

        // /metro update verbose (no line named "verbose") -> updates ALL lines with verbose!
        admin.clear();
        command.onCommand(admin.player, bukkitCmd, "metro", new String[] {"update", "verbose"});
        assertTrue(admin.joinedPlain().contains("Updated 1 line(s)"));
        admin.clear();

        // Now create a line literally named "verbose" -> /metro update verbose targets THAT line!
        placeSignWithRail(pos(50, 65, 50));
        metroService.createOrAttachPlatform(
                admin.player, pos(50, 65, 50), Direction.SOUTH, "verbose", 0, Direction.EAST, PlatformBound.BOTH, "V0");
        admin.clear();
        command.onCommand(admin.player, bukkitCmd, "metro", new String[] {"update", "verbose"});
        assertTrue(admin.joinedPlain().contains("Updated line verbose"));
        admin.clear();
        command.onCommand(admin.player, bukkitCmd, "metro", new String[] {"update", "verbose", "verbose"});
        assertTrue(admin.joinedPlain().contains("Updated line verbose"));
    }

    @Test
    void handlesRemoveSubcommandsQuotesHashIndexAndRefusesLastPlatform() {
        TestSender admin = new TestSender("Admin", ADMIN_ID, PermissionService.ADMIN);
        seedSampleLines(admin.player);
        admin.clear();

        // Reject --verbose and force flags (usage shown instead of executing)
        command.onCommand(admin.player, bukkitCmd, "metro",
                new String[] {"remove", "line", "Red", "--verbose"});
        assertTrue(admin.joinedPlain().contains("Usage:"));
        assertNotNull(registry.lineByName("Red"));
        admin.clear();

        // remove platform on multi-platform station "Central Street" (quoted!) removes P2
        command.onCommand(admin.player, bukkitCmd, "metro",
                new String[] {"remove", "platform", "Red", "\"Central", "Street\"", "P2", "verbose"});
        assertTrue(admin.joinedPlain().contains("Removed platform P2"));
        assertEquals(1, registry.platforms(registry.stationAt(registry.lineByName("Red").id(), 0).id()).size());
        admin.clear();

        // remove station ... P1 on last platform REFUSES with hint
        command.onCommand(admin.player, bukkitCmd, "metro",
                new String[] {"remove", "station", "Red", "\"Central", "Street\"", "P1"});
        assertTrue(admin.joinedPlain().contains("Cannot remove the last platform"));
        assertEquals(2, registry.stationCount());
        admin.clear();

        // remove router R1
        command.onCommand(admin.player, bukkitCmd, "metro", new String[] {"remove", "router", "Red", "R1"});
        assertTrue(admin.joinedPlain().contains("Removed router R1"));
        assertEquals(0, registry.routerCount());
        admin.clear();

        // remove station via #0 selector
        command.onCommand(admin.player, bukkitCmd, "metro", new String[] {"remove", "station", "Red", "#0", "verbose"});
        assertTrue(admin.joinedPlain().contains("Removed station Central Street"));
        assertEquals(1, registry.stationCount());
        admin.clear();

        // remove line Red
        command.onCommand(admin.player, bukkitCmd, "metro", new String[] {"remove", "line", "Red"});
        assertTrue(admin.joinedPlain().contains("Removed line Red"));
        assertNull(registry.lineByName("Red"));
    }

    @Test
    void handlesReloadAndDebugSubcommands() {
        TestSender admin = new TestSender("Admin", ADMIN_ID, PermissionService.RELOAD);
        TestSender guest = new TestSender("Guest", GUEST_ID, PermissionService.INFO);

        command.onCommand(guest.player, bukkitCmd, "metro", new String[] {"reload"});
        assertTrue(guest.joinedPlain().contains("do not have permission"));
        assertEquals(0, reloadCalls.get());

        command.onCommand(admin.player, bukkitCmd, "metro", new String[] {"reload"});
        assertEquals(1, reloadCalls.get());
        assertTrue(admin.joinedPlain().contains("Reloaded Metro config"));
        admin.clear();

        command.onCommand(admin.player, bukkitCmd, "metro", new String[] {"debug"});
        assertTrue(admin.joinedPlain().contains("off"));
        admin.clear();

        command.onCommand(admin.player, bukkitCmd, "metro", new String[] {"debug", "on"});
        assertTrue(debugEnabled.get());
        assertTrue(admin.joinedPlain().contains("on"));
        admin.clear();

        command.onCommand(admin.player, bukkitCmd, "metro", new String[] {"debug", "compat"});
        String compatOut = admin.joinedPlain();
        assertTrue(compatOut.contains("Paper 1.21.4"));
        assertTrue(compatOut.contains("modern-v1_20"));
        admin.clear();

        command.onCommand(admin.player, bukkitCmd, "metro", new String[] {"debug", "storage"});
        String storageOut = admin.joinedPlain();
        assertTrue(storageOut.contains("sqlite"));
        assertTrue(storageOut.contains("queue.pending"));
    }

    @Test
    void tabCompletionFiltersPermissionsPrefixesAndHandlesMultiWordQuotedStationsSafely() {
        TestSender admin = new TestSender("Admin", ADMIN_ID, PermissionService.ADMIN);
        TestSender owner = new TestSender("Owner", OWNER_ID, PermissionService.INFO, "metro.own.remove");
        TestSender guest = new TestSender("Guest", GUEST_ID, PermissionService.INFO);

        seedSampleLines(owner.player); // Red owned by Owner ("Central Street", "Grand Central Station")
        placeSignWithRail(pos(80, 65, 80));
        metroService.createOrAttachPlatform(
                admin.player, pos(80, 65, 80), Direction.SOUTH, "Blue", 0, Direction.EAST, PlatformBound.BOTH, "Single");

        // Root subcommands filtered by permissions
        List<String> guestRoot = command.onTabComplete(guest.player, bukkitCmd, "metro", new String[] {""});
        assertEquals(Arrays.asList("help", "list", "info", "mode", "speed", "fare", "owner"), guestRoot);

        List<String> ownerRoot = command.onTabComplete(owner.player, bukkitCmd, "metro", new String[] {""});
        assertTrue(ownerRoot.contains("help"));
        assertTrue(ownerRoot.contains("admin"));
        assertTrue(ownerRoot.contains("remove"));
        assertFalse(ownerRoot.contains("reload"));
        assertFalse(ownerRoot.contains("update"));

        // Owner sees ONLY "Red" under `remove line `, NOT Admin's "Blue"
        List<String> ownerRemoveLines = command.onTabComplete(
                owner.player, bukkitCmd, "metro", new String[] {"remove", "line", ""});
        assertEquals(Collections.singletonList("Red"), ownerRemoveLines);

        // Admin sees both lines, prefix-filtered
        List<String> adminLinesR = command.onTabComplete(
                admin.player, bukkitCmd, "metro", new String[] {"remove", "line", "R"});
        assertEquals(Collections.singletonList("Red"), adminLinesR);

        // info <line> verbose requires metro.info.verbose
        assertEquals(Collections.emptyList(),
                command.onTabComplete(guest.player, bukkitCmd, "metro", new String[] {"info", "Red", ""}));
        assertEquals(Collections.singletonList("verbose"),
                command.onTabComplete(admin.player, bukkitCmd, "metro", new String[] {"info", "Red", ""}));

        // Multi-word station name completion: empty token offers quoted names AND #index forms
        List<String> allStations = command.onTabComplete(
                admin.player, bukkitCmd, "metro", new String[] {"remove", "station", "Red", ""});
        assertTrue(allStations.contains("\"Central Street\""));
        assertTrue(allStations.contains("\"Grand Central Station\""));
        assertTrue(allStations.contains("#0"));
        assertTrue(allStations.contains("#1"));

        // # prefix offers only #index forms
        List<String> hashStations = command.onTabComplete(
                admin.player, bukkitCmd, "metro", new String[] {"remove", "station", "Red", "#"});
        assertEquals(Arrays.asList("#0", "#1"), hashStations);

        // Start of quote (single raw token): offers full quoted name
        List<String> quoteStart = command.onTabComplete(
                admin.player, bukkitCmd, "metro", new String[] {"remove", "station", "Red", "\"Cen"});
        assertEquals(Collections.singletonList("\"Central Street\""), quoteStart);

        // Unquoted prefix of multi-word station: matches raw name and emits quoted form
        List<String> unquotedMultiWord = command.onTabComplete(
                admin.player, bukkitCmd, "metro", new String[] {"remove", "station", "Red", "Cen"});
        assertEquals(Collections.singletonList("\"Central Street\""), unquotedMultiWord);
        List<String> unquotedCaseInsensitive = command.onTabComplete(
                admin.player, bukkitCmd, "metro", new String[] {"remove", "station", "Red", "grand"});
        assertEquals(Collections.singletonList("\"Grand Central Station\""), unquotedCaseInsensitive);

        // Mid-multi-word quote: MUST return ONLY the suffix replacing the final raw token ("Str" -> "Street\"")!
        List<String> quoteMid = command.onTabComplete(
                admin.player, bukkitCmd, "metro", new String[] {"remove", "station", "Red", "\"Central", "Str"});
        assertEquals(Collections.singletonList("Street\""), quoteMid);

        // 3-word station mid-quote: ["\"Grand", "Central", ""] -> ONLY "Station\""!
        List<String> threeWordEnd = command.onTabComplete(
                admin.player, bukkitCmd, "metro", new String[] {"remove", "station", "Red", "\"Grand", "Central", ""});
        assertEquals(Collections.singletonList("Station\""), threeWordEnd);

        // After closed quoted station name -> offers platforms P1, P2, and verbose!
        List<String> afterQuotedStation = command.onTabComplete(
                admin.player, bukkitCmd, "metro", new String[] {"remove", "station", "Red", "\"Central", "Street\"", ""});
        assertEquals(Arrays.asList("P1", "P2", "verbose"), afterQuotedStation);

        // Router & debug & mode completions
        assertEquals(Collections.singletonList("R1"),
                command.onTabComplete(admin.player, bukkitCmd, "metro", new String[] {"remove", "router", "Red", ""}));
        assertEquals(Arrays.asList("normal", "loop", "oneway"),
                command.onTabComplete(admin.player, bukkitCmd, "metro", new String[] {"mode", "Red", ""}));
        assertEquals(Arrays.asList("on", "off", "compat", "storage"),
                command.onTabComplete(admin.player, bukkitCmd, "metro", new String[] {"debug", ""}));
        assertTrue(command.onTabComplete(admin.player, bukkitCmd, "metro", new String[] {"update", ""})
                .contains("verbose"));
    }

    @Test
    void unauthorizedPlayersReceiveNoPermissionBeforeUsageOnShortOrMalformedCommands() {
        TestSender admin = new TestSender("Admin", ADMIN_ID, PermissionService.ADMIN);
        TestSender nobody = new TestSender("Nobody", GUEST_ID);
        seedSampleLines(admin.player);

        String[][] unauthorizedInvocations = {
            {"remove"},
            {"remove", "bogus"},
            {"remove", "line"},
            {"remove", "line", "Red", "--verbose"},
            {"remove", "station", "Red"},
            {"update", "a", "b", "c"},
            {"mode"},
            {"speed"},
            {"fare"},
            {"trust"},
            {"untrust"}
        };
        for (String[] invocation : unauthorizedInvocations) {
            nobody.clear();
            command.onCommand(nobody.player, bukkitCmd, "metro", invocation);
            String out = nobody.joinedPlain();
            assertTrue(out.contains("do not have permission"),
                    "Expected no-permission for " + Arrays.toString(invocation) + " but got: " + out);
            assertFalse(out.contains("Usage:"),
                    "Must not leak usage before permission check for " + Arrays.toString(invocation));
        }
    }

    @Test
    void handlesFareBoundsPublicPrivateGateRefreshAndOwnerPricing() {
        MetroConfig base = configRef.get();
        FareConfig boundedFare = new FareConfig(
                true, FareConfig.FareMode.FIXED, 5.0, Collections.<String, Double>emptyMap(),
                true, "EMERALD", 1, FareConfig.RevenueMode.CREATOR, true, 2.0, 10.0);
        configRef.set(new MetroConfig(
                base.debug(), base.locale(), base.storage(), base.cart(), base.sign(),
                base.disabledWorlds(), base.migration(), base.integration(), boundedFare,
                base.psd(), base.creation()));

        TestSender admin = new TestSender("Admin", ADMIN_ID, PermissionService.ADMIN);
        TestSender owner = new TestSender("Owner", OWNER_ID, PermissionService.INFO);
        TestSender guest = new TestSender("Guest", GUEST_ID, PermissionService.INFO);

        seedSampleLines(owner.player); // Red owned by Owner (private by default)
        UUID redId = registry.lineByName("Red").id();

        // Guest with metro.info can view fare, cannot mutate
        command.onCommand(guest.player, bukkitCmd, "metro", new String[] {"fare", "Red"});
        assertTrue(guest.joinedPlain().contains("5"));
        assertTrue(guest.joinedPlain().contains("config default"));
        guest.clear();

        command.onCommand(guest.player, bukkitCmd, "metro", new String[] {"fare", "Red", "6"});
        assertTrue(guest.joinedPlain().contains("do not have permission"));
        assertNull(registry.lineByName("Red").fareOverride());
        assertTrue(fareRefreshLineIds.isEmpty());

        // Owner (with allow-owner-pricing=true) enforces min-price=2.0 and max-price=10.0
        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"fare", "Red", "1.5"});
        assertTrue(owner.joinedPlain().contains("below the minimum allowed price (2)"));
        assertNull(registry.lineByName("Red").fareOverride());
        owner.clear();

        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"fare", "Red", "15"});
        assertTrue(owner.joinedPlain().contains("exceeds the maximum allowed price (10)"));
        assertNull(registry.lineByName("Red").fareOverride());
        owner.clear();

        // Valid in-range price succeeds and triggers gate sign refresh
        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"fare", "Red", "6.50"});
        assertEquals(0, new BigDecimal("6.5").compareTo(registry.lineByName("Red").fareOverride()));
        assertEquals(Collections.singletonList(redId), fareRefreshLineIds);
        owner.clear();

        // Admin bypasses min/max bounds!
        command.onCommand(admin.player, bukkitCmd, "metro", new String[] {"fare", "Red", "99"});
        assertEquals(0, new BigDecimal("99").compareTo(registry.lineByName("Red").fareOverride()));
        assertEquals(2, fareRefreshLineIds.size());
        admin.clear();

        // Reset to default persists and triggers gate refresh
        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"fare", "Red", "default"});
        assertNull(registry.lineByName("Red").fareOverride());
        assertEquals(3, fareRefreshLineIds.size());

        // Tab completions for fare offer only "default" for permitted editors
        assertEquals(
                Collections.singletonList("default"),
                command.onTabComplete(owner.player, bukkitCmd, "metro", new String[] {"fare", "Red", ""}));
        assertEquals(
                Collections.emptyList(),
                command.onTabComplete(guest.player, bukkitCmd, "metro", new String[] {"fare", "Red", ""}));

        // Trusted manager can edit numeric price & default
        UUID mgrId = UUID.fromString("00000000-0000-0000-0000-0000000000m9".replace('m', '9'));
        TestSender manager = new TestSender("Manager", mgrId, PermissionService.INFO, PermissionService.OWN_FARE);
        metroService.addLineManager(owner.player, "Red", mgrId, "Manager");

        assertEquals(
                Collections.singletonList("default"),
                command.onTabComplete(manager.player, bukkitCmd, "metro", new String[] {"fare", "Red", ""}));

        command.onCommand(manager.player, bukkitCmd, "metro", new String[] {"fare", "Red", "7.25"});
        assertEquals(0, new BigDecimal("7.25").compareTo(registry.lineByName("Red").fareOverride()));
        manager.clear();

        // Console-created line starts as a Server (Public) line (creatorUuid == null)
        placeSignWithRail(pos(90, 65, 90));
        metroService.createOrAttachPlatform(
                null, pos(90, 65, 90), Direction.SOUTH, "ConsoleLine", 0, Direction.EAST, PlatformBound.BOTH, "Hub");
        assertTrue(registry.lineByName("ConsoleLine").isServerLine());
        assertEquals(
                Collections.singletonList("default"),
                command.onTabComplete(admin.player, bukkitCmd, "metro", new String[] {"fare", "ConsoleLine", ""}));

        // Reject scientific-notation DoS and >4 decimal places in both command and MetroService!
        for (String badPrice : new String[] {"1e-100000000", "1E-100000000", "1e5", "0.00001", "1000000001", "-1"}) {
            owner.clear();
            command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"fare", "Red", badPrice});
            assertTrue(owner.joinedPlain().contains("Invalid fare price"),
                    "Expected invalid-price for " + badPrice + " but got: " + owner.joinedPlain());
            assertEquals(0, new BigDecimal("7.25").compareTo(registry.lineByName("Red").fareOverride()));
        }
        assertFalse(metroService.setLineFareOverride(admin.player, "Red", new BigDecimal("1e-100000000")).success());
        assertFalse(metroService.setLineFareOverride(admin.player, "Red", new BigDecimal("0.00001")).success());
        assertEquals(0, new BigDecimal("7.25").compareTo(registry.lineByName("Red").fareOverride()));
    }

    @Test
    void handlesTrustUntrustListMarkersAndCompletions() {
        UUID onlineId = UUID.fromString("00000000-0000-0000-0000-0000000000d4");
        UUID offlineId = UUID.fromString("00000000-0000-0000-0000-0000000000e5");
        UUID literalUuid = UUID.fromString("00000000-0000-0000-0000-0000000000f6");
        playerLookup.addOnline(onlineId, "Alice");
        playerLookup.addKnownOffline(offlineId, "OfflineBob");

        TestSender admin = new TestSender("Admin", ADMIN_ID, PermissionService.ADMIN);
        TestSender owner = new TestSender("Owner", OWNER_ID, PermissionService.INFO, PermissionService.OWN_TRUST);
        TestSender manager = new TestSender("Alice", onlineId, PermissionService.INFO, PermissionService.OWN_TRUST);
        TestSender guest = new TestSender("Guest", GUEST_ID, PermissionService.INFO);

        seedSampleLines(owner.player); // Red owned by Owner
        placeSignWithRail(pos(80, 65, 80));
        metroService.createOrAttachPlatform(
                admin.player, pos(80, 65, 80), Direction.SOUTH, "Blue", 0, Direction.EAST, PlatformBound.BOTH, "End");

        // Owner trusts online player, known offline player, and raw UUID literal
        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"trust", "Red", "Alice"});
        assertTrue(registry.lineByName("Red").isManager(onlineId));
        owner.clear();

        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"trust", "Red", "OfflineBob"});
        assertTrue(registry.lineByName("Red").isManager(offlineId));
        owner.clear();

        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"trust", "Red", literalUuid.toString()});
        assertTrue(registry.lineByName("Red").isManager(literalUuid));
        owner.clear();

        // Unknown typo rejected without blocking Mojang lookup
        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"trust", "Red", "NoSuchPlayerTypo"});
        assertTrue(owner.joinedPlain().contains("not found"));
        owner.clear();

        // Owner self-trust and duplicate trust rejected cleanly
        playerLookup.addOnline(OWNER_ID, "Owner");
        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"trust", "Red", "Owner"});
        assertTrue(owner.joinedPlain().contains("already the creator"));
        owner.clear();

        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"trust", "Red", "Alice"});
        assertTrue(owner.joinedPlain().contains("already a trusted manager"));
        owner.clear();

        // Manager cannot escalate to trust/untrust others!
        command.onCommand(manager.player, bukkitCmd, "metro", new String[] {"trust", "Red", "OfflineBob"});
        assertTrue(manager.joinedPlain().contains("do not have permission"));
        manager.clear();

        // /metro list shows [Own] for Owner on Red, [Mgr] for Manager on Red, and localized zh_cn markers!
        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"list"});
        String ownerList = owner.joinedPlain();
        assertTrue(ownerList.contains("Red") && ownerList.contains("[Own]"));
        assertTrue(ownerList.contains("Blue"));
        owner.clear();

        command.onCommand(manager.player, bukkitCmd, "metro", new String[] {"list"});
        String mgrList = manager.joinedPlain();
        assertTrue(mgrList.contains("Red") && mgrList.contains("[Mgr]"));
        assertTrue(mgrList.contains("Blue"));
        manager.clear();

        when(manager.player.getLocale()).thenReturn("zh_CN");
        command.onCommand(manager.player, bukkitCmd, "metro", new String[] {"list"});
        String expectedZhMgr = ChatColor.stripColor(messages.format("zh_cn", "command.list.tag-manager"));
        assertTrue(manager.joinedPlain().contains(expectedZhMgr));
        when(manager.player.getLocale()).thenReturn("en_us");
        manager.clear();

        // /metro list own & /metro list mine filter ONLY manageable lines!
        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"list", "own"});
        assertTrue(owner.joinedPlain().contains("Red"));
        assertFalse(owner.joinedPlain().contains("Blue"));
        owner.clear();

        command.onCommand(manager.player, bukkitCmd, "metro", new String[] {"list", "mine"});
        assertTrue(manager.joinedPlain().contains("Red"));
        assertFalse(manager.joinedPlain().contains("Blue"));
        manager.clear();

        command.onCommand(guest.player, bukkitCmd, "metro", new String[] {"list", "own"});
        assertTrue(guest.joinedPlain().contains("do not own or manage any metro lines"));
        guest.clear();

        // Completions for list own, trust, untrust
        assertEquals(
                Collections.singletonList("own"),
                command.onTabComplete(owner.player, bukkitCmd, "metro", new String[] {"list", ""}));
        List<String> untrustTargets = command.onTabComplete(
                owner.player, bukkitCmd, "metro", new String[] {"untrust", "Red", ""});
        assertTrue(untrustTargets.contains("Alice"));
        assertTrue(untrustTargets.contains("OfflineBob"));
        assertTrue(untrustTargets.contains(literalUuid.toString()));

        UUID charlieId = UUID.fromString("00000000-0000-0000-0000-0000000000c7");
        playerLookup.addOnline(charlieId, "Charlie");
        List<String> trustTargets = command.onTabComplete(
                owner.player, bukkitCmd, "metro", new String[] {"trust", "Red", ""});
        assertEquals(Collections.singletonList("Charlie"), trustTargets,
                "trust completion must exclude line creator and existing managers");

        // Untrust removes by name and rejects non-manager cleanly
        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"untrust", "Red", "Alice"});
        assertFalse(registry.lineByName("Red").isManager(onlineId));
        owner.clear();

        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"untrust", "Red", "Alice"});
        assertTrue(owner.joinedPlain().contains("not a trusted manager"));
    }

    @Test
    void configCommandAndTabCompletionsRespectMetroConfigPermissionAndUpdateLive() {
        TestSender configAdmin = new TestSender("ConfigAdmin", ADMIN_ID, PermissionService.CONFIG);
        TestSender guest = new TestSender("Guest", GUEST_ID, PermissionService.INFO);

        // Guest without metro.config cannot see "config" in completions or run /metro config
        List<String> guestRoot = command.onTabComplete(guest.player, bukkitCmd, "metro", new String[] {""});
        assertFalse(guestRoot.contains("config"));
        assertTrue(command.onTabComplete(guest.player, bukkitCmd, "metro", new String[] {"config", ""}).isEmpty());

        command.onCommand(guest.player, bukkitCmd, "metro", new String[] {"config", "get", "fare.mode"});
        assertTrue(guest.joinedPlain().contains("do not have permission"));
        guest.clear();

        // Admin with metro.config gets full completions: config -> list|get|set -> keys -> values
        List<String> adminRoot = command.onTabComplete(configAdmin.player, bukkitCmd, "metro", new String[] {"c"});
        assertEquals(Collections.singletonList("config"), adminRoot);
        List<String> actions = command.onTabComplete(configAdmin.player, bukkitCmd, "metro", new String[] {"config", ""});
        assertEquals(Arrays.asList("list", "get", "set"), actions);
        List<String> cats = command.onTabComplete(
                configAdmin.player, bukkitCmd, "metro", new String[] {"config", "list", "f"});
        assertEquals(Collections.singletonList("fare"), cats);
        List<String> fareKeys = command.onTabComplete(
                configAdmin.player, bukkitCmd, "metro", new String[] {"config", "set", "fare.u"});
        assertEquals(Arrays.asList("fare.use-vault", "fare.use-item"), fareKeys);
        List<String> modeVals = command.onTabComplete(
                configAdmin.player, bukkitCmd, "metro", new String[] {"config", "set", "fare.mode", ""});
        assertEquals(Arrays.asList("fixed", "per-station"), modeVals);
        List<String> boolVals = command.onTabComplete(
                configAdmin.player, bukkitCmd, "metro", new String[] {"config", "set", "fare.use-item", ""});
        assertEquals(Arrays.asList("true", "false"), boolVals);

        // /metro config list fare, get, set
        command.onCommand(configAdmin.player, bukkitCmd, "metro", new String[] {"config", "list", "fare"});
        assertTrue(configAdmin.joinedPlain().contains("fare.use-vault"));
        assertTrue(configAdmin.joinedPlain().contains("fare.use-item"));
        configAdmin.clear();

        command.onCommand(configAdmin.player, bukkitCmd, "metro", new String[] {"config", "set", "fare.mode", "per-station"});
        assertEquals(FareConfig.FareMode.PER_STATION, configRef.get().fare().mode());
        assertTrue(configAdmin.joinedPlain().contains("fare.mode"));
        assertTrue(configAdmin.joinedPlain().contains("per-station"));
        configAdmin.clear();

        command.onCommand(configAdmin.player, bukkitCmd, "metro", new String[] {"config", "set", "fare.use-vault", "false"});
        command.onCommand(configAdmin.player, bukkitCmd, "metro", new String[] {"config", "set", "fare.use-item", "true"});
        assertFalse(configRef.get().fare().useVault());
        assertTrue(configRef.get().fare().useItem());
        configAdmin.clear();

        command.onCommand(configAdmin.player, bukkitCmd, "metro", new String[] {"config", "get", "fare.use-item"});
        assertTrue(configAdmin.joinedPlain().contains("true"));
    }

    @Test
    void ownerCommandTransfersCreatorToPlayerAndServerWhilePreservingManagers() {
        TestSender admin = new TestSender("Admin", ADMIN_ID, PermissionService.ADMIN);
        TestSender owner = new TestSender("Owner", OWNER_ID, PermissionService.INFO, PermissionService.OWN_OWNER);
        UUID mgrId = UUID.fromString("00000000-0000-0000-0000-0000000000e5");
        UUID bobId = UUID.fromString("00000000-0000-0000-0000-0000000000f6");
        TestSender mgr = new TestSender("Mgr", mgrId, PermissionService.INFO, PermissionService.OWN_OWNER);
        playerLookup.addOnline(mgrId, "Mgr");
        playerLookup.addOnline(bobId, "Bob");
        playerLookup.addKnownOffline(OWNER_ID, "Owner");

        seedSampleLines(owner.player);
        metroService.addLineManager(admin.player, "Red", mgrId, "Mgr");

        // /metro owner Red -> shows current creator and 1 manager
        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"owner", "Red"});
        assertTrue(owner.joinedPlain().contains("Owner"));
        assertTrue(owner.joinedPlain().contains("managers: 1"));
        owner.clear();

        // Tab completions: non-OP owner sees only players (Bob, Mgr), NOT "server"
        List<String> ownerTargets = command.onTabComplete(owner.player, bukkitCmd, "metro", new String[] {"owner", "Red", ""});
        assertEquals(Arrays.asList("Bob", "Mgr"), ownerTargets);

        // Tab completions: OP admin sees "server" plus players (Bob, Mgr)
        List<String> adminTargets = command.onTabComplete(admin.player, bukkitCmd, "metro", new String[] {"owner", "Red", ""});
        assertEquals(Arrays.asList("server", "Bob", "Mgr"), adminTargets);

        // Non-OP creator CANNOT transfer line to "server"
        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"owner", "Red", "server"});
        assertTrue(owner.joinedPlain().contains("do not have permission"));
        assertEquals(OWNER_ID, registry.lineByName("Red").creatorUuid());
        owner.clear();

        // Manager cannot hijack creator via /metro owner
        command.onCommand(mgr.player, bukkitCmd, "metro", new String[] {"owner", "Red", "Mgr"});
        assertTrue(mgr.joinedPlain().contains("do not have permission"));
        assertEquals(OWNER_ID, registry.lineByName("Red").creatorUuid());

        // Owner transfers creator to Bob -> Bob becomes creator, Mgr stays manager unchanged!
        command.onCommand(owner.player, bukkitCmd, "metro", new String[] {"owner", "Red", "Bob"});
        assertEquals(bobId, registry.lineByName("Red").creatorUuid());
        assertFalse(registry.lineByName("Red").isServerLine());
        assertTrue(registry.lineByName("Red").isManager(mgrId), "Existing manager must remain unchanged");
        assertTrue(owner.joinedPlain().contains("Bob"));

        // OP transfers line to Server (public / creatorless) -> creator becomes null, Mgr stays manager!
        command.onCommand(admin.player, bukkitCmd, "metro", new String[] {"owner", "Red", "server"});
        assertNull(registry.lineByName("Red").creatorUuid());
        assertTrue(registry.lineByName("Red").isServerLine());
        assertTrue(registry.lineByName("Red").isManager(mgrId), "Existing manager must remain unchanged on server line");
        assertTrue(admin.joinedPlain().contains("Server (Public)"));
        admin.clear();

        // Tab completions on a Server line omit "server" (already server)
        assertFalse(command.onTabComplete(admin.player, bukkitCmd, "metro", new String[] {"owner", "Red", ""})
                .contains("server"));

        // Re-transferring an already-server line to server reports already-server cleanly
        command.onCommand(admin.player, bukkitCmd, "metro", new String[] {"owner", "Red", "none"});
        assertTrue(admin.joinedPlain().contains("already owned by Server"));
        admin.clear();

        // OP transfers Server line back to Owner -> Owner becomes creator, Mgr STILL stays manager!
        command.onCommand(admin.player, bukkitCmd, "metro", new String[] {"owner", "Red", "Owner"});
        assertEquals(OWNER_ID, registry.lineByName("Red").creatorUuid());
        assertFalse(registry.lineByName("Red").isServerLine());
        assertTrue(registry.lineByName("Red").isManager(mgrId));
    }

    private void seedSampleLines(Player creator) {
        BlockPos p0a = pos(0, 65, 0);
        BlockPos p0b = pos(0, 65, 2);
        BlockPos p1 = pos(20, 65, 0);
        BlockPos rPos = pos(6, 63, 0);
        placeSignWithRail(p0a);
        placeSignWithRail(p0b);
        placeSignWithRail(p1);
        placeSignOnly(rPos);

        metroService.createOrAttachPlatform(
                creator, p0a, Direction.SOUTH, "Red", 0, Direction.EAST, PlatformBound.FORWARD, "Central Street");
        metroService.createOrAttachPlatform(
                creator, p0b, Direction.NORTH, "Red", 0, Direction.WEST, PlatformBound.BACKWARD, "Central Street");
        metroService.createOrAttachPlatform(
                creator, p1, Direction.SOUTH, "Red", 1, Direction.WEST, PlatformBound.BACKWARD, "Grand Central Station");
        metroService.createRouter(
                creator, rPos, Direction.WEST, "Red", RouterRule.parse("1E"), RouterRule.empty());
    }

    private void placeSignWithRail(BlockPos signPos) {
        placeSignOnly(signPos);
        blocks.put(signPos.down(1), mockBlock(Material.RAIL));
    }

    private void placeSignOnly(BlockPos signPos) {
        Block block = mock(Block.class);
        WallSign data = mock(WallSign.class);
        Sign sign = mock(Sign.class);
        final String[] lines = new String[] {"", "", "", ""};
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(signPos.x());
        when(block.getY()).thenReturn(signPos.y());
        when(block.getZ()).thenReturn(signPos.z());
        when(block.getType()).thenReturn(Material.WALL_SIGN);
        when(block.getBlockData()).thenReturn(data);
        when(data.getFacing()).thenReturn(BlockFace.SOUTH);
        when(block.getState()).thenReturn(sign);
        when(sign.getLines()).thenAnswer(inv -> lines.clone());
        when(sign.getLine(anyInt())).thenAnswer(inv -> lines[(Integer) inv.getArgument(0)]);
        org.mockito.Mockito.doAnswer(inv -> {
            int i = inv.getArgument(0);
            String v = inv.getArgument(1);
            lines[i] = v == null ? "" : v;
            return null;
        }).when(sign).setLine(anyInt(), any());
        blocks.put(signPos, block);
    }

    private Block mockBlock(Material material) {
        Block b = mock(Block.class);
        when(b.getWorld()).thenReturn(world);
        when(b.getType()).thenReturn(material);
        return b;
    }

    private static BlockPos pos(int x, int y, int z) {
        return new BlockPos(WORLD_ID, x, y, z);
    }

    private static MessageService createMessages(final List<String> sink) {
        CatalogLoader loader = new CatalogLoader(new File("unused"), new Function<String, InputStream>() {
            @Override
            public InputStream apply(String path) {
                return MetroCommandAndCompletionsTest.class.getClassLoader().getResourceAsStream(path);
            }
        });
        List<LocalizedMessage> issues = new ArrayList<LocalizedMessage>();
        Map<String, Map<String, MessageTemplate>> defaults = loader.loadJarDefaults(issues);
        Logger logger = Logger.getLogger("metro-command-test-" + UUID.randomUUID());
        logger.setUseParentHandlers(false);
        logger.setLevel(Level.ALL);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                sink.add(record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return new MessageService(LocaleCatalog.of(defaults), "en_us", new LocaleResolver(), logger);
    }

    private static final class TestSender {
        final Player player;
        final List<String> messages = new ArrayList<String>();

        TestSender(String name, UUID id, String... permissions) {
            final Set<String> granted = new HashSet<String>(Arrays.asList(permissions));
            this.player = mock(Player.class);
            when(player.getName()).thenReturn(name);
            when(player.getUniqueId()).thenReturn(id);
            when(player.getLocale()).thenReturn("en_us");
            when(player.hasPermission(anyString())).thenAnswer(inv -> granted.contains(inv.getArgument(0)));
            org.mockito.Mockito.doAnswer(inv -> {
                messages.add(inv.getArgument(0));
                return null;
            }).when(player).sendMessage(any(String.class));
        }

        void clear() {
            messages.clear();
        }

        String joinedPlain() {
            StringBuilder sb = new StringBuilder();
            for (String msg : messages) {
                sb.append(ChatColor.stripColor(msg)).append('\n');
            }
            return sb.toString();
        }
    }

    private static final class StubPlayerLookup implements CommandContext.PlayerLookup {
        private final Map<UUID, String> online = new LinkedHashMap<UUID, String>();
        private final Map<UUID, String> offline = new LinkedHashMap<UUID, String>();

        void addOnline(UUID id, String name) {
            online.put(id, name);
        }

        void addKnownOffline(UUID id, String name) {
            offline.put(id, name);
        }

        @Override
        public CommandContext.ResolvedPlayer findOnline(String name) {
            for (Map.Entry<UUID, String> entry : online.entrySet()) {
                if (entry.getValue().equalsIgnoreCase(name)) {
                    return new CommandContext.ResolvedPlayer(entry.getKey(), entry.getValue());
                }
            }
            return null;
        }

        @Override
        public CommandContext.ResolvedPlayer findKnownOffline(String name) {
            for (Map.Entry<UUID, String> entry : offline.entrySet()) {
                if (entry.getValue().equalsIgnoreCase(name)) {
                    return new CommandContext.ResolvedPlayer(entry.getKey(), entry.getValue());
                }
            }
            return null;
        }

        @Override
        public String nameForUuid(UUID uuid) {
            if (online.containsKey(uuid)) {
                return online.get(uuid);
            }
            if (offline.containsKey(uuid)) {
                return offline.get(uuid);
            }
            return uuid == null ? null : uuid.toString();
        }

        @Override
        public List<String> onlinePlayerNames() {
            List<String> names = new ArrayList<String>(online.values());
            Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
            return names;
        }
    }
}
