package com.github.xaxys.metro.config;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.logging.Level;

import org.bukkit.configuration.ConfigurationSection;

import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;

/**
 * Immutable typed snapshot of {@code config.yml}.
 *
 * <p>Reloading constructs a new {@code MetroConfig} instance; existing snapshots never change.
 * Admin files on disk are never overwritten with {@code saveConfig()}: the shipped
 * {@code config.yml} is copied only when absent.</p>
 */
public final class MetroConfig {

    public static final boolean DEFAULT_DEBUG = false;

    private final boolean debug;
    private final LocaleConfig locale;
    private final StorageConfig storage;
    private final CartConfig cart;
    private final SignConfig sign;
    private final Set<String> disabledWorlds;
    private final Set<String> disabledWorldsLower;
    private final MigrationConfig migration;
    private final IntegrationConfig integration;
    private final FareConfig fare;
    private final PsdConfig psd;
    private final CreationConfig creation;
    private final GuiConfig gui;

    public MetroConfig(
            boolean debug,
            LocaleConfig locale,
            StorageConfig storage,
            CartConfig cart,
            SignConfig sign,
            Set<String> disabledWorlds,
            MigrationConfig migration,
            IntegrationConfig integration,
            FareConfig fare,
            PsdConfig psd) {
        this(
                debug,
                locale,
                storage,
                cart,
                sign,
                disabledWorlds,
                migration,
                integration,
                fare,
                psd,
                CreationConfig.defaults(),
                GuiConfig.defaults());
    }

    public MetroConfig(
            boolean debug,
            LocaleConfig locale,
            StorageConfig storage,
            CartConfig cart,
            SignConfig sign,
            Set<String> disabledWorlds,
            MigrationConfig migration,
            IntegrationConfig integration,
            FareConfig fare,
            PsdConfig psd,
            CreationConfig creation) {
        this(
                debug,
                locale,
                storage,
                cart,
                sign,
                disabledWorlds,
                migration,
                integration,
                fare,
                psd,
                creation,
                GuiConfig.defaults());
    }

    public MetroConfig(
            boolean debug,
            LocaleConfig locale,
            StorageConfig storage,
            CartConfig cart,
            SignConfig sign,
            Set<String> disabledWorlds,
            MigrationConfig migration,
            IntegrationConfig integration,
            FareConfig fare,
            PsdConfig psd,
            CreationConfig creation,
            GuiConfig gui) {
        this.debug = debug;
        this.locale = Objects.requireNonNull(locale, "locale");
        this.storage = Objects.requireNonNull(storage, "storage");
        this.cart = Objects.requireNonNull(cart, "cart");
        this.sign = Objects.requireNonNull(sign, "sign");
        Objects.requireNonNull(disabledWorlds, "disabledWorlds");
        Set<String> raw = new LinkedHashSet<String>();
        Set<String> lower = new LinkedHashSet<String>();
        for (String world : disabledWorlds) {
            if (world != null) {
                String trimmed = world.trim();
                if (!trimmed.isEmpty()) {
                    raw.add(trimmed);
                    lower.add(trimmed.toLowerCase(Locale.ROOT));
                }
            }
        }
        this.disabledWorlds = Collections.unmodifiableSet(raw);
        this.disabledWorldsLower = Collections.unmodifiableSet(lower);
        this.migration = Objects.requireNonNull(migration, "migration");
        this.integration = Objects.requireNonNull(integration, "integration");
        this.fare = Objects.requireNonNull(fare, "fare");
        this.psd = Objects.requireNonNull(psd, "psd");
        this.creation = Objects.requireNonNull(creation, "creation");
        this.gui = Objects.requireNonNull(gui, "gui");
    }

    public static MetroConfig defaults() {
        return new MetroConfig(
                DEFAULT_DEBUG,
                LocaleConfig.defaults(),
                StorageConfig.defaults(),
                CartConfig.defaults(),
                SignConfig.defaults(),
                Collections.<String>emptySet(),
                MigrationConfig.defaults(),
                IntegrationConfig.defaults(),
                FareConfig.defaults(),
                PsdConfig.defaults(),
                CreationConfig.defaults(),
                GuiConfig.defaults());
    }

    /**
     * Ensures {@code config.yml} exists in {@code dataFolder} (copying the jar default only if
     * absent), parses it as UTF-8, validates every setting, and returns the snapshot plus any
     * deferred warnings to log through {@link MessageService}.
     */
    public static LoadResult load(File dataFolder, Function<String, InputStream> resources) {
        return ConfigLoader.load(dataFolder, resources);
    }

    /**
     * Validates and builds a snapshot from an already-parsed configuration section, collecting
     * one warning per invalid setting.
     */
    public static LoadResult fromSection(ConfigurationSection section) {
        return ConfigLoader.fromSection(section);
    }

    /**
     * Validates and builds a snapshot from an already-parsed configuration section, logging each
     * invalid value once through {@code messages}.
     */
    public static MetroConfig fromSection(ConfigurationSection section, MessageService messages) {
        LoadResult result = ConfigLoader.fromSection(section);
        result.logWarnings(messages);
        return result.config();
    }

    public boolean debug() {
        return debug;
    }

    public LocaleConfig locale() {
        return locale;
    }

    public StorageConfig storage() {
        return storage;
    }

    public CartConfig cart() {
        return cart;
    }

    public SignConfig sign() {
        return sign;
    }

    public Set<String> disabledWorlds() {
        return disabledWorlds;
    }

    public boolean isWorldDisabled(String worldName) {
        if (worldName == null || disabledWorldsLower.isEmpty()) {
            return false;
        }
        return disabledWorldsLower.contains(worldName.trim().toLowerCase(Locale.ROOT));
    }

    public MigrationConfig migration() {
        return migration;
    }

    public IntegrationConfig integration() {
        return integration;
    }

    public FareConfig fare() {
        return fare;
    }

    public PsdConfig psd() {
        return psd;
    }

    public CreationConfig creation() {
        return creation;
    }

    public GuiConfig gui() {
        return gui;
    }

    /** Result of loading {@code config.yml}: the immutable snapshot and any validation warnings. */
    public static final class LoadResult {

        private final MetroConfig config;
        private final List<LocalizedMessage> warnings;

        public LoadResult(MetroConfig config, List<LocalizedMessage> warnings) {
            this.config = Objects.requireNonNull(config, "config");
            this.warnings = Collections.unmodifiableList(new ArrayList<LocalizedMessage>(warnings));
        }

        public MetroConfig config() {
            return config;
        }

        public List<LocalizedMessage> warnings() {
            return warnings;
        }

        /** Logs all collected warnings through {@code messages} at {@link Level#WARNING}. */
        public void logWarnings(MessageService messages) {
            Objects.requireNonNull(messages, "messages");
            for (LocalizedMessage warning : warnings) {
                messages.log(Level.WARNING, warning);
            }
        }
    }
}
