package com.github.xaxys.metro.config;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;

import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.service.OperationReport;

/**
 * Runtime-safe live configuration service backing {@code /metro config} and the in-game Settings
 * panel.
 *
 * <p>Validates single or batched changes atomically against the current {@link MetroConfig}
 * snapshot, persists changes to {@code config.yml} via {@link YamlConfigUpdater} (preserving all
 * comments and formatting), applies the new immutable snapshot in-memory (triggering live reload
 * listeners such as Vault re-probing and {@code [Metro:gate]} sign refreshes), and writes a
 * mutation audit log entry.</p>
 */
public final class ConfigService {

    /** Top-level grouping for {@code /metro config list [category]} and GUI tabs. */
    public enum Category {
        FARE("fare"),
        CART("cart"),
        PSD("psd"),
        CREATION("creation"),
        GENERAL("general");

        private final String key;

        Category(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }

        public static Category parse(String raw) {
            if (raw == null) {
                return null;
            }
            String token = raw.trim().toLowerCase(Locale.ROOT);
            for (Category c : values()) {
                if (c.key.equals(token)) {
                    return c;
                }
            }
            return null;
        }
    }

    /** Value kind for validation and tab-completion hints. */
    public enum ValueType {
        BOOLEAN,
        ENUM,
        INT,
        DOUBLE,
        MATERIAL
    }

    /** Metadata describing a single runtime-editable config key. */
    public static final class SettingDef {
        private final String key;
        private final Category category;
        private final ValueType type;
        private final List<String> allowedValues;
        private final double minValue;
        private final double maxValue;

        private SettingDef(
                String key,
                Category category,
                ValueType type,
                List<String> allowedValues,
                double minValue,
                double maxValue) {
            this.key = key;
            this.category = category;
            this.type = type;
            this.allowedValues = allowedValues == null
                    ? Collections.<String>emptyList()
                    : Collections.unmodifiableList(new ArrayList<String>(allowedValues));
            this.minValue = minValue;
            this.maxValue = maxValue;
        }

        public String key() {
            return key;
        }

        public Category category() {
            return category;
        }

        public ValueType type() {
            return type;
        }

        public List<String> allowedValues() {
            return allowedValues;
        }

        public double minValue() {
            return minValue;
        }

        public double maxValue() {
            return maxValue;
        }
    }

    /** Immutable outcome of {@link #setSingle} or {@link #applyBatch}. */
    public static final class UpdateResult {
        private final boolean success;
        private final boolean noChanges;
        private final Map<String, String> changedEntries;
        private final LocalizedMessage error;

        private UpdateResult(
                boolean success,
                boolean noChanges,
                Map<String, String> changedEntries,
                LocalizedMessage error) {
            this.success = success;
            this.noChanges = noChanges;
            this.changedEntries = changedEntries == null || changedEntries.isEmpty()
                    ? Collections.<String, String>emptyMap()
                    : Collections.unmodifiableMap(new LinkedHashMap<String, String>(changedEntries));
            this.error = error;
        }

        public static UpdateResult updated(Map<String, String> changedEntries) {
            return new UpdateResult(true, false, changedEntries, null);
        }

        public static UpdateResult unchanged() {
            return new UpdateResult(true, true, Collections.<String, String>emptyMap(), null);
        }

        public static UpdateResult failure(LocalizedMessage error) {
            return new UpdateResult(false, false, Collections.<String, String>emptyMap(),
                    Objects.requireNonNull(error, "error"));
        }

        public boolean success() {
            return success;
        }

        public boolean noChanges() {
            return noChanges;
        }

        public Map<String, String> changedEntries() {
            return changedEntries;
        }

        public LocalizedMessage error() {
            return error;
        }
    }

    private static final double MAX_PRICE_LIMIT = 1_000_000_000.0;

