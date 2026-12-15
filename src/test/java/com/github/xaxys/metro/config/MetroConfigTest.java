package com.github.xaxys.metro.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.logging.Logger;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.github.xaxys.metro.i18n.CatalogLoader;
import com.github.xaxys.metro.i18n.LocaleCatalog;
import com.github.xaxys.metro.i18n.LocaleResolver;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;

class MetroConfigTest {

    @Test
    void shippedConfigCopiesOnceLoadsCleanlyAndNeverOverwritesAdminEdits(@TempDir Path tempDir) throws Exception {
        File dataFolder = tempDir.toFile();
        MetroConfig.LoadResult first = MetroConfig.load(
                dataFolder, path -> MetroConfigTest.class.getClassLoader().getResourceAsStream(path));

        assertEquals(Collections.emptyList(), first.warnings(), "Shipped config.yml must load with zero warnings");
        File configFile = new File(dataFolder, "config.yml");
        assertTrue(configFile.isFile());

        MetroConfig cfg = first.config();
        assertFalse(cfg.debug());
        assertEquals("en_us", cfg.locale().defaultLocale());
        assertTrue(cfg.locale().useClientLocale());
        assertTrue(cfg.gui().enabled());
        assertEquals(GuiConfig.Mode.AUTO, cfg.gui().mode());
        assertEquals(StorageConfig.Backend.SQLITE, cfg.storage().backend());
        assertEquals("metro.db", cfg.storage().sqliteFile());
        assertEquals(StorageConfig.SqliteSyncMode.NORMAL, cfg.storage().sqliteSynchronous());
        assertEquals(5000, cfg.storage().sqliteBusyTimeoutMs());
        assertEquals("metro.wal", cfg.storage().bitcaskFile());
        assertEquals(StorageConfig.BitcaskCodec.BUILTIN, cfg.storage().bitcaskCodec());
        assertEquals(262144L, cfg.storage().bitcaskCompactMinBytes());
        assertEquals(0.5, cfg.storage().bitcaskCompactDeadRatio(), 1e-9);
        assertEquals(0.4, cfg.cart().defaultSpeed(), 1e-9);
        assertEquals(2.0, cfg.cart().maxSpeed(), 1e-9);
        assertEquals(0.6, cfg.cart().ascendingMaxSpeed(), 1e-9);
        assertEquals(1.2, cfg.cart().descendingMaxSpeed(), 1e-9);
        assertEquals(12, cfg.cart().adjustLength());
        assertEquals(3, cfg.cart().bufferLength());
        assertEquals(15, cfg.cart().idleTimeoutSeconds());
        assertEquals(40, cfg.cart().stallTimeoutTicks());
        assertFalse(cfg.cart().autoBoard());
        assertEquals(CartConfig.AnnounceMode.ACTIONBAR, cfg.cart().announceMode());
        assertTrue(cfg.sign().allowHangingSigns());
        assertTrue(cfg.sign().waxSigns());
        assertTrue(cfg.disabledWorlds().isEmpty());
        assertTrue(cfg.migration().enabled());
        assertFalse(cfg.migration().adoptLegacyRouters());
        assertTrue(cfg.integration().placeholderApiEnabled());
        assertFalse(cfg.integration().checkDestinationMove());
        assertFalse(cfg.integration().genericEventProbe());
        assertTrue(cfg.integration().residenceEnabled());
        assertEquals("metro-use", cfg.integration().residenceUseFlag());
        assertEquals("metro-build", cfg.integration().residenceBuildFlag());
        assertEquals("metro-admin", cfg.integration().residenceAdminFlag());
        assertEquals("metro-admin", cfg.integration().residence().adminFlag());
        assertTrue(cfg.integration().residence().delegateLineManagement());
        assertTrue(cfg.integration().residenceFallbackNativeFlags());
        assertTrue(cfg.integration().residenceAllowResadminBypass());
        assertTrue(cfg.integration().worldGuardEnabled());
        assertTrue(cfg.integration().coreProtectEnabled());
        assertEquals("#metro", cfg.integration().coreProtectActorName());
        assertTrue(cfg.integration().worldEditEnabled());
        assertFalse(cfg.integration().worldEditProtect());
        assertFalse(cfg.fare().enabled());
        assertEquals(FareConfig.FareMode.FIXED, cfg.fare().mode());
        assertEquals(0.0, cfg.fare().defaultPrice(), 1e-9);
        assertTrue(cfg.fare().useVault());
        assertFalse(cfg.fare().useItem());
        assertEquals(FareConfig.RevenueMode.SERVER, cfg.fare().revenueMode());
        assertFalse(cfg.fare().allowOwnerPricing());
        assertEquals(0.0, cfg.fare().minPrice(), 1e-9);
        assertEquals(0.0, cfg.fare().maxPrice(), 1e-9);
        assertEquals("EMERALD", cfg.fare().itemMaterial());
        assertEquals(1, cfg.fare().itemAmount());
        assertFalse(cfg.creation().enabled());
        assertTrue(cfg.creation().useVault());
        assertFalse(cfg.creation().useItem());
        assertEquals(0.0, cfg.creation().lineCost(), 1e-9);
        assertEquals(0.0, cfg.creation().stationCost(), 1e-9);
        assertEquals(0.0, cfg.creation().routerCost(), 1e-9);
        assertEquals("EMERALD", cfg.creation().itemMaterial());
        assertEquals(0, cfg.creation().lineItemAmount());
        assertEquals(0, cfg.creation().stationItemAmount());
        assertEquals(0, cfg.creation().routerItemAmount());
        assertEquals(0, cfg.creation().maxLinesPerPlayer());
        assertEquals(0, cfg.creation().maxStationsPerLine());
        assertFalse(cfg.psd().enabled());
        assertEquals(8, cfg.psd().gateSearchRadius());
        assertEquals(24, cfg.psd().maxDoorBlocks());
        assertEquals(15, cfg.psd().openTimeoutSeconds());
        assertEquals(5, cfg.psd().manualDoorCloseSeconds());

        // Admin edits config.yml with a minimal file and custom comments.
        String adminYaml = "# Admin custom config\nlocale:\n  default: zh_CN\ndisabled-worlds:\n  - World_Nether\n";
        Files.write(configFile.toPath(), adminYaml.getBytes(StandardCharsets.UTF_8));

        MetroConfig.LoadResult second = MetroConfig.load(
                dataFolder, path -> MetroConfigTest.class.getClassLoader().getResourceAsStream(path));
        assertEquals(Collections.emptyList(), second.warnings());
        assertEquals("zh_cn", second.config().locale().defaultLocale());
        assertTrue(second.config().isWorldDisabled("world_nether"));
        assertTrue(second.config().isWorldDisabled("WORLD_NETHER"));
        assertFalse(second.config().isWorldDisabled("world"));

        // Verify the file on disk was NOT overwritten.
        String onDisk = new String(Files.readAllBytes(configFile.toPath()), StandardCharsets.UTF_8);
        assertEquals(adminYaml, onDisk);
    }

