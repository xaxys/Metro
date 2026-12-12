package com.github.xaxys.metro.runtime;

import java.util.UUID;

/**
 * Lifecycle callback hook for platform-level cart events.
 *
 * <p>Allows Phase-2 features (such as {@code [Metro:gate]} sliding screen doors and
 * {@code [Metro:signal]} redstone levers) to react to waiting, departing, arriving, and cleared
 * carts with zero coupling to {@link CartService}. Passing intermediate stations never triggers
 * these callbacks.</p>
 */
public interface PlatformActivityListener {

    /** Called when a newly spawned cart begins waiting at {@code platformId}. */
    default void onCartWaiting(UUID platformId) {
    }

    /** Called when a waiting cart departs from {@code platformId} with a rider. */
    default void onCartDeparted(UUID platformId) {
    }

    /** Called when a cart stops upon arriving at its destination {@code platformId}. */
    default void onCartArrived(UUID platformId) {
    }

    /**
     * Called when a waiting or arrived cart is removed or exited at {@code platformId}, leaving
     * the platform clear.
     */
    default void onCartCleared(UUID platformId) {
    }
}