    private static final List<String> BOOL_VALUES = Collections.unmodifiableList(Arrays.asList("true", "false"));
    private static final List<String> FARE_MODES = Collections.unmodifiableList(Arrays.asList("fixed", "per-station"));
    private static final List<String> REVENUE_MODES = Collections.unmodifiableList(Arrays.asList("server", "creator"));
    private static final List<String> ANNOUNCE_MODES = Collections.unmodifiableList(
            Arrays.asList("actionbar", "title", "none"));
    public static final List<String> MATERIAL_PRESETS = Collections.unmodifiableList(
            Arrays.asList("EMERALD", "GOLD_INGOT", "GOLD_NUGGET", "IRON_INGOT", "DIAMOND", "PAPER"));

    private static final Map<String, SettingDef> SETTINGS_BY_KEY;
    private static final List<SettingDef> ALL_SETTINGS;

    static {
        Map<String, SettingDef> map = new LinkedHashMap<String, SettingDef>();
        // FARE
        register(map, boolDef("fare.enabled", Category.FARE));
        register(map, enumDef("fare.mode", Category.FARE, FARE_MODES));
        register(map, doubleDef("fare.default-price", Category.FARE, 0.0, MAX_PRICE_LIMIT));
        register(map, boolDef("fare.use-vault", Category.FARE));
        register(map, boolDef("fare.use-item", Category.FARE));
        register(map, materialDef("fare.item.material", Category.FARE));
        register(map, intDef("fare.item.amount", Category.FARE, 1, 2304));
        register(map, enumDef("fare.revenue-mode", Category.FARE, REVENUE_MODES));
        register(map, boolDef("fare.allow-owner-pricing", Category.FARE));
        register(map, doubleDef("fare.min-price", Category.FARE, 0.0, MAX_PRICE_LIMIT));
        register(map, doubleDef("fare.max-price", Category.FARE, 0.0, MAX_PRICE_LIMIT));
        // CART
        register(map, doubleDef("cart.default-speed", Category.CART, CartConfig.MIN_SPEED, CartConfig.MAX_ALLOWED_SPEED));
        register(map, doubleDef("cart.max-speed", Category.CART, CartConfig.MIN_SPEED, CartConfig.MAX_ALLOWED_SPEED));
        register(map, boolDef("cart.auto-board", Category.CART));
        register(map, enumDef("cart.announce-mode", Category.CART, ANNOUNCE_MODES));
        register(map, intDef("cart.idle-timeout-seconds", Category.CART, 1, 3600));
        // PSD
        register(map, boolDef("psd.enabled", Category.PSD));
        register(map, intDef("psd.open-step-ticks", Category.PSD, 1, 20));
        register(map, intDef("psd.close-delay-ticks", Category.PSD, 0, 1200));
        register(map, intDef("psd.open-timeout-seconds", Category.PSD, 1, 300));
        register(map, intDef("psd.manual-door-close-seconds", Category.PSD, 1, 300));
        // CREATION
        register(map, boolDef("creation.enabled", Category.CREATION));
        register(map, boolDef("creation.use-vault", Category.CREATION));
        register(map, boolDef("creation.use-item", Category.CREATION));
        // GENERAL
        register(map, boolDef("sign.wax-signs", Category.GENERAL));
        register(map, boolDef("debug", Category.GENERAL));

        SETTINGS_BY_KEY = Collections.unmodifiableMap(map);
        ALL_SETTINGS = Collections.unmodifiableList(new ArrayList<SettingDef>(map.values()));
    }

    private final Supplier<MetroConfig> configSupplier;
    private final Consumer<MetroConfig> configApplier;
    private final File dataFolder;
    private final Function<String, InputStream> resources;
    private final MessageService messages;

    public ConfigService(
            Supplier<MetroConfig> configSupplier,
            Consumer<MetroConfig> configApplier,
            File dataFolder,
            Function<String, InputStream> resources,
            MessageService messages) {
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.configApplier = Objects.requireNonNull(configApplier, "configApplier");
        this.dataFolder = dataFolder;
        this.resources = resources;
        this.messages = messages;
    }

    public static List<SettingDef> settingDefs() {
        return ALL_SETTINGS;
    }

    public static SettingDef findSettingDef(String key) {
        if (key == null) {
            return null;
        }
        return SETTINGS_BY_KEY.get(key.trim().toLowerCase(Locale.ROOT));
    }

