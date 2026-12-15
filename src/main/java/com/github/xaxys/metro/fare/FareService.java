package com.github.xaxys.metro.fare;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.PluginManager;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.config.CreationConfig;
import com.github.xaxys.metro.config.FareConfig;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.i18n.WorldFormats;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.runtime.BoardingDecision;
import com.github.xaxys.metro.runtime.BoardingGatekeeper;
import com.github.xaxys.metro.state.MetroRegistry;

/**
 * Optional Phase-2 boarding fare service implementing {@link BoardingGatekeeper} (spec 8).
 *
 * <p>Charging priority:
 * <ol>
 *   <li>Disabled config, zero/negative fare, or {@value #PERM_FARE_FREE} -> free pass.</li>
 *   <li>When {@code fare.use-vault} is enabled and a Vault economy provider is active -> check
 *       balance and withdraw via Vault.</li>
 *   <li>When {@code fare.use-item} is enabled (either because {@code fare.use-vault} is false, or
 *       as fallback when Vault is unavailable or failed) -> check and remove exact matching vanilla
 *       {@link Material} stack(s) from the player's inventory.</li>
 *   <li>When neither Vault (enabled &amp; available) nor {@code fare.use-item} applies -> log a
 *       one-time warning and allow boarding free (never silently falling back to items).</li>
 * </ol>
 * Returns a {@link BoardingDecision} with an atomic one-shot refund callback so failed spawns or
 * blocked auto-boarding always refund the player in full.</p>
 *
 * <p>Contains zero compile-time references to {@code net.milkbowl.vault.*}.</p>
 */
public final class FareService implements BoardingGatekeeper {

    /** Permission bypassing boarding fare charges. */
    public static final String PERM_FARE_FREE = "metro.fare.free";

    private static final String VAULT_PLUGIN_NAME = "Vault";
    private static final String VAULT_HOOK_CLASS = "com.github.xaxys.metro.fare.VaultEconomyHook";

    /** Loader strategy resolving the optional Vault economy bridge. */
    @FunctionalInterface
    public interface VaultLoader {
        EconomyGateway load(Server server) throws Throwable;
    }

    private static final VaultLoader DEFAULT_VAULT_LOADER = new VaultLoader() {
        @Override
        public EconomyGateway load(Server server) throws Throwable {
            if (server == null) {
                return null;
            }
            PluginManager pm = server.getPluginManager();
            if (pm == null || !pm.isPluginEnabled(VAULT_PLUGIN_NAME)) {
                return null;
            }
            Class<?> hookClass = Class.forName(VAULT_HOOK_CLASS);
            Method factory = hookClass.getMethod("createOrThrow", Server.class);
            try {
                Object result = factory.invoke(null, server);
                return (EconomyGateway) result;
            } catch (InvocationTargetException ex) {
                Throwable cause = ex.getCause();
                throw cause != null ? cause : ex;
            }
        }
    };

    private final MetroRegistry registry;
    private final Supplier<MetroConfig> configSupplier;
    private final MessageService messages;
    private final Server server;
    private final VaultLoader vaultLoader;
    private final Function<UUID, OfflinePlayer> offlinePlayerResolver;
    private final Set<String> loggedInvalidMaterials = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean loggedNoPaymentMethod = new AtomicBoolean(false);

    private volatile EconomyGateway vaultEconomy;
    private volatile boolean vaultDisabledByError;
    private volatile boolean vaultLoggedEnabled;

    public FareService(
            MetroRegistry registry,
            Supplier<MetroConfig> configSupplier,
            MessageService messages,
            Server server) {
        this(registry, configSupplier, messages, server, DEFAULT_VAULT_LOADER, defaultOfflinePlayerResolver(server));
    }

    public FareService(
            MetroRegistry registry,
            Supplier<MetroConfig> configSupplier,
            MessageService messages,
            Server server,
            VaultLoader vaultLoader) {
        this(registry, configSupplier, messages, server, vaultLoader, defaultOfflinePlayerResolver(server));
    }

