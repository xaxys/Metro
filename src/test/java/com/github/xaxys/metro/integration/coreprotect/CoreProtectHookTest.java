package com.github.xaxys.metro.integration.coreprotect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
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
import com.github.xaxys.metro.service.AuditGateway;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;

class CoreProtectHookTest {

    public interface FakeCoreProtectPlugin extends Plugin {
        Object getAPI();
    }

    public static class StubBlockStateApi {
        boolean enabled = true;
        int apiVersion = 10;
        boolean throwOnLog = false;
        final List<String> calls = new ArrayList<String>();

        public boolean isEnabled() {
            return enabled;
        }

        public int APIVersion() {
            return apiVersion;
        }

        public boolean logRemoval(String user, BlockState state) {
            if (throwOnLog) {
                throw new RuntimeException("cp.boom");
            }
            calls.add("removal:" + user + ":" + state.getType().name());
            return true;
        }

        public boolean logPlacement(String user, BlockState state) {
            if (throwOnLog) {
                throw new RuntimeException("cp.boom");
            }
            calls.add("placement:" + user + ":" + state.getType().name());
            return true;
        }

        public boolean logInteraction(String user, Location location) {
            if (throwOnLog) {
                throw new RuntimeException("cp.boom");
            }
            calls.add("interaction:" + user + ":" + location.getBlockX());
            return true;
        }
    }

    public static class StubBlockDataApi {
        boolean enabled = true;
        int apiVersion = 6;
        final List<String> calls = new ArrayList<String>();

        public boolean isEnabled() {
            return enabled;
        }

        public int APIVersion() {
            return apiVersion;
        }

        public boolean logRemoval(String user, Location loc, Material type, BlockData data) {
            calls.add("removal-data:" + user + ":" + type.name());
            return true;
        }

        public boolean logPlacement(String user, Location loc, Material type, BlockData data) {
            calls.add("placement-data:" + user + ":" + type.name());
            return true;
        }

        public boolean logInteraction(String user, Location loc) {
            calls.add("interaction:" + user + ":" + loc.getBlockX());
            return true;
        }
    }

    public static class StubLegacyByteApi {
        boolean enabled = true;
        int apiVersion = 5;
        final List<String> calls = new ArrayList<String>();

        public boolean isEnabled() {
            return enabled;
        }

        public int APIVersion() {
            return apiVersion;
        }

        public boolean logRemoval(String user, Location loc, Material type, byte data) {
            calls.add("removal-byte:" + user + ":" + type.name() + ":" + (data & 0xFF));
            return true;
        }

        public boolean logPlacement(String user, Location loc, Material type, byte data) {
            calls.add("placement-byte:" + user + ":" + type.name() + ":" + (data & 0xFF));
            return true;
        }

        public boolean logInteraction(String user, Location loc) {
            calls.add("interaction:" + user + ":" + loc.getBlockX());
            return true;
        }
    }