    public List<SettingDef> allSettings() {
        return ALL_SETTINGS;
    }

    public List<SettingDef> settingsInCategory(Category category) {
        if (category == null) {
            return ALL_SETTINGS;
        }
        List<SettingDef> out = new ArrayList<SettingDef>();
        for (SettingDef def : ALL_SETTINGS) {
            if (def.category == category) {
                out.add(def);
            }
        }
        return Collections.unmodifiableList(out);
    }

    public SettingDef findSetting(String key) {
        return findSettingDef(key);
    }

    public String currentValue(String key) {
        SettingDef def = findSetting(key);
        if (def == null) {
            return null;
        }
        return formatCurrentValue(currentConfig(), def.key);
    }

    /** Formats the canonical display/YAML value of {@code key} from {@code cfg}. */
    public static String formatCurrentValue(MetroConfig cfg, String key) {
        MetroConfig active = cfg != null ? cfg : MetroConfig.defaults();
        FareConfig fare = active.fare();
        CartConfig cart = active.cart();
        PsdConfig psd = active.psd();
        CreationConfig creation = active.creation();
        SignConfig sign = active.sign();
        switch (key) {
            case "fare.enabled":
                return Boolean.toString(fare.enabled());
            case "fare.mode":
                return formatFareMode(fare.mode());
            case "fare.default-price":
                return formatDouble(fare.defaultPrice());
            case "fare.use-vault":
                return Boolean.toString(fare.useVault());
            case "fare.use-item":
                return Boolean.toString(fare.useItem());
            case "fare.item.material":
                return fare.itemMaterial();
            case "fare.item.amount":
                return Integer.toString(fare.itemAmount());
            case "fare.revenue-mode":
                return formatRevenueMode(fare.revenueMode());
            case "fare.allow-owner-pricing":
                return Boolean.toString(fare.allowOwnerPricing());
            case "fare.min-price":
                return formatDouble(fare.minPrice());
            case "fare.max-price":
                return formatDouble(fare.maxPrice());
            case "cart.default-speed":
                return formatDouble(cart.defaultSpeed());
            case "cart.max-speed":
                return formatDouble(cart.maxSpeed());
            case "cart.auto-board":
                return Boolean.toString(cart.autoBoard());
            case "cart.announce-mode":
                return formatAnnounceMode(cart.announceMode());
            case "cart.idle-timeout-seconds":
                return Integer.toString(cart.idleTimeoutSeconds());
            case "psd.enabled":
                return Boolean.toString(psd.enabled());
            case "psd.open-step-ticks":
                return Integer.toString(psd.openStepTicks());
            case "psd.close-delay-ticks":
                return Integer.toString(psd.closeDelayTicks());
            case "psd.open-timeout-seconds":
                return Integer.toString(psd.openTimeoutSeconds());
            case "psd.manual-door-close-seconds":
                return Integer.toString(psd.manualDoorCloseSeconds());
            case "creation.enabled":
                return Boolean.toString(creation.enabled());
            case "creation.use-vault":
                return Boolean.toString(creation.useVault());
            case "creation.use-item":
                return Boolean.toString(creation.useItem());
            case "sign.wax-signs":
                return Boolean.toString(sign.waxSigns());
            case "debug":
                return Boolean.toString(active.debug());
            default:
                return null;
        }
    }

    /** Validates, persists, and applies a single config key update. */
    public synchronized UpdateResult setSingle(CommandSender actor, String rawKey, String rawValue) {
        Map<String, String> single = new LinkedHashMap<String, String>(1);
        single.put(rawKey, rawValue);
        return applyBatch(actor, single);
    }

