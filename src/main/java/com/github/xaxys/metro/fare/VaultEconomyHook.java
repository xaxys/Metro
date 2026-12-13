package com.github.xaxys.metro.fare;

import java.util.Locale;
import java.util.Objects;

import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicesManager;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;

/**
 * Strictly isolated Vault economy bridge.
 *
 * <p>This is the only class in Metro referencing {@code net.milkbowl.vault.*} and MUST only be
 * loaded after confirming {@code server.getPluginManager().isPluginEnabled("Vault")}. Every Vault
 * call catches {@link Throwable} (including {@link LinkageError}) so binary incompatibilities or
 * broken economy providers degrade gracefully to physical item fares.</p>
 */
public final class VaultEconomyHook implements EconomyGateway {

    private final Economy economy;
    private volatile boolean broken;

    private VaultEconomyHook(Economy economy) {
        this.economy = Objects.requireNonNull(economy, "economy");
    }

    /**
     * Resolves an active Vault {@link Economy} provider from Bukkit's {@link ServicesManager},
     * catching any {@link Throwable} (including {@link LinkageError}) and returning {@code null}.
     *
     * @param server Bukkit server instance
     * @return an active hook, or {@code null} if unavailable or incompatible
     */
    public static VaultEconomyHook create(Server server) {
        try {
            return createOrThrow(server);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Resolves an active Vault {@link Economy} provider while letting linkage/provider failures
     * propagate so {@link FareService} can log and disable the Vault hook once.
     */
    public static VaultEconomyHook createOrThrow(Server server) {
        if (server == null) {
            return null;
        }
        ServicesManager services = server.getServicesManager();
        if (services == null) {
            return null;
        }
        RegisteredServiceProvider<Economy> registration = services.getRegistration(Economy.class);
        if (registration == null) {
            return null;
        }
        Economy provider = registration.getProvider();
        if (provider == null || !provider.isEnabled()) {
            return null;
        }
        return new VaultEconomyHook(provider);
    }

    @Override
    public boolean isAvailable() {
        if (broken) {
            return false;
        }
        try {
            return economy.isEnabled();
        } catch (Throwable t) {
            broken = true;
            return false;
        }
    }

    @Override
    public double getBalance(OfflinePlayer player) {
        if (broken || player == null) {
            return 0.0;
        }
        try {
            double balance = economy.getBalance(player);
            return Double.isFinite(balance) ? balance : 0.0;
        } catch (Throwable t) {
            broken = true;
            throw new EconomyLinkException("vault.getBalance", t);
        }
    }

    /**
     * Withdraws {@code amount} from {@code player} through Vault, falling back to the legacy
     * name-based overload if the provider does not support {@link OfflinePlayer} withdrawals.
     *
     * @param player target player
     * @param amount non-negative amount to charge
     * @return {@code true} if the transaction succeeded
     */
    public boolean withdrawPlayer(OfflinePlayer player, double amount) {
        if (broken || player == null || !Double.isFinite(amount) || amount < 0.0) {
            return false;
        }
        try {
            EconomyResponse response = economy.withdrawPlayer(player, amount);
            if (response != null && response.transactionSuccess()) {
                return true;
            }
            return withdrawByNameFallback(player, amount);
        } catch (AbstractMethodError | NoSuchMethodError | RuntimeException e) {
            return withdrawByNameFallback(player, amount);
        } catch (Throwable t) {
            broken = true;
            throw new EconomyLinkException("vault.withdrawPlayer", t);
        }
    }

    @SuppressWarnings("deprecation")
    private boolean withdrawByNameFallback(OfflinePlayer player, double amount) {
        String name = player.getName();
        if (name == null || name.isEmpty()) {
            return false;
        }
        try {
            EconomyResponse fallback = economy.withdrawPlayer(name, amount);
            return fallback != null && fallback.transactionSuccess();
        } catch (RuntimeException e) {
            return false;
        } catch (Throwable t) {
            broken = true;
            throw new EconomyLinkException("vault.withdrawPlayer", t);
        }
    }

    /**
     * Deposits {@code amount} into {@code player}'s account through Vault, falling back to the
     * legacy name-based overload if the provider does not support {@link OfflinePlayer} deposits.
     *
     * @param player target player
     * @param amount non-negative amount to deposit
     * @return {@code true} if the transaction succeeded
     */
    public boolean depositPlayer(OfflinePlayer player, double amount) {
        if (broken || player == null || !Double.isFinite(amount) || amount < 0.0) {
            return false;
        }
        try {
            EconomyResponse response = economy.depositPlayer(player, amount);
            if (response != null && response.transactionSuccess()) {
                return true;
            }
            return depositByNameFallback(player, amount);
        } catch (AbstractMethodError | NoSuchMethodError | RuntimeException e) {
            return depositByNameFallback(player, amount);
        } catch (Throwable t) {
            broken = true;
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    private boolean depositByNameFallback(OfflinePlayer player, double amount) {
        String name = player.getName();
        if (name == null || name.isEmpty()) {
            return false;
        }
        try {
            EconomyResponse fallback = economy.depositPlayer(name, amount);
            return fallback != null && fallback.transactionSuccess();
        } catch (RuntimeException e) {
            return false;
        } catch (Throwable t) {
            broken = true;
            return false;
        }
    }

    @Override
    public boolean withdraw(OfflinePlayer player, double amount) {
        return withdrawPlayer(player, amount);
    }

    @Override
    public boolean deposit(OfflinePlayer player, double amount) {
        return depositPlayer(player, amount);
    }

    @Override
    public String format(double amount) {
        if (!broken) {
            try {
                String formatted = economy.format(amount);
                if (formatted != null && !formatted.trim().isEmpty()) {
                    return formatted;
                }
            } catch (Throwable t) {
                broken = true;
            }
        }
        return formatFallback(amount);
    }

    static String formatFallback(double amount) {
        if (!Double.isFinite(amount) || amount <= 0.0) {
            return "0";
        }
        double roundedWhole = Math.rint(amount);
        if (Math.abs(amount - roundedWhole) < 1.0e-9 && roundedWhole <= Long.MAX_VALUE) {
            return String.format(Locale.ROOT, "%1$d", Long.valueOf((long) roundedWhole));
        }
        return String.format(Locale.ROOT, "%1$.2f", Double.valueOf(amount));
    }

    /**
     * Internal unchecked marker indicating Vault failed with a linkage or provider error so
     * {@link FareService} can disable the broken Vault hook and fall back to item fares.
     */
    static final class EconomyLinkException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        EconomyLinkException(String operationKey, Throwable cause) {
            super(operationKey, cause);
        }
    }
}