    private static MessageService createMessages(List<String> logSink) {
        CatalogLoader loader = new CatalogLoader(new File("unused"), new Function<String, InputStream>() {
            @Override
            public InputStream apply(String path) {
                return CoreProtectHookTest.class.getClassLoader().getResourceAsStream(path);
            }
        });
        List<LocalizedMessage> issues = new ArrayList<LocalizedMessage>();
        Map<String, Map<String, MessageTemplate>> defaults = loader.loadJarDefaults(issues);
        Logger logger = Logger.getLogger("metro-cp-test-" + UUID.randomUUID());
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

    private static IntegrationConfig config(boolean enabled, String actorName) {
        return new IntegrationConfig(
                true, false, false, true,
                IntegrationConfig.DEFAULT_RESIDENCE_USE_FLAG,
                IntegrationConfig.DEFAULT_RESIDENCE_BUILD_FLAG,
                true, true, true, true, true, true, true,
                enabled, actorName, true, false);
    }

    private static BlockState mockState(Material material) {
        Location loc = mock(Location.class);
        when(loc.getBlockX()).thenReturn(42);
        BlockData data = mock(BlockData.class);
        BlockState state = mock(BlockState.class);
        when(state.getType()).thenReturn(material);
        when(state.getLocation()).thenReturn(loc);
        when(state.getBlockData()).thenReturn(data);
        return state;
    }

    @Test
    void logsSignEditRemovalThenPlacementSignRemovalAndCartSpawnWithActorFallback() {
        PluginManager pm = mock(PluginManager.class);
        FakeCoreProtectPlugin cpPlugin = mock(FakeCoreProtectPlugin.class);
        StubBlockStateApi api = new StubBlockStateApi();
        when(pm.isPluginEnabled(CoreProtectHook.PLUGIN_NAME)).thenReturn(true);
        when(pm.getPlugin(CoreProtectHook.PLUGIN_NAME)).thenReturn(cpPlugin);
        when(cpPlugin.getAPI()).thenReturn(api);

        List<String> logs = new ArrayList<String>();
        CoreProtectHook hook = new CoreProtectHook(pm, createMessages(logs));
        SelectionContext ctx = SelectionContext.of(
                SemanticVersion.of(1, 20, 4), Collections.singletonMap("CoreProtect", "22.4"));

        assertTrue(hook.sync(config(true, "#metro"), ctx));
        assertTrue(hook.isActive());
        assertEquals("coreprotect-blockstate", hook.bindingId());

        BlockState oldState = mockState(Material.WALL_SIGN);
        BlockState newState = mockState(Material.SIGN);
        Location signLoc = mock(Location.class);
        when(signLoc.getBlockX()).thenReturn(15);

        // Sign edit logs removal(old) THEN placement(new) through AuditGateway interface
        AuditGateway audit = hook;
        audit.logSignEdit("Alice", oldState, newState);
        // Blank/null actor falls back to #metro
        audit.logSignEdit("   ", oldState, newState);
        audit.logSignRemoval(null, oldState);
        audit.logCartSpawn("Bob", signLoc);

        assertEquals(6, api.calls.size());
        assertEquals("removal:Alice:WALL_SIGN", api.calls.get(0));
        assertEquals("placement:Alice:SIGN", api.calls.get(1));
        assertEquals("removal:#metro:WALL_SIGN", api.calls.get(2));
        assertEquals("placement:#metro:SIGN", api.calls.get(3));
        assertEquals("removal:#metro:WALL_SIGN", api.calls.get(4));
        assertEquals("interaction:Bob:15", api.calls.get(5));

        // Runtime exceptions from CoreProtect are caught and logged without throwing
        api.throwOnLog = true;
        hook.logSignEdit("Alice", oldState, newState);
        hook.logSignRemoval("Alice", oldState);
        hook.logCartSpawn("Bob", signLoc);
        assertTrue(logs.size() >= 4);

        // PluginDisableEvent detaches immediately even while isPluginEnabled still returns true
        hook.onPluginDisable(CoreProtectHook.PLUGIN_NAME);
        assertFalse(hook.isActive());
    }

    @Test
    void fallsBackToBlockDataOverloadsOnApiV6WithoutBlockStateOverloads() {
        PluginManager pm = mock(PluginManager.class);
        FakeCoreProtectPlugin cpPlugin = mock(FakeCoreProtectPlugin.class);
        StubBlockDataApi api = new StubBlockDataApi();
        when(pm.isPluginEnabled(CoreProtectHook.PLUGIN_NAME)).thenReturn(true);
        when(pm.getPlugin(CoreProtectHook.PLUGIN_NAME)).thenReturn(cpPlugin);
        when(cpPlugin.getAPI()).thenReturn(api);

        List<String> logs = new ArrayList<String>();
        CoreProtectHook hook = new CoreProtectHook(pm, createMessages(logs));
        SelectionContext ctx = SelectionContext.of(
                SemanticVersion.of(1, 13, 2), Collections.singletonMap("CoreProtect", "19.5"));

        assertTrue(hook.sync(config(true, "#metro"), ctx));
        assertEquals("coreprotect-blockdata", hook.bindingId());

        hook.logSignEdit("Builder", mockState(Material.WALL_SIGN), mockState(Material.WALL_SIGN));
        assertEquals(2, api.calls.size());
        assertEquals("removal-data:Builder:WALL_SIGN", api.calls.get(0));
        assertEquals("placement-data:Builder:WALL_SIGN", api.calls.get(1));
    }

    @Test
    @SuppressWarnings("deprecation")
    void fallsBackToLegacyByteOverloadsOnPre1_13Servers() {
        PluginManager pm = mock(PluginManager.class);
        FakeCoreProtectPlugin cpPlugin = mock(FakeCoreProtectPlugin.class);
        StubLegacyByteApi api = new StubLegacyByteApi();
        when(pm.isPluginEnabled(CoreProtectHook.PLUGIN_NAME)).thenReturn(true);
        when(pm.getPlugin(CoreProtectHook.PLUGIN_NAME)).thenReturn(cpPlugin);
        when(cpPlugin.getAPI()).thenReturn(api);

        List<String> logs = new ArrayList<String>();
        CoreProtectHook hook = new CoreProtectHook(pm, createMessages(logs));
        SelectionContext ctx112 = SelectionContext.of(
                SemanticVersion.of(1, 12, 2), Collections.singletonMap("CoreProtect", "2.14.2"));

        assertTrue(hook.sync(config(true, "#metro"), ctx112));
        assertEquals("coreprotect-legacy-byte", hook.bindingId());

        BlockState oldState = mockState(Material.WALL_SIGN);
        when(oldState.getRawData()).thenReturn((byte) 3);
        BlockState newState = mockState(Material.WALL_SIGN);
        when(newState.getRawData()).thenReturn((byte) 5);

        hook.logSignEdit("LegacyBuilder", oldState, newState);
        assertEquals(2, api.calls.size());
        assertEquals("removal-byte:LegacyBuilder:WALL_SIGN:3", api.calls.get(0));
        assertEquals("placement-byte:LegacyBuilder:WALL_SIGN:5", api.calls.get(1));

        // API version < 5 is rejected even on pre-1.13
        hook.shutdown();
        api.apiVersion = 4;
        assertFalse(hook.sync(config(true, "#metro"), ctx112));
        assertFalse(hook.isActive());
    }

    @Test
    void skipsWhenAbsentDisabledInConfigApiDisabledOrOldApiVersion() {
        PluginManager pm = mock(PluginManager.class);
        FakeCoreProtectPlugin cpPlugin = mock(FakeCoreProtectPlugin.class);
        StubBlockStateApi api = new StubBlockStateApi();
        List<String> logs = new ArrayList<String>();
        CoreProtectHook hook = new CoreProtectHook(pm, createMessages(logs));
        SelectionContext ctx = SelectionContext.of(
                SemanticVersion.of(1, 20, 4), Collections.<String, String>emptyMap());

        // Absent plugin -> inactive, no warning logs
        when(pm.isPluginEnabled(CoreProtectHook.PLUGIN_NAME)).thenReturn(false);
        assertFalse(hook.sync(config(true, "#metro"), ctx));
        assertFalse(hook.isActive());
        assertTrue(logs.isEmpty());

        // Disabled in config
        when(pm.isPluginEnabled(CoreProtectHook.PLUGIN_NAME)).thenReturn(true);
        when(pm.getPlugin(CoreProtectHook.PLUGIN_NAME)).thenReturn(cpPlugin);
        when(cpPlugin.getAPI()).thenReturn(api);
        assertFalse(hook.sync(config(false, "#metro"), ctx));
        assertFalse(hook.isActive());

        // API disabled (api.isEnabled() == false)
        api.enabled = false;
        assertFalse(hook.sync(config(true, "#metro"), ctx));
        assertFalse(hook.isActive());

        // API version < 6
        api.enabled = true;
        api.apiVersion = 5;
        assertFalse(hook.sync(config(true, "#metro"), ctx));
        assertFalse(hook.isActive());
        assertEquals(2, logs.size());
    }
}
