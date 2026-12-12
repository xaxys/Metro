package com.github.xaxys.metro.integration.worldedit;

/**
 * Abstraction for scheduling a task onto the Bukkit main thread.
 */
@FunctionalInterface
public interface MainThreadScheduler {

    /**
     * Schedules {@code task} to run on the server main thread on the next tick.
     */
    void runOnMainThread(Runnable task);
}