    /** Validates, persists, and applies a batch of config updates atomically. */
    public synchronized UpdateResult applyBatch(CommandSender actor, Map<String, String> rawUpdates) {
        if (rawUpdates == null || rawUpdates.isEmpty()) {
            return UpdateResult.unchanged();
        }
        MetroConfig current = currentConfig();

        // Phase 1: parse & validate each incoming key individually.
        Map<String, Object> parsed = new LinkedHashMap<String, Object>(rawUpdates.size());
        for (Map.Entry<String, String> entry : rawUpdates.entrySet()) {
            String rawKey = entry.getKey();
            SettingDef def = findSetting(rawKey);
            if (def == null) {
                return UpdateResult.failure(LocalizedMessage.of(
                        "command.config.unknown-key", rawKey == null ? "" : rawKey));
            }
            String rawValue = entry.getValue();
            ParsedValue value = parseValue(def, rawValue);
            if (value.error != null) {
                return UpdateResult.failure(value.error);
            }
            parsed.put(def.key, value.value);
        }

        // Phase 2: build proposed values and validate cross-field invariants.
        FareConfig oldFare = current.fare();
        boolean fareEnabled = getBool(parsed, "fare.enabled", oldFare.enabled());
        FareConfig.FareMode fareMode = getEnum(parsed, "fare.mode", FareConfig.FareMode.class, oldFare.mode());
        double fareDefaultPrice = getDouble(parsed, "fare.default-price", oldFare.defaultPrice());
        boolean fareUseVault = getBool(parsed, "fare.use-vault", oldFare.useVault());
        boolean fareUseItem = getBool(parsed, "fare.use-item", oldFare.useItem());
        String fareItemMaterial = getString(parsed, "fare.item.material", oldFare.itemMaterial());
        int fareItemAmount = getInt(parsed, "fare.item.amount", oldFare.itemAmount());
        FareConfig.RevenueMode fareRevenueMode = getEnum(
                parsed, "fare.revenue-mode", FareConfig.RevenueMode.class, oldFare.revenueMode());
        boolean fareAllowOwnerPricing = getBool(parsed, "fare.allow-owner-pricing", oldFare.allowOwnerPricing());
        double fareMinPrice = getDouble(parsed, "fare.min-price", oldFare.minPrice());
        double fareMaxPrice = getDouble(parsed, "fare.max-price", oldFare.maxPrice());

        if (fareMaxPrice > 0.0 && fareMaxPrice < fareMinPrice) {
            return UpdateResult.failure(LocalizedMessage.of(
                    "command.config.max-below-min",
                    formatDouble(fareMaxPrice),
                    formatDouble(fareMinPrice)));
        }

        CartConfig oldCart = current.cart();
        double cartMaxSpeed = getDouble(parsed, "cart.max-speed", oldCart.maxSpeed());
        double cartDefaultSpeed = getDouble(parsed, "cart.default-speed", oldCart.defaultSpeed());
        boolean defaultSpeedAutoClamped = false;
        if (cartDefaultSpeed > cartMaxSpeed) {
            if (parsed.containsKey("cart.default-speed")) {
                return UpdateResult.failure(LocalizedMessage.of(
                        "command.config.invalid-range",
                        "cart.default-speed",
                        formatDouble(cartDefaultSpeed),
                        formatDouble(CartConfig.MIN_SPEED),
                        formatDouble(cartMaxSpeed)));
            }
            cartDefaultSpeed = cartMaxSpeed;
            defaultSpeedAutoClamped = true;
        }
        boolean cartAutoBoard = getBool(parsed, "cart.auto-board", oldCart.autoBoard());
        CartConfig.AnnounceMode cartAnnounceMode = getEnum(
                parsed, "cart.announce-mode", CartConfig.AnnounceMode.class, oldCart.announceMode());
        int cartIdleTimeout = getInt(parsed, "cart.idle-timeout-seconds", oldCart.idleTimeoutSeconds());

        PsdConfig oldPsd = current.psd();
        boolean psdEnabled = getBool(parsed, "psd.enabled", oldPsd.enabled());
        int psdOpenStepTicks = getInt(parsed, "psd.open-step-ticks", oldPsd.openStepTicks());
        int psdCloseDelayTicks = getInt(parsed, "psd.close-delay-ticks", oldPsd.closeDelayTicks());
        int psdOpenTimeout = getInt(parsed, "psd.open-timeout-seconds", oldPsd.openTimeoutSeconds());
        int psdManualDoorClose = getInt(
                parsed, "psd.manual-door-close-seconds", oldPsd.manualDoorCloseSeconds());

        CreationConfig oldCreation = current.creation();
        boolean creationEnabled = getBool(parsed, "creation.enabled", oldCreation.enabled());
        boolean creationUseVault = getBool(parsed, "creation.use-vault", oldCreation.useVault());
        boolean creationUseItem = getBool(parsed, "creation.use-item", oldCreation.useItem());

        SignConfig oldSign = current.sign();
        boolean signWaxSigns = getBool(parsed, "sign.wax-signs", oldSign.waxSigns());

        boolean debug = getBool(parsed, "debug", current.debug());

        // Phase 3: construct the proposed immutable MetroConfig and diff against current.
        FareConfig nextFare = new FareConfig(
                fareEnabled,
                fareMode,
                fareDefaultPrice,
                oldFare.linePrices(),
                fareUseVault,
                fareUseItem,
                fareItemMaterial,
                fareItemAmount,
                fareRevenueMode,
                fareAllowOwnerPricing,
                fareMinPrice,
                fareMaxPrice);
        CartConfig nextCart = new CartConfig(
                cartDefaultSpeed,
                cartMaxSpeed,
                oldCart.ascendingMaxSpeed(),
                oldCart.descendingMaxSpeed(),
                oldCart.adjustLength(),
                oldCart.bufferLength(),
                cartIdleTimeout,
                oldCart.stallTimeoutTicks(),
                cartAutoBoard,
                cartAnnounceMode);
        PsdConfig nextPsd = new PsdConfig(
                psdEnabled,
                oldPsd.gateSearchRadius(),
                oldPsd.signalSearchRadius(),
                oldPsd.maxDoorBlocks(),
                psdOpenStepTicks,
                psdCloseDelayTicks,
                psdOpenTimeout,
                psdManualDoorClose,
                oldPsd.doorMaterials());
        CreationConfig nextCreation = new CreationConfig(
                creationEnabled,
                creationUseVault,
                creationUseItem,
                oldCreation.lineCost(),
                oldCreation.stationCost(),
                oldCreation.routerCost(),
                oldCreation.itemMaterial(),
                oldCreation.lineItemAmount(),
                oldCreation.stationItemAmount(),
                oldCreation.routerItemAmount(),
                oldCreation.maxLinesPerPlayer(),
                oldCreation.maxStationsPerLine());
        SignConfig nextSign = new SignConfig(oldSign.allowHangingSigns(), signWaxSigns);

        MetroConfig nextConfig = new MetroConfig(
                debug,
                current.locale(),
                current.storage(),
                nextCart,
                nextSign,
                current.disabledWorlds(),
                current.migration(),
                current.integration(),
                nextFare,
                nextPsd,
                nextCreation,
                current.gui());

        Map<String, String> changed = new LinkedHashMap<String, String>();
        for (String key : parsed.keySet()) {
            String before = formatCurrentValue(current, key);
            String after = formatCurrentValue(nextConfig, key);
            if (!Objects.equals(before, after)) {
                changed.put(key, after);
            }
        }
        if (defaultSpeedAutoClamped) {
            String before = formatCurrentValue(current, "cart.default-speed");
            String after = formatCurrentValue(nextConfig, "cart.default-speed");
            if (!Objects.equals(before, after)) {
                changed.put("cart.default-speed", after);
            }
        }

        if (changed.isEmpty()) {
            return UpdateResult.unchanged();
        }

        // Phase 4: persist to config.yml atomically before swapping in-memory snapshot.
        if (dataFolder != null) {
            try {
                YamlConfigUpdater.updateFile(dataFolder, resources, changed);
            } catch (IOException ex) {
                String detail = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
                return UpdateResult.failure(LocalizedMessage.of("command.config.save-failed", detail));
            }
        }

        // Phase 5: apply live in-memory snapshot (runs reload listeners for Vault, gates, etc.).
        configApplier.accept(nextConfig);

        // Phase 6: audit log.
        logMutation(actor, nextConfig, changed);

        return UpdateResult.updated(changed);
    }

