package com.github.xaxys.metro.config;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import com.github.xaxys.metro.i18n.LocaleResolver;
import com.github.xaxys.metro.i18n.LocalizedMessage;

/**
 * Reads {@code config.yml} from disk (copying the jar default only when absent), validates every
 * key, and emits at most one {@link LocalizedMessage} warning per invalid entry.
 */
public final class ConfigLoader {

    public static final String CONFIG_FILE_NAME = "config.yml";
    private static final char UTF8_BOM = '\uFEFF';

    private final ConfigurationSection root;
    private final List<LocalizedMessage> warnings;

    private ConfigLoader(ConfigurationSection root, List<LocalizedMessage> warnings) {
        this.root = root;
        this.warnings = warnings;
    }

    public static MetroConfig.LoadResult load(File dataFolder, Function<String, InputStream> resources) {
        Objects.requireNonNull(dataFolder, "dataFolder");
        Objects.requireNonNull(resources, "resources");
        List<LocalizedMessage> warnings = new ArrayList<LocalizedMessage>();
        File file = new File(dataFolder, CONFIG_FILE_NAME);
        copyIfAbsent(dataFolder, file, resources, warnings);
        if (!file.isFile()) {
            return new MetroConfig.LoadResult(MetroConfig.defaults(), warnings);
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            String content = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            yaml.loadFromString(stripBom(content));
        } catch (IOException | InvalidConfigurationException ex) {
            warnings.add(LocalizedMessage.of("log.config.file-invalid", file.getName(), describe(ex)));
            return new MetroConfig.LoadResult(MetroConfig.defaults(), warnings);
        }
        return parse(yaml, warnings);
    }

    public static MetroConfig.LoadResult fromSection(ConfigurationSection section) {
        Objects.requireNonNull(section, "section");
        return parse(section, new ArrayList<LocalizedMessage>());
    }

    private static MetroConfig.LoadResult parse(ConfigurationSection section, List<LocalizedMessage> warnings) {
        ConfigLoader reader = new ConfigLoader(section, warnings);
        boolean debug = reader.readBoolean("debug", MetroConfig.DEFAULT_DEBUG);
        LocaleConfig locale = reader.readLocale();
        StorageConfig storage = reader.readStorage();
        CartConfig cart = reader.readCart();
        SignConfig sign = reader.readSign();
        Set<String> disabledWorlds = reader.readStringSet("disabled-worlds");
        MigrationConfig migration = reader.readMigration();
        IntegrationConfig integration = reader.readIntegration();
        FareConfig fare = reader.readFare();
        PsdConfig psd = reader.readPsd();
        CreationConfig creation = reader.readCreation();
        GuiConfig gui = reader.readGui();
        MetroConfig config = new MetroConfig(
                debug, locale, storage, cart, sign, disabledWorlds, migration, integration, fare, psd, creation, gui);
        return new MetroConfig.LoadResult(config, warnings);
    }

    private LocaleConfig readLocale() {
        String defaultLocale = readLocaleCode("locale.default", LocaleConfig.DEFAULT_LOCALE);
        boolean useClientLocale = readBoolean("locale.use-client-locale", LocaleConfig.DEFAULT_USE_CLIENT_LOCALE);
        return new LocaleConfig(defaultLocale, useClientLocale);
    }

