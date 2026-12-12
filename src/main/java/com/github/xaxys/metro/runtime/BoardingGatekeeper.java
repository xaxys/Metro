package com.github.xaxys.metro.runtime;

import org.bukkit.entity.Player;

import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroStation;

/**
 * Optional pre-spawn extension hook invoked right before a Metro cart is spawned at a platform.
 *
 * <p>Allows Phase-2 features (such as boarding fares or access gates) to validate and charge a
 * rider without coupling {@link CartService} or listeners to those subsystems. If cart spawning
 * or auto-boarding subsequently fails, {@link BoardingDecision#refundOnce()} is invoked.</p>
 */
@FunctionalInterface
public interface BoardingGatekeeper {

    /** Default gatekeeper that unconditionally allows boarding. */
    BoardingGatekeeper NO_OP = new BoardingGatekeeper() {
        @Override
        public BoardingDecision beforeSpawn(
                Player player,
                MetroLine line,
                MetroStation origin,
                MetroPlatform platform,
                MetroStation destination) {
            return BoardingDecision.allow();
        }
    };

    /**
     * Evaluates whether {@code player} may spawn a cart from {@code platform} to {@code destination}.
     * Must be called on the main thread.
     *
     * @param player rider requesting a cart
     * @param line line being ridden
     * @param origin origin station
     * @param platform origin platform
     * @param destination resolved destination station
     * @return non-null boarding decision
     */
    BoardingDecision beforeSpawn(
            Player player,
            MetroLine line,
            MetroStation origin,
            MetroPlatform platform,
            MetroStation destination);
}