    private void logMutation(CommandSender actor, MetroConfig nextConfig, Map<String, String> changed) {
        if (messages == null) {
            return;
        }
        String actorName = (actor != null && actor.getName() != null && !actor.getName().isEmpty())
                ? actor.getName()
                : nextConfig.integration().coreProtectActorName();
        StringBuilder pairs = new StringBuilder();
        for (Map.Entry<String, String> entry : changed.entrySet()) {
            if (pairs.length() > 0) {
                pairs.append(", ");
            }
            pairs.append(entry.getKey()).append('=').append(entry.getValue());
        }
        String summary = ChatColor.stripColor(
                messages.formatDefault("command.config.log-updated", Integer.valueOf(changed.size()), pairs.toString()));
        messages.log(Level.INFO, OperationReport.LOG_MUTATION_KEY, actorName, summary);
    }

    private MetroConfig currentConfig() {
        MetroConfig cfg = configSupplier.get();
        return cfg != null ? cfg : MetroConfig.defaults();
    }

    private static ParsedValue parseValue(SettingDef def, String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        switch (def.type) {
            case BOOLEAN:
                return parseBoolean(def.key, trimmed);
            case ENUM:
                return parseEnum(def, trimmed);
            case INT:
                return parseInt(def, trimmed);
            case DOUBLE:
                return parseDouble(def, trimmed);
            case MATERIAL:
                return parseMaterial(def.key, trimmed);
            default:
                return ParsedValue.error(LocalizedMessage.of("command.config.unknown-key", def.key));
        }
    }