    private StorageConfig readStorage() {
        StorageConfig.Backend backend = readEnum(
                "storage.backend", StorageConfig.Backend.class, StorageConfig.DEFAULT_BACKEND);
        String sqliteFile = readNonEmptyString("storage.sqlite.file", StorageConfig.DEFAULT_SQLITE_FILE);
        StorageConfig.SqliteSyncMode sqliteSync = readEnum(
                "storage.sqlite.synchronous",
                StorageConfig.SqliteSyncMode.class,
                StorageConfig.DEFAULT_SQLITE_SYNC);
        int busyTimeoutMs = readInt(
                "storage.sqlite.busy-timeout-ms", StorageConfig.DEFAULT_SQLITE_BUSY_TIMEOUT_MS, 0, 60000);
        String bitcaskFile = readNonEmptyString("storage.bitcask.file", StorageConfig.DEFAULT_BITCASK_FILE);
        StorageConfig.BitcaskCodec codec = readEnum(
                "storage.bitcask.codec",
                StorageConfig.BitcaskCodec.class,
                StorageConfig.DEFAULT_BITCASK_CODEC);
        long compactMinBytes = readLong(
                "storage.bitcask.compact-min-bytes",
                StorageConfig.DEFAULT_BITCASK_COMPACT_MIN_BYTES,
                1024L,
                1073741824L);
        double compactDeadRatio = readDouble(
                "storage.bitcask.compact-dead-ratio",
                StorageConfig.DEFAULT_BITCASK_COMPACT_DEAD_RATIO,
                0.05,
                0.95);
        return new StorageConfig(
                backend,
                sqliteFile,
                sqliteSync,
                busyTimeoutMs,
                bitcaskFile,
                codec,
                compactMinBytes,
                compactDeadRatio);
    }

    private CartConfig readCart() {
        double maxSpeed = readDouble(
                "cart.max-speed", CartConfig.DEFAULT_MAX_SPEED, CartConfig.MIN_SPEED, CartConfig.MAX_ALLOWED_SPEED);
        double fallbackDefaultSpeed = Math.min(CartConfig.DEFAULT_SPEED, maxSpeed);
        double defaultSpeed = readDouble(
                "cart.default-speed", fallbackDefaultSpeed, CartConfig.MIN_SPEED, maxSpeed);
        double ascendingMax = readDouble(
                "cart.ascending-max-speed",
                CartConfig.DEFAULT_ASCENDING_MAX_SPEED,
                CartConfig.MIN_SPEED,
                CartConfig.MAX_ALLOWED_SPEED);
        double descendingMax = readDouble(
                "cart.descending-max-speed",
                CartConfig.DEFAULT_DESCENDING_MAX_SPEED,
                CartConfig.MIN_SPEED,
                CartConfig.MAX_ALLOWED_SPEED);
        int adjustLength = readInt("cart.adjust-length", CartConfig.DEFAULT_ADJUST_LENGTH, 0, 64);
        int bufferLength = readInt("cart.buffer-length", CartConfig.DEFAULT_BUFFER_LENGTH, 0, 32);
        int idleTimeout = readInt("cart.idle-timeout-seconds", CartConfig.DEFAULT_IDLE_TIMEOUT_SECONDS, 1, 3600);
        int stallTicks = readInt("cart.stall-timeout-ticks", CartConfig.DEFAULT_STALL_TIMEOUT_TICKS, 10, 1200);
        boolean autoBoard = readBoolean("cart.auto-board", CartConfig.DEFAULT_AUTO_BOARD);
        CartConfig.AnnounceMode announceMode = readEnum(
                "cart.announce-mode", CartConfig.AnnounceMode.class, CartConfig.DEFAULT_ANNOUNCE_MODE);
        return new CartConfig(
                defaultSpeed,
                maxSpeed,
                ascendingMax,
                descendingMax,
                adjustLength,
                bufferLength,
                idleTimeout,
                stallTicks,
                autoBoard,
                announceMode);
    }

    private SignConfig readSign() {
        boolean allowHanging = readBoolean("sign.allow-hanging-signs", SignConfig.DEFAULT_ALLOW_HANGING_SIGNS);
        boolean waxSigns = readBoolean("sign.wax-signs", SignConfig.DEFAULT_WAX_SIGNS);
        return new SignConfig(allowHanging, waxSigns);
    }

    private MigrationConfig readMigration() {
        boolean enabled = readBoolean("migration.enabled", MigrationConfig.DEFAULT_ENABLED);
        boolean adoptRouters = readBoolean("migration.adopt-legacy-routers", MigrationConfig.DEFAULT_ADOPT_LEGACY_ROUTERS);
        return new MigrationConfig(enabled, adoptRouters);
    }

