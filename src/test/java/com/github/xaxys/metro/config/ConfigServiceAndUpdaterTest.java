package com.github.xaxys.metro.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.github.xaxys.metro.i18n.CatalogLoader;
import com.github.xaxys.metro.i18n.LocaleCatalog;
import com.github.xaxys.metro.i18n.LocaleResolver;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;

class ConfigServiceAndUpdaterTest {

    @Test
    void yamlConfigUpdaterPreservesCommentsInlineCommentsAndInsertsMissingKeysCleanly() throws Exception {
        String legacyConfig = ""
                + "# Admin header comment\n"
                + "debug: false # inline note\n"
                + "\n"
                + "# Fare section\n"
                + "fare:\n"
                + "  enabled: false\n"
                + "  mode: fixed\n"
                + "  use-vault: true\n"
                + "  item:\n"
                + "    material: EMERALD\n"
                + "    amount: 1\n"
                + "\n"
                + "# Next section banner\n"
                + "creation: {}\n";

        Map<String, String> updates = new LinkedHashMap<String, String>();
        updates.put("debug", "true");
        updates.put("fare.enabled", "true");
        updates.put("fare.mode", "per-station");
        updates.put("fare.use-item", "true");
        updates.put("creation.use-item", "true");

        String result = YamlConfigUpdater.updateText(legacyConfig, updates);

        assertTrue(result.contains("# Admin header comment"), "Top comment must be preserved");
        assertTrue(result.contains("debug: true # inline note"), "Inline comment must be preserved");
        assertTrue(result.contains("# Fare section"), "Section comment must be preserved");
        assertTrue(result.contains("# Next section banner"), "Next section banner must be preserved");
        assertTrue(result.contains("  use-item: true"), "Missing key must be inserted inside parent section");
        assertTrue(result.indexOf("  use-item: true") < result.indexOf("# Next section banner"),
                "Inserted fare.use-item must stay before next section banner");
        assertFalse(result.contains("creation: {}"), "Inline empty map must expand cleanly when child inserted");

        org.bukkit.configuration.file.YamlConfiguration parsed = new org.bukkit.configuration.file.YamlConfiguration();
        parsed.loadFromString(result);
        MetroConfig cfg = MetroConfig.fromSection(parsed).config();
        assertTrue(cfg.debug());
        assertTrue(cfg.fare().enabled());
        assertEquals(FareConfig.FareMode.PER_STATION, cfg.fare().mode());
        assertTrue(cfg.fare().useVault());
        assertTrue(cfg.fare().useItem());
        assertTrue(cfg.creation().useItem());
    }

