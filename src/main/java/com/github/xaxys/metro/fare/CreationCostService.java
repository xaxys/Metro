package com.github.xaxys.metro.fare;

import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.logging.Level;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.PlayerInventory;

import com.github.xaxys.metro.command.PermissionService;
import com.github.xaxys.metro.config.CreationConfig;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.state.MetroRegistry;

/**
 * Optional creation cost and quota enforcer for new Metro lines, stations, and routers.
 *
 * <p>Disabled by default ({@code creation.enabled: false}). When enabled, validates per-player
 * line limits and per-line station limits BEFORE charging any currency or physical items, honours
 * {@code metro.create.free} and {@code metro.admin}, and returns a {@link ChargeDecision} carrying
 * an idempotent one-shot refund callback in case {@code MetroService} subsequently rejects sign
 * registration.</p>
 */
public final class CreationCostService {

    /** Type of Metro sign entity being created. */
    public enum Kind {
        LINE,
        STATION,
        ROUTER
    }

    private final MetroRegistry registry;
    private final Supplier<MetroConfig> configSupplier;
    private final PermissionService permissions;
    private final MessageService messages;
    private final Supplier<EconomyGateway> economySupplier;
    private final Set<String> loggedInvalidMaterials = ConcurrentHashMap.newKeySet();

    public CreationCostService(
            MetroRegistry registry,
            Supplier<MetroConfig> configSupplier,
            PermissionService permissions,
            MessageService messages,
            final FareService fareService) {
        this(
                registry,
                configSupplier,
                permissions,
                messages,
                fareService == null
                        ? null
                        : new Supplier<EconomyGateway>() {
                            @Override
                            public EconomyGateway get() {
                                return fareService.resolveVaultEconomy();
                            }
                        });
    }