    private IntegrationConfig readIntegration() {
        boolean papi = readBoolean("integration.placeholderapi.enabled", IntegrationConfig.DEFAULT_ENABLED);
        boolean destMove = readBoolean(
                "integration.protection.check-destination-move",
                IntegrationConfig.DEFAULT_CHECK_DESTINATION_MOVE);
        boolean genericProbe = readBoolean(
                "integration.protection.generic-event-probe",
                IntegrationConfig.DEFAULT_GENERIC_EVENT_PROBE);
        boolean resEnabled = readBoolean("integration.residence.enabled", IntegrationConfig.DEFAULT_ENABLED);
        String resUse = readNonEmptyString(
                "integration.residence.flags.use", IntegrationConfig.DEFAULT_RESIDENCE_USE_FLAG);
        String resBuild = readNonEmptyString(
                "integration.residence.flags.build", IntegrationConfig.DEFAULT_RESIDENCE_BUILD_FLAG);
        String resAdminFlag = readNonEmptyString(
                "integration.residence.flags.admin", IntegrationConfig.DEFAULT_RESIDENCE_ADMIN_FLAG);
        boolean resFallback = readBoolean(
                "integration.residence.flags.fallback-native",
                IntegrationConfig.DEFAULT_RESIDENCE_FALLBACK_NATIVE);
        boolean resAdmin = readBoolean(
                "integration.residence.flags.resadmin-bypass",
                IntegrationConfig.DEFAULT_RESIDENCE_RESADMIN_BYPASS);
        boolean resDelegate = readBoolean(
                "integration.residence.delegate-line-management",
                IntegrationConfig.DEFAULT_RESIDENCE_DELEGATE_LINE_MANAGEMENT);
        boolean wg = readBoolean("integration.worldguard.enabled", IntegrationConfig.DEFAULT_ENABLED);
        boolean gp = readBoolean("integration.griefprevention.enabled", IntegrationConfig.DEFAULT_ENABLED);
        boolean towny = readBoolean("integration.towny.enabled", IntegrationConfig.DEFAULT_ENABLED);
        boolean lands = readBoolean("integration.lands.enabled", IntegrationConfig.DEFAULT_ENABLED);
        boolean plotSquared = readBoolean("integration.plotsquared.enabled", IntegrationConfig.DEFAULT_ENABLED);
        boolean coreProtect = readBoolean("integration.coreprotect.enabled", IntegrationConfig.DEFAULT_ENABLED);
        String cpActor = readNonEmptyString(
                "integration.coreprotect.actor-name", IntegrationConfig.DEFAULT_COREPROTECT_ACTOR);
        boolean we = readBoolean("integration.worldedit.enabled", IntegrationConfig.DEFAULT_ENABLED);
        boolean weProtect = readBoolean(
                "integration.worldedit.protect", IntegrationConfig.DEFAULT_WORLDEDIT_PROTECT);
        return new IntegrationConfig(
                papi,
                destMove,
                genericProbe,
                resEnabled,
                resUse,
                resBuild,
                resAdminFlag,
                resFallback,
                resAdmin,
                resDelegate,
                wg,
                gp,
                towny,
                lands,
                plotSquared,
                coreProtect,
                cpActor,
                we,
                weProtect);
    }