    public FareService(
            MetroRegistry registry,
            Supplier<MetroConfig> configSupplier,
            MessageService messages,
            Server server,
            VaultLoader vaultLoader,
            Function<UUID, OfflinePlayer> offlinePlayerResolver) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.server = server;
        this.vaultLoader = Objects.requireNonNull(vaultLoader, "vaultLoader");
        this.offlinePlayerResolver = offlinePlayerResolver != null
                ? offlinePlayerResolver
                : defaultOfflinePlayerResolver(server);
    }

    private static Function<UUID, OfflinePlayer> defaultOfflinePlayerResolver(final Server server) {
        return new Function<UUID, OfflinePlayer>() {
            @Override
            public OfflinePlayer apply(UUID uuid) {
                if (uuid == null || server == null) {
                    return null;
                }
                return server.getOfflinePlayer(uuid);
            }
        };
    }

    /**
     * Probes or re-probes the optional Vault economy hook (safe to invoke on startup and reload).
     */
    public void refreshVaultHook() {
        vaultEconomy = null;
        vaultDisabledByError = false;
        vaultLoggedEnabled = false;
        loggedInvalidMaterials.clear();
        loggedNoPaymentMethod.set(false);
        FareConfig fare = currentFareConfig();
        CreationConfig creation = currentCreationConfig();
        if ((fare.enabled() && fare.useVault()) || (creation.enabled() && creation.useVault())) {
            resolveActiveEconomy();
        }
    }

    /**
     * Resolves the active Vault {@link EconomyGateway} if available (shared with {@link CreationCostService}).
     */
    public EconomyGateway resolveVaultEconomy() {
        return resolveActiveEconomy();
    }

    /** Returns {@code true} when a Vault economy provider is available on the server (independent of {@code fare.use-vault}). */
    public boolean isVaultAvailable() {
        return resolveActiveEconomy() != null;
    }

    /** Returns {@code true} when {@code fare.use-vault} is enabled and a Vault economy provider is currently active. */
    public boolean isVaultActive() {
        FareConfig fare = currentFareConfig();
        if (!fare.useVault()) {
            return false;
        }
        return resolveActiveEconomy() != null;
    }

    /** Calculates the fare quote for a trip using the current config and line stations. */
    public FareQuote calculateQuote(
            MetroLine line,
            MetroStation origin,
            MetroPlatform platform,
            MetroStation destination) {
        if (line == null || origin == null || destination == null) {
            return FareQuote.free();
        }
        List<MetroStation> stations = registry.stations(line.id());
        if (stations == null) {
            stations = Collections.emptyList();
        }
        return FareCalculator.calculate(currentFareConfig(), line, stations, origin, platform, destination);
    }

    /**
     * Formats a concise fixed-English display summary of the fare (for example {@code "$5.00"} or
     * {@code "2 Emerald"}) for {@code [Metro:gate]} signs, or returns {@code ""} when no fare
     * applies.
     */
    public String formatFareSummary(
            Player player,
            MetroLine line,
            MetroStation origin,
            MetroStation destination) {
        return formatFareSummary(player, line, origin, null, destination);
    }

    /**
     * Formats a concise fixed-English display summary of the fare for a specific platform and
     * destination, or returns {@code ""} when no fare applies.
     */
    public String formatFareSummary(
            Player player,
            MetroLine line,
            MetroStation origin,
            MetroPlatform platform,
            MetroStation destination) {
        FareConfig fare = currentFareConfig();
        if (!fare.enabled() || line == null || origin == null || destination == null) {
            return "";
        }
        FareQuote quote = calculateQuote(line, origin, platform, destination);
        if (quote.isFree()) {
            return "";
        }
        if (player != null && player.hasPermission(PERM_FARE_FREE)) {
            return "";
        }
        if (fare.useVault()) {
            EconomyGateway economy = resolveActiveEconomy();
            if (economy != null) {
                if (player != null && isSelfCreatorRevenueRide(fare, line, player)) {
                    return "";
                }
                try {
                    return safeFormatMoney(economy, quote.moneyAmount());
                } catch (Throwable t) {
                    disableVaultHook(t);
                }
            }
        }
        if (!fare.useItem()) {
            return "";
        }
        Material material = resolveItemMaterial(quote.itemMaterialName());
        if (material == null || quote.itemAmount() <= 0) {
            return "";
        }
        String displayName = formatMaterialName(material);
        return WorldFormats.fareSummaryItem(quote.itemAmount(), displayName);
    }

    @Override
    public BoardingDecision beforeSpawn(
            Player player,
            MetroLine line,
            MetroStation origin,
            MetroPlatform platform,
            MetroStation destination) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(line, "line");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(platform, "platform");
        Objects.requireNonNull(destination, "destination");

        FareConfig fare = currentFareConfig();
        if (!fare.enabled()) {
            return BoardingDecision.allow();
        }

        FareQuote quote = calculateQuote(line, origin, platform, destination);
        if (quote.isFree()) {
            return BoardingDecision.allow();
        }

        if (player.hasPermission(PERM_FARE_FREE)) {
            messages.send(player, "fare.free-pass");
            return BoardingDecision.allow();
        }

        if (fare.useVault()) {
            EconomyGateway economy = resolveActiveEconomy();
            if (economy != null) {
                if (isSelfCreatorRevenueRide(fare, line, player)) {
                    messages.send(player, "fare.owner-free");
                    return BoardingDecision.allow();
                }
                BoardingDecision vaultDecision = tryChargeVault(economy, player, line, fare, quote);
                if (vaultDecision != null) {
                    return vaultDecision;
                }
            }
        }

        if (fare.useItem()) {
            return chargePhysicalItem(player, quote);
        }

        if (loggedNoPaymentMethod.compareAndSet(false, true)) {
            messages.log(Level.WARNING, "fare.no-payment-method");
        }
        return BoardingDecision.allow();
    }

    private static boolean isSelfCreatorRevenueRide(FareConfig fare, MetroLine line, Player rider) {
        return fare.revenueMode() == FareConfig.RevenueMode.CREATOR
                && line != null
                && rider != null
                && line.isCreator(rider.getUniqueId());
    }

    /**
     * Attempts Vault withdrawal (plus 100% creator payout when {@code fare.revenue-mode} is
     * {@code creator} on a player-owned line; server/creatorless lines always keep revenue on the
     * server); returns {@code null} only if Vault threw a linkage/runtime error prior to completing
     * withdrawal so caller falls back to physical items.
     */
    private BoardingDecision tryChargeVault(
            EconomyGateway economy,
            Player player,
            MetroLine line,
            FareConfig fare,
            FareQuote quote) {
        double amount = quote.moneyAmount();
        try {
            double balance = economy.getBalance(player);
            String formatted = safeFormatMoney(economy, amount);
            if (!Double.isFinite(balance) || balance < amount) {
                return BoardingDecision.deny(LocalizedMessage.of("fare.insufficient-money", formatted));
            }
            if (!economy.withdraw(player, amount)) {
                return BoardingDecision.deny(LocalizedMessage.of("fare.payment-failed"));
            }

            OfflinePlayer paidCreator = null;
            if (fare.revenueMode() == FareConfig.RevenueMode.CREATOR
                    && line.creatorUuid() != null
                    && !line.isCreator(player.getUniqueId())) {
                OfflinePlayer creator = offlinePlayerResolver.apply(line.creatorUuid());
                if (creator != null) {
                    boolean deposited = false;
                    boolean loggedError = false;
                    try {
                        deposited = economy.deposit(creator, amount);
                    } catch (Throwable t) {
                        loggedError = true;
                        messages.log(Level.WARNING, t, "fare.payout-failed", formatted, line.name());
                    }
                    if (deposited) {
                        paidCreator = creator;
                        Player onlineCreator = creator.isOnline() ? creator.getPlayer() : null;
                        if (onlineCreator != null) {
                            messages.send(
                                    onlineCreator,
                                    "fare.revenue-received",
                                    formatted,
                                    line.name(),
                                    player.getName());
                        }
                    } else if (!loggedError) {
                        messages.log(Level.WARNING, "fare.payout-failed", formatted, line.name());
                    }
                }
            }

            messages.send(player, "fare.charged-money", formatted);
            return BoardingDecision.allow(createMoneyRefund(economy, player, paidCreator, amount, formatted));
        } catch (Throwable t) {
            disableVaultHook(t);
            return null;
        }
    }

    private Runnable createMoneyRefund(
            final EconomyGateway economy,
            final Player player,
            final OfflinePlayer paidCreator,
            final double amount,
            final String formatted) {
        return new Runnable() {
            @Override
            public void run() {
                // Refund the rider FIRST so a failing creator clawback can never disable Vault
                // before the rider gets their money back.
                boolean refunded = false;
                try {
                    refunded = economy.deposit(player, amount);
                } catch (Throwable t) {
                    disableVaultHook(t);
                }
                if (refunded) {
                    messages.send(player, "fare.refunded-money", formatted);
                } else {
                    messages.log(Level.WARNING, "fare.refund-money-failed", formatted, player.getName());
                }
                if (refunded && paidCreator != null) {
                    try {
                        economy.withdraw(paidCreator, amount);
                    } catch (Throwable ignored) {
                        // Best-effort creator clawback after rider refund succeeded.
                    }
                }
            }
        };
    }

    private BoardingDecision chargePhysicalItem(Player player, FareQuote quote) {
        Material material = resolveItemMaterial(quote.itemMaterialName());
        if (material == null) {
            String rawName = quote.itemMaterialName();
            if (loggedInvalidMaterials.add(rawName)) {
                messages.log(Level.WARNING, "fare.invalid-item-material", rawName);
            }
            return BoardingDecision.allow();
        }
        int required = quote.itemAmount();
        if (required <= 0) {
            return BoardingDecision.allow();
        }

        String displayName = formatMaterialName(material);
        PlayerInventory inventory = player.getInventory();
        int available = countMatchingVanillaItems(inventory, material);
        if (available < required) {
            return BoardingDecision.deny(
                    LocalizedMessage.of("fare.insufficient-item", Integer.valueOf(required), displayName));
        }

        int removed = removeMatchingVanillaItems(inventory, material, required);
        if (removed < required) {
            if (removed > 0) {
                returnItemsToPlayer(player, material, removed);
            }
            return BoardingDecision.deny(
                    LocalizedMessage.of("fare.insufficient-item", Integer.valueOf(required), displayName));
        }

        messages.send(player, "fare.charged-item", Integer.valueOf(required), displayName);
        return BoardingDecision.allow(createItemRefund(player, material, required, displayName));
    }

    private Runnable createItemRefund(
            final Player player,
            final Material material,
            final int amount,
            final String displayName) {
        return new Runnable() {
            @Override
            public void run() {
                returnItemsToPlayer(player, material, amount);
                messages.send(player, "fare.refunded-item", Integer.valueOf(amount), displayName);
            }
        };
    }

    static void returnItemsToPlayer(Player player, Material material, int totalAmount) {
        if (player == null || material == null || totalAmount <= 0) {
            return;
        }
        PlayerInventory inventory = player.getInventory();
        int maxStack = Math.max(1, material.getMaxStackSize());
        int remaining = totalAmount;
        while (remaining > 0) {
            int chunk = Math.min(remaining, maxStack);
            remaining -= chunk;
            ItemStack toGive = new ItemStack(material, chunk);
            Map<Integer, ItemStack> overflow = inventory != null
                    ? inventory.addItem(toGive)
                    : Collections.singletonMap(Integer.valueOf(0), toGive);
            if (overflow != null && !overflow.isEmpty()) {
                dropOverflowAtPlayer(player, overflow);
            }
        }
    }

    private static void dropOverflowAtPlayer(Player player, Map<Integer, ItemStack> overflow) {
        Location dropLocation = player.getLocation();
        World world = dropLocation != null ? dropLocation.getWorld() : player.getWorld();
        if (world == null || dropLocation == null) {
            return;
        }
        for (ItemStack leftover : overflow.values()) {
            if (leftover != null && leftover.getAmount() > 0 && leftover.getType() != Material.AIR) {
                world.dropItemNaturally(dropLocation, leftover);
            }
        }
    }

    static int countMatchingVanillaItems(PlayerInventory inventory, Material material) {
        if (inventory == null || material == null) {
            return 0;
        }
        ItemStack[] slots = inventory.getStorageContents();
        if (slots == null) {
            return 0;
        }
        int total = 0;
        for (int i = 0; i < slots.length; i++) {
            ItemStack stack = slots[i];
            if (isMatchingVanillaItem(stack, material)) {
                int amt = stack.getAmount();
                if (Integer.MAX_VALUE - total < amt) {
                    return Integer.MAX_VALUE;
                }
                total += amt;
            }
        }
        return total;
    }

    static int removeMatchingVanillaItems(PlayerInventory inventory, Material material, int amount) {
        if (inventory == null || material == null || amount <= 0) {
            return 0;
        }
        ItemStack[] slots = inventory.getStorageContents();
        if (slots == null) {
            return 0;
        }
        int remaining = amount;
        int removed = 0;
        for (int i = 0; i < slots.length && remaining > 0; i++) {
            ItemStack stack = slots[i];
            if (!isMatchingVanillaItem(stack, material)) {
                continue;
            }
            int stackAmount = stack.getAmount();
            int take = Math.min(remaining, stackAmount);
            if (take >= stackAmount) {
                inventory.setItem(i, null);
            } else {
                stack.setAmount(stackAmount - take);
                inventory.setItem(i, stack);
            }
            remaining -= take;
            removed += take;
        }
        return removed;
    }

    static boolean isMatchingVanillaItem(ItemStack stack, Material expected) {
        return stack != null
                && stack.getType() == expected
                && stack.getAmount() > 0
                && !stack.hasItemMeta();
    }

    static Material resolveItemMaterial(String materialName) {
        if (materialName == null) {
            return null;
        }
        String trimmed = materialName.trim();
        if (trimmed.isEmpty() || trimmed.toUpperCase(Locale.ROOT).startsWith("LEGACY_")) {
            return null;
        }
        Material material = BlockCompat.resolveMaterial(trimmed);
        if (material == null || !BlockCompat.isItemMaterial(material)) {
            return null;
        }
        return material;
    }

    /** Formats a Bukkit {@link Material} name into readable ASCII title case (e.g. {@code Gold Nugget}). */
    public static String formatMaterialName(Material material) {
        if (material == null) {
            return "";
        }
        String raw = material.name();
        StringBuilder out = new StringBuilder(raw.length());
        boolean nextUpper = true;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '_') {
                out.append(' ');
                nextUpper = true;
            } else if (nextUpper) {
                out.append(Character.toUpperCase(c));
                nextUpper = false;
            } else {
                out.append(Character.toLowerCase(c));
            }
        }
        return out.toString();
    }

    private EconomyGateway resolveActiveEconomy() {
        if (vaultDisabledByError) {
            return null;
        }
        EconomyGateway existing = vaultEconomy;
        if (existing != null) {
            try {
                if (existing.isAvailable()) {
                    return existing;
                }
            } catch (Throwable t) {
                disableVaultHook(t);
                return null;
            }
            vaultEconomy = null;
        }
        try {
            EconomyGateway loaded = vaultLoader.load(server);
            if (loaded != null && loaded.isAvailable()) {
                vaultEconomy = loaded;
                if (!vaultLoggedEnabled) {
                    vaultLoggedEnabled = true;
                    messages.log(Level.INFO, "integration.hook-enabled", VAULT_PLUGIN_NAME);
                }
                return loaded;
            }
        } catch (Throwable t) {
            disableVaultHook(t);
        }
        return null;
    }

    private void disableVaultHook(Throwable error) {
        vaultEconomy = null;
        if (!vaultDisabledByError) {
            vaultDisabledByError = true;
            Throwable root = error.getCause() != null ? error.getCause() : error;
            String reason = root.getClass().getSimpleName();
            messages.log(Level.WARNING, error, "integration.hook-disabled", VAULT_PLUGIN_NAME, reason);
        }
    }

    static String safeFormatMoney(EconomyGateway economy, double amount) {
        String formatted = economy.format(amount);
        if (formatted != null && !formatted.trim().isEmpty()) {
            return formatted;
        }
        return formatPlainMoney(amount);
    }

    public static String formatPlainMoney(double amount) {
        if (!Double.isFinite(amount) || amount <= 0.0) {
            return "0";
        }
        double roundedWhole = Math.rint(amount);
        if (Math.abs(amount - roundedWhole) < 1.0e-9 && roundedWhole <= Long.MAX_VALUE) {
            return String.format(Locale.ROOT, "%1$d", Long.valueOf((long) roundedWhole));
        }
        return String.format(Locale.ROOT, "%1$.2f", Double.valueOf(amount));
    }

    private FareConfig currentFareConfig() {
        MetroConfig cfg = configSupplier.get();
        return cfg != null ? cfg.fare() : FareConfig.defaults();
    }

    private CreationConfig currentCreationConfig() {
        MetroConfig cfg = configSupplier.get();
        return cfg != null ? cfg.creation() : CreationConfig.defaults();
    }
}