    @Test
    void invalidValuesFallBackToDefaultsWithOneWarningEachViaMessageService() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(
                "debug: maybe\n"
                        + "locale:\n"
                        + "  default: 'bad!!locale'\n"
                        + "gui:\n"
                        + "  enabled: not-bool\n"
                        + "  mode: hologram\n"
                        + "storage:\n"
                        + "  backend: mapdb\n"
                        + "  sqlite:\n"
                        + "    busy-timeout-ms: -10\n"
                        + "  bitcask:\n"
                        + "    compact-dead-ratio: 1.5\n"
                        + "cart:\n"
                        + "  max-speed: 0.3\n"
                        + "  default-speed: 0.8\n"
                        + "  idle-timeout-seconds: 0\n"
                        + "  announce-mode: fireworks\n"
                        + "disabled-worlds: not-a-list\n"
                        + "fare:\n"
                        + "  mode: distance\n"
                        + "  default-price: -5.0\n"
                        + "  line-prices:\n"
                        + "    GoodLine: 2.5\n"
                        + "    BadLine: -1.0\n"
                        + "psd:\n"
                        + "  max-door-blocks: 999\n"
                        + "  manual-door-close-seconds: 0\n");

        List<String> logged = new ArrayList<String>();
        Logger logger = capturingLogger("metro-config-warn-test", logged);
        CatalogLoader catalogLoader = new CatalogLoader(
                new File("unused"), path -> MetroConfigTest.class.getClassLoader().getResourceAsStream(path));
        LocaleCatalog catalog = LocaleCatalog.of(catalogLoader.loadJarDefaults(new ArrayList<LocalizedMessage>()));
        MessageService messages = new MessageService(catalog, "en_us", new LocaleResolver(), logger);

        MetroConfig cfg = MetroConfig.fromSection(yaml, messages);