    private FareConfig readFare() {
        boolean enabled = readBoolean("fare.enabled", FareConfig.DEFAULT_ENABLED);
        FareConfig.FareMode mode = readEnum("fare.mode", FareConfig.FareMode.class, FareConfig.DEFAULT_MODE);
        double defaultPrice = readDouble("fare.default-price", FareConfig.DEFAULT_PRICE, 0.0, 1_000_000_000.0);
        Map<String, Double> linePrices = readLinePrices("fare.line-prices", defaultPrice);
        boolean useVault = readBoolean("fare.use-vault", FareConfig.DEFAULT_USE_VAULT);
        boolean useItem = readBoolean("fare.use-item", FareConfig.DEFAULT_USE_ITEM);
        String itemMaterial = readNonEmptyString("fare.item.material", FareConfig.DEFAULT_ITEM_MATERIAL)
                .toUpperCase(Locale.ROOT);
        int itemAmount = readInt("fare.item.amount", FareConfig.DEFAULT_ITEM_AMOUNT, 1, 2304);
        FareConfig.RevenueMode revenueMode = readEnum(
                "fare.revenue-mode", FareConfig.RevenueMode.class, FareConfig.DEFAULT_REVENUE_MODE);
        boolean allowOwnerPricing = readBoolean(
                "fare.allow-owner-pricing", FareConfig.DEFAULT_ALLOW_OWNER_PRICING);
        double minPrice = readDouble("fare.min-price", FareConfig.DEFAULT_MIN_PRICE, 0.0, 1_000_000_000.0);
        double maxPrice = readDouble("fare.max-price", FareConfig.DEFAULT_MAX_PRICE, 0.0, 1_000_000_000.0);
        if (maxPrice > 0.0 && maxPrice < minPrice) {
            warnInvalid("fare.max-price", Double.valueOf(maxPrice), Double.valueOf(FareConfig.DEFAULT_MAX_PRICE));
            maxPrice = FareConfig.DEFAULT_MAX_PRICE;
        }
        return new FareConfig(
                enabled,
                mode,
                defaultPrice,
                linePrices,
                useVault,
                useItem,
                itemMaterial,
                itemAmount,
                revenueMode,
                allowOwnerPricing,
                minPrice,
                maxPrice);
    }

    private CreationConfig readCreation() {
        boolean enabled = readBoolean("creation.enabled", CreationConfig.DEFAULT_ENABLED);
        boolean useVault = readBoolean("creation.use-vault", CreationConfig.DEFAULT_USE_VAULT);
        boolean useItem = readBoolean("creation.use-item", CreationConfig.DEFAULT_USE_ITEM);
        double lineCost = readDouble("creation.cost.line", CreationConfig.DEFAULT_LINE_COST, 0.0, 1_000_000_000.0);
        double stationCost = readDouble(
                "creation.cost.station", CreationConfig.DEFAULT_STATION_COST, 0.0, 1_000_000_000.0);
        double routerCost = readDouble(
                "creation.cost.router", CreationConfig.DEFAULT_ROUTER_COST, 0.0, 1_000_000_000.0);
        String itemMaterial = readNonEmptyString("creation.item.material", CreationConfig.DEFAULT_ITEM_MATERIAL)
                .toUpperCase(Locale.ROOT);
        int lineItemAmount = readInt(
                "creation.item.line-amount", CreationConfig.DEFAULT_LINE_ITEM_AMOUNT, 0, 2304);
        int stationItemAmount = readInt(
                "creation.item.station-amount", CreationConfig.DEFAULT_STATION_ITEM_AMOUNT, 0, 2304);
        int routerItemAmount = readInt(
                "creation.item.router-amount", CreationConfig.DEFAULT_ROUTER_ITEM_AMOUNT, 0, 2304);
        int maxLines = readInt(
                "creation.limits.max-lines-per-player", CreationConfig.DEFAULT_MAX_LINES_PER_PLAYER, 0, 100000);
        int maxStations = readInt(
                "creation.limits.max-stations-per-line", CreationConfig.DEFAULT_MAX_STATIONS_PER_LINE, 0, 100000);
        return new CreationConfig(
                enabled,
                useVault,
                useItem,
                lineCost,
                stationCost,
                routerCost,
                itemMaterial,
                lineItemAmount,
                stationItemAmount,
                routerItemAmount,
                maxLines,
                maxStations);
    }

