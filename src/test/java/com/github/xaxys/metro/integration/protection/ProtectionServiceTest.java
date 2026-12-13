package com.github.xaxys.metro.integration.protection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.SemanticVersion;
import com.github.xaxys.metro.config.IntegrationConfig;
import com.github.xaxys.metro.i18n.CatalogLoader;
import com.github.xaxys.metro.i18n.LocaleCatalog;
import com.github.xaxys.metro.i18n.LocaleResolver;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.i18n.MessageTemplate;
import com.github.xaxys.metro.service.ProtectionGateway;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.stubbing.Answer;

class ProtectionServiceTest {

    private static MessageService createMessages(List<String> logSink) {
        CatalogLoader loader = new CatalogLoader(new File("unused"), new Function<String, InputStream>() {
            @Override
            public InputStream apply(String path) {
                return ProtectionServiceTest.class.getClassLoader().getResourceAsStream(path);
            }
        });
        List<LocalizedMessage> issues = new ArrayList<LocalizedMessage>();
        Map<String, Map<String, MessageTemplate>> defaults = loader.loadJarDefaults(issues);
        Logger logger = Logger.getLogger("metro-protection-test-" + UUID.randomUUID());
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                logSink.add(record.getLevel().getName() + ":" + record.getMessage());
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

    private static IntegrationConfig config(boolean checkDestMove, boolean genericProbe) {
        return new IntegrationConfig(
                true,
                checkDestMove,
                genericProbe,
                true,
                IntegrationConfig.DEFAULT_RESIDENCE_USE_FLAG,
                IntegrationConfig.DEFAULT_RESIDENCE_BUILD_FLAG,
                true,
                true,
                true,
                true,
                true,
                true,
                true,
                true,
                IntegrationConfig.DEFAULT_COREPROTECT_ACTOR,
                true,
                false);
    }

    private static Location mockLocation() {
        World world = mock(World.class);
        when(world.getName()).thenReturn("world");
        Block block = mock(Block.class);
        when(block.getWorld()).thenReturn(world);
        Location loc = mock(Location.class);
        when(loc.getWorld()).thenReturn(world);
        when(loc.getBlock()).thenReturn(block);
        return loc;
    }

    @Test
    void absentPluginsLeaveNoActiveHooksAndProduceNoErrors() {
        Plugin plugin = mock(Plugin.class);
        PluginManager pm = mock(PluginManager.class);
        List<String> logs = new ArrayList<String>();
        MessageService messages = createMessages(logs);
        SelectionContext ctx = SelectionContext.of(SemanticVersion.of(1, 20, 4), Collections.<String, String>emptyMap());

        ProtectionService service = new ProtectionService(plugin, pm, messages);
        service.onLoad();
        service.onEnable(IntegrationConfig.defaults(), ctx);

        assertTrue(service.activeHookNames().isEmpty());
        assertTrue(logs.isEmpty());

        Player player = mock(Player.class);
        Location loc = mockLocation();
        assertTrue(service.allows(player, ProtectionAction.CREATE, loc));
        assertTrue(service.allows(player, ProtectionAction.DESTROY, loc));
        assertTrue(service.allows(player, ProtectionAction.USE, loc));
        assertTrue(service.canEnter(player, loc));
        assertTrue(service.checkDestinationEntry(player, loc));
        assertFalse(service.isDestinationMoveCheckEnabled());
    }

    @Test
    void missingPluginClassesDuringBindAreIsolatedPerHook() {
        Plugin plugin = mock(Plugin.class);
        PluginManager pm = mock(PluginManager.class);
        when(pm.isPluginEnabled(ResidenceHook.PLUGIN_NAME)).thenReturn(true);
        when(pm.isPluginEnabled(WorldGuardHook.PLUGIN_NAME)).thenReturn(true);
        when(pm.isPluginEnabled(GriefPreventionHook.PLUGIN_NAME)).thenReturn(true);
        when(pm.isPluginEnabled(TownyHook.PLUGIN_NAME)).thenReturn(true);
        when(pm.isPluginEnabled(LandsHook.PLUGIN_NAME)).thenReturn(true);
        when(pm.isPluginEnabled(PlotSquaredHook.PLUGIN_NAME)).thenReturn(true);

        List<String> logs = new ArrayList<String>();
        MessageService messages = createMessages(logs);
        SelectionContext ctx = SelectionContext.of(SemanticVersion.of(1, 20, 4), Collections.<String, String>emptyMap());

        ProtectionService service = new ProtectionService(plugin, pm, messages);
        service.onEnable(IntegrationConfig.defaults(), ctx);

        assertTrue(service.activeHookNames().isEmpty());
        assertEquals(6, logs.size());
    }

    @Test
    void throwingHookFailsClosedForCreateAndDestroyNeverSilentlyFailingOpen() {
        Plugin plugin = mock(Plugin.class);
        PluginManager pm = mock(PluginManager.class);
        List<String> logs = new ArrayList<String>();
        MessageService messages = createMessages(logs);

        ProtectionService service = new ProtectionService(plugin, pm, messages);
        service.registerHook(new ProtectionHook() {
            @Override
            public String name() {
                return "BrokenGuard";
            }

            @Override
            public boolean allows(Player player, ProtectionAction action, Location location) {
                throw new IllegalStateException("simulated.hook.failure");
            }
        });

        Player player = mock(Player.class);
        Location loc = mockLocation();

        // CREATE and DESTROY must fail CLOSED (return false) and keep the hook registered
        assertFalse(service.allows(player, ProtectionAction.CREATE, loc));
        assertFalse(service.allows(player, ProtectionAction.DESTROY, loc));
        assertEquals(Collections.singletonList("BrokenGuard"), service.activeHookNames());

        // USE and ENTER_REGION log the failure without breaking public transit
        assertTrue(service.allows(player, ProtectionAction.USE, loc));
        assertTrue(service.canEnter(player, loc));
        assertEquals(4, logs.size());

        // Null inputs always fail closed
        assertFalse(service.allows(null, ProtectionAction.CREATE, loc));
        assertFalse(service.allows(player, ProtectionAction.CREATE, null));
    }

    @Test
    void destinationEntryHonorsConfigAndAggregatesHooks() {
        Plugin plugin = mock(Plugin.class);
        PluginManager pm = mock(PluginManager.class);
        List<String> logs = new ArrayList<String>();
        MessageService messages = createMessages(logs);
        SelectionContext ctx = SelectionContext.of(SemanticVersion.of(1, 20, 4), Collections.<String, String>emptyMap());

        ProtectionHook denyEntryHook = new ProtectionHook() {
            @Override
            public String name() {
                return "StubEntry";
            }

            @Override
            public boolean allows(Player player, ProtectionAction action, Location location) {
                return action != ProtectionAction.ENTER_REGION;
            }
        };

        ProtectionService service = new ProtectionService(plugin, pm, messages);
        service.reload(config(false, false), ctx);
        service.registerHook(denyEntryHook);

        Player player = mock(Player.class);
        Location loc = mockLocation();

        // canEnter always queries ENTER_REGION directly
        assertFalse(service.canEnter(player, loc));
        // checkDestinationEntry is skipped when check-destination-move is false
        assertTrue(service.checkDestinationEntry(player, loc));
        assertFalse(service.isDestinationMoveCheckEnabled());

        // Enable check-destination-move
        service.reload(config(true, false), ctx);
        service.registerHook(denyEntryHook);
        assertTrue(service.isDestinationMoveCheckEnabled());
        assertFalse(service.checkDestinationEntry(player, loc));
        assertEquals("integration.protection.denied-destination", service.deniedMessageKey(ProtectionAction.ENTER_REGION));
    }

    @Test
    void genericEventProbeIsOptInOffByDefaultAndOnlyProbesCreateAndDestroy() {
        Plugin plugin = mock(Plugin.class);
        PluginManager pm = mock(PluginManager.class);
        List<String> logs = new ArrayList<String>();
        MessageService messages = createMessages(logs);
        SelectionContext ctx = SelectionContext.of(SemanticVersion.of(1, 20, 4), Collections.<String, String>emptyMap());

        ProtectionService service = new ProtectionService(plugin, pm, messages);
        service.reload(config(false, false), ctx);
        assertFalse(service.activeHookNames().contains(GenericEventProbeHook.HOOK_NAME));

        // Opt in
        service.reload(config(false, true), ctx);
        assertTrue(service.activeHookNames().contains(GenericEventProbeHook.HOOK_NAME));
        assertEquals(1, logs.size());

        Player player = mock(Player.class);
        Location loc = mockLocation();

        // USE and ENTER_REGION never fire BlockBreakEvent
        assertTrue(service.allows(player, ProtectionAction.USE, loc));
        assertTrue(service.canEnter(player, loc));
        verify(pm, never()).callEvent(any(Event.class));

        // CREATE/DESTROY fire ProbeBlockBreakEvent and respect cancellation
        final ProtectionGateway gateway = service;
        doAnswer(new Answer<Void>() {
            @Override
            public Void answer(InvocationOnMock invocation) {
                BlockBreakEvent event = invocation.getArgument(0);
                assertTrue(gateway.isSyntheticProbe(event));
                assertTrue(ProtectionService.isSyntheticProbeEvent(event));
                event.setCancelled(true);
                return null;
            }
        }).when(pm).callEvent(any(BlockBreakEvent.class));

        assertFalse(gateway.isSyntheticProbe(new BlockBreakEvent(loc.getBlock(), player)));
        assertFalse(gateway.allows(player, ProtectionGateway.Action.CREATE, loc));
        assertFalse(gateway.allows(player, ProtectionGateway.Action.DESTROY, loc));
        assertTrue(gateway.allows(player, ProtectionGateway.Action.USE, loc));
        verify(pm, times(2)).callEvent(any(BlockBreakEvent.class));
    }

    @Test
    void genericEventProbeGuardsAgainstRecursiveReEntryAndClearsThreadLocal() {
        Plugin plugin = mock(Plugin.class);
        PluginManager pm = mock(PluginManager.class);
        List<String> logs = new ArrayList<String>();
        MessageService messages = createMessages(logs);
        SelectionContext ctx = SelectionContext.of(SemanticVersion.of(1, 20, 4), Collections.<String, String>emptyMap());

        final ProtectionService service = new ProtectionService(plugin, pm, messages);
        service.reload(config(false, true), ctx);

        final Player player = mock(Player.class);
        final Location loc = mockLocation();
        final int[] listenerCalls = {0};

        // Simulate a BlockBreakEvent listener that re-enters ProtectionService.allows(DESTROY)
        doAnswer(new Answer<Void>() {
            @Override
            public Void answer(InvocationOnMock invocation) {
                BlockBreakEvent event = invocation.getArgument(0);
                listenerCalls[0]++;
                assertTrue(service.isSyntheticProbe(event));
                // Re-entrant call must short-circuit cleanly without StackOverflowError
                assertTrue(service.allows(player, ProtectionAction.DESTROY, loc));
                event.setCancelled(true);
                return null;
            }
        }).when(pm).callEvent(any(BlockBreakEvent.class));

        assertFalse(service.allows(player, ProtectionAction.DESTROY, loc));
        assertEquals(1, listenerCalls[0]);

        // Verify ThreadLocal is cleared even after a listener throws
        doAnswer(new Answer<Void>() {
            @Override
            public Void answer(InvocationOnMock invocation) {
                throw new RuntimeException("listener.boom");
            }
        }).when(pm).callEvent(any(BlockBreakEvent.class));
        assertFalse(service.allows(player, ProtectionAction.DESTROY, loc));

        // Subsequent normal probe still executes (ThreadLocal was cleaned in finally)
        doAnswer(new Answer<Void>() {
            @Override
            public Void answer(InvocationOnMock invocation) {
                listenerCalls[0]++;
                return null;
            }
        }).when(pm).callEvent(any(BlockBreakEvent.class));
        assertTrue(service.allows(player, ProtectionAction.DESTROY, loc));
        assertEquals(2, listenerCalls[0]);
    }

    @Test
    void pluginDisableRemovesHookEvenWhilePluginManagerStillReportsEnabled() {
        Plugin plugin = mock(Plugin.class);
        PluginManager pm = mock(PluginManager.class);
        when(pm.isPluginEnabled(ResidenceHook.PLUGIN_NAME)).thenReturn(true);

        List<String> logs = new ArrayList<String>();
        MessageService messages = createMessages(logs);
        SelectionContext ctx = SelectionContext.of(SemanticVersion.of(1, 20, 4), Collections.<String, String>emptyMap());
        ProtectionHook fakeRes = mock(ProtectionHook.class);
        when(fakeRes.name()).thenReturn(ResidenceHook.PLUGIN_NAME);
        when(fakeRes.pluginName()).thenReturn(ResidenceHook.PLUGIN_NAME);
        when(fakeRes.allows(any(Player.class), any(ProtectionAction.class), any(Location.class))).thenReturn(false);

        ProtectionService service = new ProtectionService(
                plugin,
                pm,
                messages,
                (p, c, cfg, wg, lands) -> fakeRes,
                (p, c, cfg, wg, lands) -> null,
                (p, c, cfg, wg, lands) -> null,
                (p, c, cfg, wg, lands) -> null,
                (p, c, cfg, wg, lands) -> null,
                (p, c, cfg, wg, lands) -> null);

        service.onEnable(IntegrationConfig.defaults(), ctx);
        assertEquals(Collections.singletonList(ResidenceHook.PLUGIN_NAME), service.activeHookNames());

        // Simulate PluginDisableEvent where isPluginEnabled is still true
        service.onPluginDisable(ResidenceHook.PLUGIN_NAME);
        assertTrue(service.activeHookNames().isEmpty());
        verify(fakeRes, times(1)).close();

        // Dynamic re-enable rebinds hook
        service.onPluginEnable(ResidenceHook.PLUGIN_NAME);
        assertEquals(Collections.singletonList(ResidenceHook.PLUGIN_NAME), service.activeHookNames());

        service.shutdown();
        assertTrue(service.activeHookNames().isEmpty());
        verify(fakeRes, times(2)).close();
    }

    @Test
    void lineAdminDelegationAggregatesHooksAndIsolatesFailures() {
        Plugin plugin = mock(Plugin.class);
        PluginManager pm = mock(PluginManager.class);
        List<String> logs = new ArrayList<String>();
        MessageService messages = createMessages(logs);
        ProtectionService service = new ProtectionService(plugin, pm, messages);

        Player player = mock(Player.class);
        Location loc = mockLocation();

        // No hooks registered -> false, null inputs -> false
        assertFalse(service.hasLineAdminDelegation(player, loc));
        assertFalse(service.hasLineAdminDelegation(null, loc));
        assertFalse(service.hasLineAdminDelegation(player, null));

        // Throwing hook is isolated and does not prevent a subsequent hook from delegating
        service.registerHook(new ProtectionHook() {
            @Override
            public String name() {
                return "BrokenDelegator";
            }

            @Override
            public boolean allows(Player p, ProtectionAction action, Location location) {
                return true;
            }

            @Override
            public boolean hasLineAdminDelegation(Player p, Location anchorLocation) {
                throw new RuntimeException("delegation.boom");
            }
        });
        assertFalse(service.hasLineAdminDelegation(player, loc));
        assertEquals(1, logs.size());

        service.registerHook(new ProtectionHook() {
            @Override
            public String name() {
                return "GoodDelegator";
            }

            @Override
            public boolean allows(Player p, ProtectionAction action, Location location) {
                return true;
            }

            @Override
            public boolean hasLineAdminDelegation(Player p, Location anchorLocation) {
                return anchorLocation == loc;
            }
        });
        assertTrue(service.hasLineAdminDelegation(player, loc));
    }
}
