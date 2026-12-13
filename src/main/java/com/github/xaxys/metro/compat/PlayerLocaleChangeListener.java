package com.github.xaxys.metro.compat;

import java.util.Objects;
import java.util.UUID;
import java.util.function.BiConsumer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerLocaleChangeEvent;

/**
 * Isolated Bukkit listener for {@link PlayerLocaleChangeEvent} (MC 1.12+).
 *
 * <p>Kept in its own class and loaded reflectively by {@link LocaleCompat} only after confirming
 * {@code org.bukkit.event.player.PlayerLocaleChangeEvent} exists, so {@code WorldListener} and
 * {@code LocaleResolver} load cleanly on MC 1.11.2.</p>
 */
public final class PlayerLocaleChangeListener implements Listener {

    private final BiConsumer<UUID, String> onLocaleChange;

    public PlayerLocaleChangeListener(BiConsumer<UUID, String> onLocaleChange) {
        this.onLocaleChange = Objects.requireNonNull(onLocaleChange, "onLocaleChange");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerLocaleChange(PlayerLocaleChangeEvent event) {
        if (event == null || event.getPlayer() == null) {
            return;
        }
        onLocaleChange.accept(event.getPlayer().getUniqueId(), event.getLocale());
    }
}