    private static ParsedValue parseBoolean(String key, String raw) {
        if ("true".equalsIgnoreCase(raw) || "on".equalsIgnoreCase(raw)
                || "yes".equalsIgnoreCase(raw) || "1".equals(raw)) {
            return ParsedValue.ok(Boolean.TRUE);
        }
        if ("false".equalsIgnoreCase(raw) || "off".equalsIgnoreCase(raw)
                || "no".equalsIgnoreCase(raw) || "0".equals(raw)) {
            return ParsedValue.ok(Boolean.FALSE);
        }
        return ParsedValue.error(LocalizedMessage.of("command.config.invalid-boolean", key, raw));
    }

    private static ParsedValue parseEnum(SettingDef def, String raw) {
        String token = raw.replace('-', '_').toUpperCase(Locale.ROOT);
        if ("fare.mode".equals(def.key)) {
            for (FareConfig.FareMode m : FareConfig.FareMode.values()) {
                if (m.name().equals(token)) {
                    return ParsedValue.ok(m);
                }
            }
        } else if ("fare.revenue-mode".equals(def.key)) {
            for (FareConfig.RevenueMode m : FareConfig.RevenueMode.values()) {
                if (m.name().equals(token)) {
                    return ParsedValue.ok(m);
                }
            }
        } else if ("cart.announce-mode".equals(def.key)) {
            for (CartConfig.AnnounceMode m : CartConfig.AnnounceMode.values()) {
                if (m.name().equals(token)) {
                    return ParsedValue.ok(m);
                }
            }
        }
        return ParsedValue.error(LocalizedMessage.of(
                "command.config.invalid-enum", def.key, raw, String.join(", ", def.allowedValues)));
    }

    private static ParsedValue parseInt(SettingDef def, String raw) {
        int val;
        try {
            val = Integer.parseInt(raw);
        } catch (NumberFormatException ex) {
            return ParsedValue.error(LocalizedMessage.of(
                    "command.config.invalid-range",
                    def.key,
                    raw,
                    Integer.toString((int) def.minValue),
                    Integer.toString((int) def.maxValue)));
        }
        if (val < (int) def.minValue || val > (int) def.maxValue) {
            return ParsedValue.error(LocalizedMessage.of(
                    "command.config.invalid-range",
                    def.key,
                    raw,
                    Integer.toString((int) def.minValue),
                    Integer.toString((int) def.maxValue)));
        }
        return ParsedValue.ok(Integer.valueOf(val));
    }