    private PsdConfig readPsd() {
        boolean enabled = readBoolean("psd.enabled", PsdConfig.DEFAULT_ENABLED);
        int gateRadius = readInt("psd.gate-search-radius", PsdConfig.DEFAULT_GATE_SEARCH_RADIUS, 1, 32);
        int signalRadius = readInt("psd.signal-search-radius", PsdConfig.DEFAULT_SIGNAL_SEARCH_RADIUS, 1, 32);
        int maxBlocks = readInt("psd.max-door-blocks", PsdConfig.DEFAULT_MAX_DOOR_BLOCKS, 1, 128);
        int stepTicks = readInt("psd.open-step-ticks", PsdConfig.DEFAULT_OPEN_STEP_TICKS, 1, 20);
        int closeDelay = readInt("psd.close-delay-ticks", PsdConfig.DEFAULT_CLOSE_DELAY_TICKS, 0, 1200);
        int openTimeout = readInt("psd.open-timeout-seconds", PsdConfig.DEFAULT_OPEN_TIMEOUT_SECONDS, 1, 300);
        int manualDoorClose = readInt(
                "psd.manual-door-close-seconds", PsdConfig.DEFAULT_MANUAL_DOOR_CLOSE_SECONDS, 1, 300);
        List<String> doorMaterials = readUpperStringList("psd.door-materials", PsdConfig.DEFAULT_DOOR_MATERIALS);
        return new PsdConfig(
                enabled,
                gateRadius,
                signalRadius,
                maxBlocks,
                stepTicks,
                closeDelay,
                openTimeout,
                manualDoorClose,
                doorMaterials);
    }

    private GuiConfig readGui() {
        boolean enabled = readBoolean("gui.enabled", GuiConfig.DEFAULT_ENABLED);
        GuiConfig.Mode mode = readEnum("gui.mode", GuiConfig.Mode.class, GuiConfig.DEFAULT_MODE);
        return new GuiConfig(enabled, mode);
    }

    // ---- typed readers with validation ---------------------------------------------------------