    public CreationCostService(
            MetroRegistry registry,
            Supplier<MetroConfig> configSupplier,
            PermissionService permissions,
            MessageService messages,
            Supplier<EconomyGateway> economySupplier) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.permissions = Objects.requireNonNull(permissions, "permissions");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.economySupplier = economySupplier != null
                ? economySupplier
                : new Supplier<EconomyGateway>() {
                    @Override
                    public EconomyGateway get() {
                        return null;
                    }
                };
    }

    /**
     * Checks configured creation quotas and charges the applicable Vault or physical item fee.
     *
     * @param player acting player
     * @param kind entity type being created
     * @param existingLine target existing line (null when {@code kind == Kind.LINE})
     * @return immutable {@link ChargeDecision} with one-shot refund callback when charged
     */
    public ChargeDecision checkAndCharge(Player player, Kind kind, MetroLine existingLine) {
        if (player == null || kind == null) {
            return ChargeDecision.allow();
        }
        CreationConfig cfg = currentCreationConfig();
        if (!cfg.enabled()) {
            return ChargeDecision.allow();
        }

        // 1. Quota checks ALWAYS run before charging anything (bypassed by metro.admin).
        if (!permissions.isAdmin(player)) {
            if (kind == Kind.LINE && cfg.maxLinesPerPlayer() > 0) {
                int ownedLines = registry.countLinesCreatedBy(player.getUniqueId());
                if (ownedLines >= cfg.maxLinesPerPlayer()) {
                    return ChargeDecision.deny(LocalizedMessage.of(
                            "creation.limit.max-lines",
                            Integer.valueOf(cfg.maxLinesPerPlayer())));
                }
            }
            if (kind == Kind.STATION && existingLine != null && cfg.maxStationsPerLine() > 0) {
                int stationCount = registry.stations(existingLine.id()).size();
                if (stationCount >= cfg.maxStationsPerLine()) {
                    return ChargeDecision.deny(LocalizedMessage.of(
                            "creation.limit.max-stations",
                            existingLine.name(),
                            Integer.valueOf(cfg.maxStationsPerLine())));
                }
            }
        }

        // 2. Cost bypass for metro.create.free / metro.admin.
        if (permissions.hasFreeCreation(player)) {
            return ChargeDecision.allow();
        }

        double moneyCost = moneyCostFor(cfg, kind);
        int itemAmount = itemAmountFor(cfg, kind);

        // 3. Vault charge when enabled and money cost > 0.
        if (cfg.useVault() && Double.isFinite(moneyCost) && moneyCost > 0.0) {
            EconomyGateway economy = resolveActiveEconomy();
            if (economy != null) {
                ChargeDecision vaultDecision = tryChargeVault(economy, player, moneyCost);
                if (vaultDecision != null) {
                    return vaultDecision;
                }
            }
        }

        // 4. Physical item charge ONLY when creation.use-item is enabled (never silently falls back when false).
        if (cfg.useItem() && itemAmount > 0) {
            return chargePhysicalItem(player, cfg.itemMaterial(), itemAmount);
        }

        return ChargeDecision.allow();
    }

    /** Clears once-per-material invalid material warning tracking (safe to call on reload). */
    public void resetWarnings() {
        loggedInvalidMaterials.clear();
    }

    private ChargeDecision tryChargeVault(final EconomyGateway economy, final Player player, final double amount) {
        try {
            double balance = economy.getBalance(player);
            final String formatted = FareService.safeFormatMoney(economy, amount);
            if (!Double.isFinite(balance) || balance < amount) {
                return ChargeDecision.deny(LocalizedMessage.of("creation.insufficient-money", formatted));
            }
            if (!economy.withdraw(player, amount)) {
                return ChargeDecision.deny(LocalizedMessage.of("creation.payment-failed"));
            }
            messages.send(player, "creation.charged-money", formatted);
            return ChargeDecision.allow(new Runnable() {
                @Override
                public void run() {
                    boolean refunded = false;
                    try {
                        refunded = economy.deposit(player, amount);
                    } catch (Throwable ignored) {
                        // Logged below
                    }
                    if (refunded) {
                        messages.send(player, "creation.refunded-money", formatted);
                    } else {
                        messages.log(Level.WARNING, "creation.refund-money-failed", formatted, player.getName());
                    }
                }
            });
        } catch (Throwable t) {
            return null;
        }
    }

    private ChargeDecision chargePhysicalItem(final Player player, String materialName, final int required) {
        final Material material = FareService.resolveItemMaterial(materialName);
        if (material == null) {
            String raw = materialName == null ? "" : materialName;
            if (loggedInvalidMaterials.add(raw)) {
                messages.log(Level.WARNING, "creation.invalid-item-material", raw);
            }
            return ChargeDecision.allow();
        }
        final String displayName = FareService.formatMaterialName(material);
        PlayerInventory inventory = player.getInventory();
        int available = FareService.countMatchingVanillaItems(inventory, material);
        if (available < required) {
            return ChargeDecision.deny(LocalizedMessage.of(
                    "creation.insufficient-item",
                    Integer.valueOf(required),
                    displayName));
        }

        int removed = FareService.removeMatchingVanillaItems(inventory, material, required);
        if (removed < required) {
            if (removed > 0) {
                FareService.returnItemsToPlayer(player, material, removed);
            }
            return ChargeDecision.deny(LocalizedMessage.of(
                    "creation.insufficient-item",
                    Integer.valueOf(required),
                    displayName));
        }

        messages.send(player, "creation.charged-item", Integer.valueOf(required), displayName);
        return ChargeDecision.allow(new Runnable() {
            @Override
            public void run() {
                FareService.returnItemsToPlayer(player, material, required);
                messages.send(player, "creation.refunded-item", Integer.valueOf(required), displayName);
            }
        });
    }

    private EconomyGateway resolveActiveEconomy() {
        try {
            EconomyGateway economy = economySupplier.get();
            if (economy != null && economy.isAvailable()) {
                return economy;
            }
        } catch (Throwable ignored) {
            // Fall back to item charge cleanly.
        }
        return null;
    }

    private static double moneyCostFor(CreationConfig cfg, Kind kind) {
        switch (kind) {
            case LINE:
                return cfg.lineCost();
            case STATION:
                return cfg.stationCost();
            case ROUTER:
                return cfg.routerCost();
            default:
                return 0.0;
        }
    }

    private static int itemAmountFor(CreationConfig cfg, Kind kind) {
        switch (kind) {
            case LINE:
                return cfg.lineItemAmount();
            case STATION:
                return cfg.stationItemAmount();
            case ROUTER:
                return cfg.routerItemAmount();
            default:
                return 0;
        }
    }

    private CreationConfig currentCreationConfig() {
        MetroConfig cfg = configSupplier.get();
        return cfg != null ? cfg.creation() : CreationConfig.defaults();
    }

    /**
     * Immutable outcome of a creation quota/cost check with an atomic one-shot refund hook.
     */
    public static final class ChargeDecision {

        private static final ChargeDecision ALLOW_NO_REFUND = new ChargeDecision(true, null, null);

        private final boolean allowed;
        private final LocalizedMessage denialMessage;
        private final Runnable refundAction;
        private final AtomicBoolean refunded = new AtomicBoolean(false);

        private ChargeDecision(boolean allowed, LocalizedMessage denialMessage, Runnable refundAction) {
            this.allowed = allowed;
            this.denialMessage = denialMessage;
            this.refundAction = refundAction;
        }

        public static ChargeDecision allow() {
            return ALLOW_NO_REFUND;
        }

        public static ChargeDecision allow(Runnable refundAction) {
            if (refundAction == null) {
                return ALLOW_NO_REFUND;
            }
            return new ChargeDecision(true, null, refundAction);
        }

        public static ChargeDecision deny(LocalizedMessage denialMessage) {
            return new ChargeDecision(false, Objects.requireNonNull(denialMessage, "denialMessage"), null);
        }

        public boolean allowed() {
            return allowed;
        }

        public LocalizedMessage denialMessage() {
            return denialMessage;
        }

        /** Executes the refund callback at most once (safe to invoke unconditionally on failure). */
        public void refundOnce() {
            if (refundAction != null && refunded.compareAndSet(false, true)) {
                refundAction.run();
            }
        }
    }
}