        assertFalse(cfg.debug());
        assertEquals("en_us", cfg.locale().defaultLocale());
        assertTrue(cfg.gui().enabled());
        assertEquals(GuiConfig.Mode.AUTO, cfg.gui().mode());
        assertEquals(StorageConfig.Backend.SQLITE, cfg.storage().backend());
        assertEquals(5000, cfg.storage().sqliteBusyTimeoutMs());
        assertEquals(0.5, cfg.storage().bitcaskCompactDeadRatio(), 1e-9);
        assertEquals(0.3, cfg.cart().maxSpeed(), 1e-9);
        assertEquals(0.3, cfg.cart().defaultSpeed(), 1e-9);
        assertEquals(15, cfg.cart().idleTimeoutSeconds());
        assertEquals(CartConfig.AnnounceMode.ACTIONBAR, cfg.cart().announceMode());
        assertTrue(cfg.disabledWorlds().isEmpty());
        assertEquals(FareConfig.FareMode.FIXED, cfg.fare().mode());
        assertEquals(0.0, cfg.fare().defaultPrice(), 1e-9);
        assertEquals(2.5, cfg.fare().priceForLine("GoodLine"), 1e-9);
        assertEquals(0.0, cfg.fare().priceForLine("BadLine"), 1e-9);
        assertEquals(24, cfg.psd().maxDoorBlocks());
        assertEquals(5, cfg.psd().manualDoorCloseSeconds());