    private static ParsedValue parseDouble(SettingDef def, String raw) {
        double val;
        try {
            val = Double.parseDouble(raw);
        } catch (NumberFormatException ex) {
            return ParsedValue.error(LocalizedMessage.of(
                    "command.config.invalid-range",
                    def.key,
                    raw,
                    formatDouble(def.minValue),
                    formatDouble(def.maxValue)));
        }
        if (!Double.isFinite(val) || val < def.minValue || val > def.maxValue) {
            return ParsedValue.error(LocalizedMessage.of(
                    "command.config.invalid-range",
                    def.key,
                    raw,
                    formatDouble(def.minValue),
                    formatDouble(def.maxValue)));
        }
        return ParsedValue.ok(Double.valueOf(val));
    }

    private static ParsedValue parseMaterial(String key, String raw) {
        Material mat = BlockCompat.resolveMaterial(raw);
        if (mat == null || !BlockCompat.isItemMaterial(mat)) {
            return ParsedValue.error(LocalizedMessage.of("command.config.invalid-material", key, raw));
        }
        return ParsedValue.ok(mat.name());
    }

    public static String formatFareMode(FareConfig.FareMode mode) {
        return mode == FareConfig.FareMode.PER_STATION ? "per-station" : "fixed";
    }

    public static String formatRevenueMode(FareConfig.RevenueMode mode) {
        return mode == FareConfig.RevenueMode.CREATOR ? "creator" : "server";
    }

    public static String formatAnnounceMode(CartConfig.AnnounceMode mode) {
        if (mode == CartConfig.AnnounceMode.TITLE) {
            return "title";
        }
        if (mode == CartConfig.AnnounceMode.NONE) {
            return "none";
        }
        return "actionbar";
    }

    public static String formatDouble(double value) {
        if (!Double.isFinite(value) || value == 0.0) {
            return "0.0";
        }
        String plain = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
        return plain.indexOf('.') < 0 ? plain + ".0" : plain;
    }

    private static boolean getBool(Map<String, Object> parsed, String key, boolean fallback) {
        Object val = parsed.get(key);
        return val instanceof Boolean ? ((Boolean) val).booleanValue() : fallback;
    }

    private static int getInt(Map<String, Object> parsed, String key, int fallback) {
        Object val = parsed.get(key);
        return val instanceof Integer ? ((Integer) val).intValue() : fallback;
    }

    private static double getDouble(Map<String, Object> parsed, String key, double fallback) {
        Object val = parsed.get(key);
        return val instanceof Double ? ((Double) val).doubleValue() : fallback;
    }

    private static String getString(Map<String, Object> parsed, String key, String fallback) {
        Object val = parsed.get(key);
        return val instanceof String ? (String) val : fallback;
    }

    private static <E extends Enum<E>> E getEnum(Map<String, Object> parsed, String key, Class<E> cls, E fallback) {
        Object val = parsed.get(key);
        return cls.isInstance(val) ? cls.cast(val) : fallback;
    }

    private static void register(Map<String, SettingDef> map, SettingDef def) {
        map.put(def.key, def);
    }

    private static SettingDef boolDef(String key, Category category) {
        return new SettingDef(key, category, ValueType.BOOLEAN, BOOL_VALUES, 0.0, 1.0);
    }

    private static SettingDef enumDef(String key, Category category, List<String> allowed) {
        return new SettingDef(key, category, ValueType.ENUM, allowed, 0.0, 0.0);
    }

    private static SettingDef intDef(String key, Category category, int min, int max) {
        return new SettingDef(key, category, ValueType.INT, null, min, max);
    }

    private static SettingDef doubleDef(String key, Category category, double min, double max) {
        return new SettingDef(key, category, ValueType.DOUBLE, null, min, max);
    }

    private static SettingDef materialDef(String key, Category category) {
        return new SettingDef(key, category, ValueType.MATERIAL, MATERIAL_PRESETS, 0.0, 0.0);
    }

    private static final class ParsedValue {
        final Object value;
        final LocalizedMessage error;

        private ParsedValue(Object value, LocalizedMessage error) {
            this.value = value;
            this.error = error;
        }

        static ParsedValue ok(Object value) {
            return new ParsedValue(value, null);
        }

        static ParsedValue error(LocalizedMessage error) {
            return new ParsedValue(null, error);
        }
    }
}
