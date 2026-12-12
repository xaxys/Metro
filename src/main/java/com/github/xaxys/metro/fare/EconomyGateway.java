package com.github.xaxys.metro.fare;

import org.bukkit.OfflinePlayer;

/**
 * Minimal economy abstraction decoupling {@link FareService} from Vault types so the plugin
 * remains loadable and testable when Vault is absent from the server classpath.
 */
public interface EconomyGateway {

    /** Returns {@code true} when the backing economy provider is active and ready. */
    boolean isAvailable();

    /** Returns the player's current balance. */
    double getBalance(OfflinePlayer player);

    /**
     * Withdraws {@code amount} from {@code player}.
     *
     * @return {@code true} if the withdrawal succeeded
     */
    boolean withdraw(OfflinePlayer player, double amount);

    /**
     * Deposits {@code amount} back to {@code player} (used for boarding refunds).
     *
     * @return {@code true} if the deposit succeeded
     */
    boolean deposit(OfflinePlayer player, double amount);

    /** Formats a currency amount using the economy provider's display convention. */
    String format(double amount);
}