    private boolean readBoolean(String path, boolean fallback) {
        if (!root.contains(path)) {
            return fallback;
        }
        Object raw = root.get(path);
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof Boolean) {
            return ((Boolean) raw).booleanValue();
        }
        warnInvalid(path, raw, fallback);
        return fallback;
    }

    private int readInt(String path, int fallback, int min, int max) {
        if (!root.contains(path)) {
            return fallback;
        }
        Object raw = root.get(path);
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof Integer || raw instanceof Long || raw instanceof Short || raw instanceof Byte) {
            long value = ((Number) raw).longValue();
            if (value >= min && value <= max) {
                return (int) value;
            }
        }
        warnInvalid(path, raw, fallback);
        return fallback;
    }

    private long readLong(String path, long fallback, long min, long max) {
        if (!root.contains(path)) {
            return fallback;
        }
        Object raw = root.get(path);
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof Integer || raw instanceof Long || raw instanceof Short || raw instanceof Byte) {
            long value = ((Number) raw).longValue();
            if (value >= min && value <= max) {
                return value;
            }
        }
        warnInvalid(path, raw, fallback);
        return fallback;
    }

    private double readDouble(String path, double fallback, double min, double max) {
        if (!root.contains(path)) {
            return fallback;
        }
        Object raw = root.get(path);
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof Number) {
            double value = ((Number) raw).doubleValue();
            if (Double.isFinite(value) && value >= min && value <= max) {
                return value;
            }
        }
        warnInvalid(path, raw, fallback);
        return fallback;
    }

    private String readNonEmptyString(String path, String fallback) {
        if (!root.contains(path)) {
            return fallback;
        }
        Object raw = root.get(path);
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof String) {
            String trimmed = ((String) raw).trim();
            if (!trimmed.isEmpty()) {
                return trimmed;
            }
        }
        warnInvalid(path, raw, fallback);
        return fallback;
    }

    private String readLocaleCode(String path, String fallback) {
        if (!root.contains(path)) {
            return fallback;
        }
        Object raw = root.get(path);
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof String) {
            String normalized = LocaleResolver.normalize((String) raw);
            if (normalized != null) {
                return normalized;
            }
        }
        warnInvalid(path, raw, fallback);
        return fallback;
    }

    private <E extends Enum<E>> E readEnum(String path, Class<E> enumType, E fallback) {
        if (!root.contains(path)) {
            return fallback;
        }
        Object raw = root.get(path);
        if (raw == null) {
            return fallback;
        }
        if (raw instanceof String) {
            String token = ((String) raw).trim().replace('-', '_').toUpperCase(Locale.ROOT);
            for (E constant : enumType.getEnumConstants()) {
                if (constant.name().equals(token)) {
                    return constant;
                }
            }
        }
        warnInvalid(path, raw, fallback.name().toLowerCase(Locale.ROOT));
        return fallback;
    }

    private Set<String> readStringSet(String path) {
        Set<String> result = new LinkedHashSet<String>();
        if (!root.contains(path)) {
            return result;
        }
        Object raw = root.get(path);
        if (raw == null) {
            return result;
        }
        if (!(raw instanceof List)) {
            warnInvalid(path, raw, "[]");
            return result;
        }
        for (Object item : (List<?>) raw) {
            if (item != null) {
                String trimmed = String.valueOf(item).trim();
                if (!trimmed.isEmpty()) {
                    result.add(trimmed);
                }
            }
        }
        return result;
    }

    private List<String> readUpperStringList(String path, List<String> fallback) {
        if (!root.contains(path)) {
            return fallback;
        }
        Object raw = root.get(path);
        if (raw == null) {
            return fallback;
        }
        if (!(raw instanceof List)) {
            warnInvalid(path, raw, fallback.toString());
            return fallback;
        }
        List<String> result = new ArrayList<String>();
        for (Object item : (List<?>) raw) {
            if (item != null) {
                String trimmed = String.valueOf(item).trim().toUpperCase(Locale.ROOT);
                if (!trimmed.isEmpty()) {
                    result.add(trimmed);
                }
            }
        }
        return result;
    }

    private Map<String, Double> readLinePrices(String path, double defaultPrice) {
        Map<String, Double> prices = new LinkedHashMap<String, Double>();
        if (!root.contains(path)) {
            return prices;
        }
        Object raw = root.get(path);
        if (raw == null) {
            return prices;
        }
        if (!(raw instanceof ConfigurationSection)) {
            warnInvalid(path, raw, "{}");
            return prices;
        }
        ConfigurationSection section = (ConfigurationSection) raw;
        for (String lineName : section.getKeys(false)) {
            Object val = section.get(lineName);
            if (val instanceof Number) {
                double price = ((Number) val).doubleValue();
                if (Double.isFinite(price) && price >= 0.0 && price <= 1_000_000_000.0) {
                    prices.put(lineName, price);
                    continue;
                }
            }
            warnInvalid(path + "." + lineName, val, String.valueOf(defaultPrice));
        }
        return prices;
    }

    private void warnInvalid(String path, Object raw, Object fallback) {
        warnings.add(LocalizedMessage.of("log.config.invalid-value", path, String.valueOf(raw), String.valueOf(fallback)));
    }

    private static void copyIfAbsent(
            File dataFolder,
            File target,
            Function<String, InputStream> resources,
            List<LocalizedMessage> warnings) {
        if (target.exists()) {
            return;
        }
        if (!dataFolder.isDirectory() && !dataFolder.mkdirs()) {
            warnings.add(LocalizedMessage.of("log.config.copy-failed", dataFolder.getPath(), "mkdirs"));
            return;
        }
        try (InputStream in = resources.apply(CONFIG_FILE_NAME)) {
            if (in == null) {
                warnings.add(LocalizedMessage.of("log.config.copy-failed", target.getPath(), "missing-resource"));
                return;
            }
            Files.copy(in, target.toPath());
        } catch (IOException ex) {
            warnings.add(LocalizedMessage.of("log.config.copy-failed", target.getPath(), describe(ex)));
        }
    }

    private static String stripBom(String text) {
        if (text != null && !text.isEmpty() && text.charAt(0) == UTF8_BOM) {
            return text.substring(1);
        }
        return text;
    }

    private static String describe(Exception ex) {
        String message = ex.getMessage();
        if (message == null) {
            return ex.getClass().getSimpleName();
        }
        int newline = message.indexOf('\n');
        return newline < 0 ? message : message.substring(0, newline);
    }
}
