package com.github.xaxys.metro.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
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
import com.github.xaxys.metro.integration.coreprotect.CoreProtectHook;
import com.github.xaxys.metro.integration.papi.PlaceholderHook;
import com.github.xaxys.metro.integration.protection.ProtectionService;
import com.github.xaxys.metro.integration.worldedit.WorldEditHook;
import com.github.xaxys.metro.state.MetroRegistry;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;

class IntegrationManagerTest {

    private static MessageService createMessages(List<String> logSink) {
        CatalogLoader loader = new CatalogLoader(new File("unused"), new Function<String, InputStream>() {
            @Override
            public InputStream apply(String path) {
                return IntegrationManagerTest.class.getClassLoader().getResourceAsStream(path);
            }
        });
        List<LocalizedMessage> issues = new ArrayList<LocalizedMessage>();
        Map<String, Map<String, MessageTemplate>> defaults = loader.loadJarDefaults(issues);
        Logger logger = Logger.getLogger("metro-integration-mgr-test-" + UUID.randomUUID());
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

    @Test
    void fullLifecycleSucceedsCleanlyWhenAllOptionalPluginsAreAbsent() {
        Plugin plugin = mock(Plugin.class);
        PluginManager pm = mock(PluginManager.class);
        List<String> logs = new ArrayList<String>();
        MessageService messages = createMessages(logs);
        MetroRegistry registry = new MetroRegistry();
        SelectionContext ctx = SelectionContext.of(
                SemanticVersion.of(1, 20, 4), Collections.<String, String>emptyMap());

        ProtectionService protectionService = new ProtectionService(plugin, pm, null);
        IntegrationManager manager = new IntegrationManager(plugin, pm, protectionService);

        manager.onLoad();
        manager.onEnable(IntegrationConfig.defaults(), registry.asyncSnapshot(), messages, ctx, null);

        assertNotNull(manager.protectionService());
        assertEquals(manager.protectionService(), manager.protectionGateway());
        assertNotNull(manager.placeholderHook());
        assertNotNull(manager.coreProtectHook());
        assertEquals(manager.coreProtectHook(), manager.auditGateway());
        assertNotNull(manager.worldEditHook());
        assertFalse(manager.placeholderHook().isActive());
        assertFalse(manager.coreProtectHook().isActive());
        assertFalse(manager.worldEditHook().isActive());
        assertTrue(manager.activeIntegrations().isEmpty());
        assertTrue(logs.isEmpty());
        verify(pm, times(1)).registerEvents(any(Listener.class), eq(plugin));

        manager.reload(IntegrationConfig.defaults());
        assertTrue(manager.activeIntegrations().isEmpty());

        manager.onDisable();
        // Idempotent second onDisable
        manager.onDisable();
    }

    @Test
    void isolatesLinkageAndMissingClassFailuresAcrossAllOptionalPlugins() {
        Plugin plugin = mock(Plugin.class);
        PluginManager pm = mock(PluginManager.class);
        when(pm.isPluginEnabled(any(String.class))).thenReturn(true);

        List<String> logs = new ArrayList<String>();
        MessageService messages = createMessages(logs);
        MetroRegistry registry = new MetroRegistry();
        SelectionContext ctx = SelectionContext.of(
                SemanticVersion.of(1, 20, 4), Collections.<String, String>emptyMap());

        ProtectionService protectionService = new ProtectionService(plugin, pm, null);
        IntegrationManager manager = new IntegrationManager(plugin, pm, protectionService);

        manager.onLoad();
        manager.onEnable(IntegrationConfig.defaults(), registry.asyncSnapshot(), messages, ctx, null);

        // None of PAPI/WE/WG/Residence/GP/Towny/Lands/PlotSquared/CoreProtect exist on test classpath:
        // every single hook fails in isolation without aborting startup.
        assertTrue(manager.activeIntegrations().isEmpty());
        assertFalse(logs.isEmpty());

        manager.onDisable();
    }

    @Test
    void routesPluginDisableAndReloadAcrossAllHooks() {
        Plugin plugin = mock(Plugin.class);
        PluginManager pm = mock(PluginManager.class);
        List<String> logs = new ArrayList<String>();
        MessageService messages = createMessages(logs);
        MetroRegistry registry = new MetroRegistry();
        SelectionContext ctx = SelectionContext.of(
                SemanticVersion.of(1, 20, 4), Collections.<String, String>emptyMap());

        ProtectionService protectionService = new ProtectionService(plugin, pm, messages);
        PlaceholderHook papi = new PlaceholderHook(plugin, pm, registry.asyncSnapshot(), messages);
        CoreProtectHook cp = new CoreProtectHook(pm, messages);
        WorldEditHook we = new WorldEditHook(plugin, pm, registry.asyncSnapshot(), messages, Runnable::run, null);
        IntegrationManager manager = new IntegrationManager(plugin, pm, protectionService, papi, cp, we);

        manager.onEnable(IntegrationConfig.defaults(), registry.asyncSnapshot(), messages, ctx, null);

        // Enable generic event probe on reload and verify activeIntegrations reflects it
        IntegrationConfig withProbe = new IntegrationConfig(
                true, false, true, true,
                IntegrationConfig.DEFAULT_RESIDENCE_USE_FLAG,
                IntegrationConfig.DEFAULT_RESIDENCE_BUILD_FLAG,
                true, true, true, true, true, true, true, true,
                IntegrationConfig.DEFAULT_COREPROTECT_ACTOR,
                true, true);
        manager.reload(withProbe);
        assertEquals(Collections.singletonList("GenericEventProbe"), manager.activeIntegrations());
        assertTrue(manager.worldEditHook().isProtectMode());

        // Safe disable routing
        manager.onPluginDisable("WorldEdit");
        manager.onPluginDisable("CoreProtect");
        manager.onPluginDisable("PlaceholderAPI");
        manager.onDisable();
        assertTrue(manager.activeIntegrations().isEmpty());
    }
}
