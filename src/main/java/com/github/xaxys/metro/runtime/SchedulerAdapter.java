package com.github.xaxys.metro.runtime;

import java.util.Objects;

import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Thin main-thread scheduling adapter so {@link CartService} guards against plugin-disabled
 * scheduling errors and remains deterministically testable without a live Bukkit server.
 */
public interface SchedulerAdapter {

    /** Cancellable handle returned by scheduled tasks. */
    interface ScheduledHandle {
        ScheduledHandle NO_OP = new ScheduledHandle() {
            @Override
            public void cancel() {
            }
        };

        void cancel();
    }

    /** @return true when scheduling new tasks is currently allowed (plugin enabled) */
    boolean isEnabled();

    /**
     * Schedules {@code task} to run on the main thread after {@code delayTicks}.
     * Returns {@link ScheduledHandle#NO_OP} when disabled.
     */
    ScheduledHandle runLater(long delayTicks, Runnable task);

    /**
     * Schedules {@code task} to run repeatedly on the main thread.
     * Returns {@link ScheduledHandle#NO_OP} when disabled.
     */
    ScheduledHandle runRepeating(long delayTicks, long periodTicks, Runnable task);

    /** Returns the default Bukkit implementation bound to {@code plugin}. */
    static SchedulerAdapter bukkit(Plugin plugin) {
        return new BukkitSchedulerAdapter(plugin);
    }

    final class BukkitSchedulerAdapter implements SchedulerAdapter {

        private final Plugin plugin;

        BukkitSchedulerAdapter(Plugin plugin) {
            this.plugin = Objects.requireNonNull(plugin, "plugin");
        }

        @Override
        public boolean isEnabled() {
            return plugin.isEnabled();
        }

        @Override
        public ScheduledHandle runLater(long delayTicks, Runnable task) {
            Objects.requireNonNull(task, "task");
            if (!plugin.isEnabled()) {
                return ScheduledHandle.NO_OP;
            }
            final BukkitTask bukkitTask = plugin.getServer().getScheduler()
                    .runTaskLater(plugin, task, Math.max(0L, delayTicks));
            return new BukkitScheduledHandle(bukkitTask);
        }

        @Override
        public ScheduledHandle runRepeating(long delayTicks, long periodTicks, Runnable task) {
            Objects.requireNonNull(task, "task");
            if (!plugin.isEnabled()) {
                return ScheduledHandle.NO_OP;
            }
            final BukkitTask bukkitTask = plugin.getServer().getScheduler()
                    .runTaskTimer(plugin, task, Math.max(0L, delayTicks), Math.max(1L, periodTicks));
            return new BukkitScheduledHandle(bukkitTask);
        }

        private static final class BukkitScheduledHandle implements ScheduledHandle {
            private final BukkitTask task;

            private BukkitScheduledHandle(BukkitTask task) {
                this.task = task;
            }

            @Override
            public void cancel() {
                task.cancel();
            }
        }
    }
}