    @Test
    void configServiceValidatesPersistsAppliesLiveAndLogsAudit(@TempDir Path tempDir) throws Exception {
        File dataFolder = tempDir.toFile();
        MetroConfig.LoadResult loaded = MetroConfig.load(
                dataFolder, path -> ConfigServiceAndUpdaterTest.class.getClassLoader().getResourceAsStream(path));
        AtomicReference<MetroConfig> activeConfig = new AtomicReference<MetroConfig>(loaded.config());
        AtomicInteger applyCount = new AtomicInteger(0);
        List<String> logs = new ArrayList<String>();
        MessageService messages = createMessages(logs);

        ConfigService service = new ConfigService(
                activeConfig::get,
                next -> {
                    activeConfig.set(next);
                    applyCount.incrementAndGet();
                },
                dataFolder,
                path -> ConfigServiceAndUpdaterTest.class.getClassLoader().getResourceAsStream(path),
                messages);

        CommandSender admin = mock(CommandSender.class);
        when(admin.getName()).thenReturn("Admin");

        // Batch update fare + payment switches -> persists to config.yml and applies immediately
        Map<String, String> batch = new LinkedHashMap<String, String>();
        batch.put("fare.enabled", "true");
        batch.put("fare.mode", "per-station");
        batch.put("fare.use-vault", "false");
        batch.put("fare.use-item", "true");
        batch.put("fare.default-price", "2.5");
        batch.put("fare.item.material", "gold_ingot");
        batch.put("fare.item.amount", "3");

        ConfigService.UpdateResult res = service.applyBatch(admin, batch);
        assertTrue(res.success());
        assertFalse(res.noChanges());
        assertEquals(7, res.changedEntries().size());
        assertEquals("GOLD_INGOT", res.changedEntries().get("fare.item.material"));
        assertEquals(1, applyCount.get());
        assertEquals(FareConfig.FareMode.PER_STATION, activeConfig.get().fare().mode());
        assertFalse(activeConfig.get().fare().useVault());
        assertTrue(activeConfig.get().fare().useItem());
        assertEquals(2.5, activeConfig.get().fare().defaultPrice(), 1e-9);
        assertEquals("GOLD_INGOT", activeConfig.get().fare().itemMaterial());
        assertEquals(3, activeConfig.get().fare().itemAmount());

        // Reloading config.yml from disk matches 100% AND preserves original comments
        String onDisk = new String(Files.readAllBytes(tempDir.resolve("config.yml")), StandardCharsets.UTF_8);
        assertTrue(onDisk.contains("# Metro v2.0 Configuration"));
        MetroConfig.LoadResult reloaded = MetroConfig.load(
                dataFolder, path -> ConfigServiceAndUpdaterTest.class.getClassLoader().getResourceAsStream(path));
        assertTrue(reloaded.warnings().isEmpty());
        assertEquals(FareConfig.FareMode.PER_STATION, reloaded.config().fare().mode());
        assertFalse(reloaded.config().fare().useVault());
        assertTrue(reloaded.config().fare().useItem());
        assertEquals("GOLD_INGOT", reloaded.config().fare().itemMaterial());
        assertEquals(3, reloaded.config().fare().itemAmount());
        assertTrue(logs.stream().anyMatch(m -> m.contains("[Admin]") && m.contains("fare.mode=per-station")));

        // Re-applying identical values reports unchanged without touching disk or applier
        ConfigService.UpdateResult noop = service.setSingle(admin, "fare.mode", "per-station");
        assertTrue(noop.success());
        assertTrue(noop.noChanges());
        assertEquals(1, applyCount.get());

        // Validation failures leave memory untouched
        ConfigService.UpdateResult badMat = service.setSingle(admin, "fare.item.material", "AIR");
        assertFalse(badMat.success());
        assertEquals("command.config.invalid-material", badMat.error().key());

        ConfigService.UpdateResult badEnum = service.setSingle(admin, "fare.mode", "distance");
        assertFalse(badEnum.success());
        assertEquals("command.config.invalid-enum", badEnum.error().key());

        Map<String, String> badBounds = new LinkedHashMap<String, String>();
        badBounds.put("fare.min-price", "10.0");
        badBounds.put("fare.max-price", "5.0");
        ConfigService.UpdateResult badRange = service.applyBatch(admin, badBounds);
        assertFalse(badRange.success());
        assertEquals("command.config.max-below-min", badRange.error().key());
        assertEquals(0.0, activeConfig.get().fare().minPrice(), 1e-9);

        // Lowering cart.max-speed below cart.default-speed (0.4 -> max 0.3) auto-clamps default-speed!
        ConfigService.UpdateResult clamped = service.setSingle(admin, "cart.max-speed", "0.3");
        assertTrue(clamped.success());
        assertEquals("0.3", clamped.changedEntries().get("cart.max-speed"));
        assertEquals("0.3", clamped.changedEntries().get("cart.default-speed"));
        assertEquals(0.3, activeConfig.get().cart().maxSpeed(), 1e-9);
        assertEquals(0.3, activeConfig.get().cart().defaultSpeed(), 1e-9);
    }

    private static MessageService createMessages(List<String> sink) {
        CatalogLoader loader = new CatalogLoader(
                new File("unused"), path -> ConfigServiceAndUpdaterTest.class.getClassLoader().getResourceAsStream(path));
        LocaleCatalog catalog = LocaleCatalog.of(loader.loadJarDefaults(new ArrayList<LocalizedMessage>()));
        Logger logger = Logger.getLogger("config-service-test-" + UUID.randomUUID());
        logger.setUseParentHandlers(false);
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
        return new MessageService(catalog, "en_us", new LocaleResolver(), logger);
    }
}