        // Exactly 16 invalid entries -> 16 warnings via MessageService.
        assertEquals(16, logged.size(), "Expected exactly one warning per invalid config value: " + logged);
        for (String line : logged) {
            assertTrue(line.startsWith("WARNING:Invalid config value at "), "Unexpected warning: " + line);
        }
    }

    @Test
    void parsesValidGuiModesAndDisabledFlagWithoutWarnings() throws Exception {
        YamlConfiguration chestYaml = new YamlConfiguration();
        chestYaml.loadFromString("gui:\n  enabled: false\n  mode: chest\n");
        MetroConfig.LoadResult chestRes = MetroConfig.fromSection(chestYaml);
        assertEquals(Collections.emptyList(), chestRes.warnings());
        assertFalse(chestRes.config().gui().enabled());
        assertEquals(GuiConfig.Mode.CHEST, chestRes.config().gui().mode());

        YamlConfiguration dialogYaml = new YamlConfiguration();
        dialogYaml.loadFromString("gui:\n  enabled: true\n  mode: DIALOG\npsd:\n  manual-door-close-seconds: 12\n");
        MetroConfig.LoadResult dialogRes = MetroConfig.fromSection(dialogYaml);
        assertEquals(Collections.emptyList(), dialogRes.warnings());
        assertTrue(dialogRes.config().gui().enabled());
        assertEquals(GuiConfig.Mode.DIALOG, dialogRes.config().gui().mode());
        assertEquals(12, dialogRes.config().psd().manualDoorCloseSeconds());
    }

    @Test
    void invalidLinePriceReportsCustomDefaultPriceAsFallback() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(
                "fare:\n"
                        + "  default-price: 3.5\n"
                        + "  line-prices:\n"
                        + "    BadLine: -2.0\n");

        MetroConfig.LoadResult result = MetroConfig.fromSection(yaml);
        assertEquals(3.5, result.config().fare().priceForLine("BadLine"), 1e-9);
        assertEquals(1, result.warnings().size());
        LocalizedMessage warning = result.warnings().get(0);
        assertEquals("log.config.invalid-value", warning.key());
        assertEquals("fare.line-prices.BadLine", warning.args()[0]);
        assertEquals("3.5", warning.args()[2]);
    }

    @Test
    void corruptConfigYamlFallsBackToDefaultsWithOneWarning(@TempDir Path tempDir) throws Exception {
        File configFile = tempDir.resolve("config.yml").toFile();
        Files.write(configFile.toPath(), "cart: [broken\n".getBytes(StandardCharsets.UTF_8));

        MetroConfig.LoadResult result = MetroConfig.load(
                tempDir.toFile(), path -> MetroConfigTest.class.getClassLoader().getResourceAsStream(path));

        assertEquals(1, result.warnings().size());
        assertEquals("log.config.file-invalid", result.warnings().get(0).key());
        assertEquals(StorageConfig.Backend.SQLITE, result.config().storage().backend());
    }

    @Test
    void collectionsInSnapshotAreImmutable() {
        MetroConfig cfg = MetroConfig.defaults();
        assertThrows(UnsupportedOperationException.class, () -> cfg.disabledWorlds().add("x"));
        assertThrows(UnsupportedOperationException.class, () -> cfg.fare().linePrices().put("L1", 1.0));
        assertThrows(UnsupportedOperationException.class, () -> cfg.psd().doorMaterials().add("STONE"));
    }

    @Test
    void franchiseCreationFareAndResidenceConfigParseAndValidateBounds() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(
                "integration:\n"
                        + "  residence:\n"
                        + "    flags:\n"
                        + "      admin: custom-metro-admin\n"
                        + "    delegate-line-management: false\n"
                        + "fare:\n"
                        + "  enabled: true\n"
                        + "  use-vault: false\n"
                        + "  use-item: true\n"
                        + "  revenue-mode: creator\n"
                        + "  allow-owner-pricing: true\n"
                        + "  min-price: 2.5\n"
                        + "  max-price: 25.0\n"
                        + "creation:\n"
                        + "  enabled: true\n"
                        + "  use-vault: false\n"
                        + "  use-item: true\n"
                        + "  cost:\n"
                        + "    line: 100.0\n"
                        + "    station: 20.0\n"
                        + "    router: 5.0\n"
                        + "  item:\n"
                        + "    material: diamond\n"
                        + "    line-amount: 4\n"
                        + "    station-amount: 2\n"
                        + "    router-amount: 1\n"
                        + "  limits:\n"
                        + "    max-lines-per-player: 3\n"
                        + "    max-stations-per-line: 12\n");

        MetroConfig.LoadResult ok = MetroConfig.fromSection(yaml);
        assertEquals(Collections.emptyList(), ok.warnings());
        MetroConfig cfg = ok.config();
        assertEquals("custom-metro-admin", cfg.integration().residence().adminFlag());
        assertFalse(cfg.integration().residence().delegateLineManagement());
        assertEquals(FareConfig.RevenueMode.CREATOR, cfg.fare().revenueMode());
        assertFalse(cfg.fare().useVault());
        assertTrue(cfg.fare().useItem());
        assertTrue(cfg.fare().allowOwnerPricing());
        assertEquals(2.5, cfg.fare().minPrice(), 1e-9);
        assertEquals(25.0, cfg.fare().maxPrice(), 1e-9);
        assertTrue(cfg.creation().enabled());
        assertFalse(cfg.creation().useVault());
        assertTrue(cfg.creation().useItem());
        assertEquals(100.0, cfg.creation().lineCost(), 1e-9);
        assertEquals(20.0, cfg.creation().stationCost(), 1e-9);
        assertEquals(5.0, cfg.creation().routerCost(), 1e-9);
        assertEquals("DIAMOND", cfg.creation().itemMaterial());
        assertEquals(4, cfg.creation().lineItemAmount());
        assertEquals(2, cfg.creation().stationItemAmount());
        assertEquals(1, cfg.creation().routerItemAmount());
        assertEquals(3, cfg.creation().maxLinesPerPlayer());
        assertEquals(12, cfg.creation().maxStationsPerLine());

        // max-price below min-price warns once and falls back to 0.0 (unlimited)
        YamlConfiguration badBounds = new YamlConfiguration();
        badBounds.loadFromString(
                "fare:\n"
                        + "  revenue-mode: invalid\n"
                        + "  min-price: 10.0\n"
                        + "  max-price: 5.0\n"
                        + "creation:\n"
                        + "  cost:\n"
                        + "    line: -1.0\n"
                        + "  limits:\n"
                        + "    max-lines-per-player: -3\n");
        MetroConfig.LoadResult bad = MetroConfig.fromSection(badBounds);
        assertEquals(4, bad.warnings().size());
        assertEquals(FareConfig.RevenueMode.SERVER, bad.config().fare().revenueMode());
        assertEquals(0.0, bad.config().fare().maxPrice(), 1e-9);
        assertEquals(0.0, bad.config().creation().lineCost(), 1e-9);
        assertEquals(0, bad.config().creation().maxLinesPerPlayer());
    }

    private static Logger capturingLogger(String name, List<String> sink) {
        Logger logger = Logger.getLogger(name);
        logger.setUseParentHandlers(false);
        for (java.util.logging.Handler h : logger.getHandlers()) {
            logger.removeHandler(h);
        }
        logger.addHandler(new java.util.logging.Handler() {
            @Override
            public void publish(java.util.logging.LogRecord record) {
                sink.add(record.getLevel().getName() + ":" + record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return logger;
    }
}
