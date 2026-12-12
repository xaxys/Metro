package com.github.xaxys.metro.listener;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerLocaleChangeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;

import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.LocaleResolver;
import com.github.xaxys.metro.runtime.CartService;
import com.github.xaxys.metro.service.MetroService;

/**
 * Hardened world and player session listener coordinating chunk-load sign reconciliation,
 * orphan {@code metro_cart} cleanup, client locale caching, and player-quit trip cleanup.
 */
public final class WorldListener implements Listener {

    private final MetroService metroService;
    private final CartService cartService;
    private final LocaleResolver localeResolver;
    private final Supplier<MetroConfig> configSupplier;

    public WorldListener(
            MetroService metroService,
            CartService cartService,
            LocaleResolver localeResolver,
            Supplier<MetroConfig> configSupplier) {
        this.metroService = Objects.requireNonNull(metroService, "metroService");
        this.cartService = Objects.requireNonNull(cartService, "cartService");
        this.localeResolver = Objects.requireNonNull(localeResolver, "localeResolver");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkLoad(ChunkLoadEvent event) {
        Chunk chunk = event.getChunk();
        if (chunk == null) {
            return;
        }
        World world = chunk.getWorld();
        if (world == null || currentConfig().isWorldDisabled(world.getName())) {
            return;
        }
        metroService.reconcileChunk(world.getUID(), chunk.getX(), chunk.getZ());
        cartService.cleanupOrphanCartsInChunk(chunk);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerLocaleChange(PlayerLocaleChangeEvent event) {
        if (event.getPlayer() == null) {
            return;
        }
        localeResolver.remember(event.getPlayer().getUniqueId(), event.getLocale());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        if (event.getPlayer() == null) {
            return;
        }
        UUID playerId = event.getPlayer().getUniqueId();
        localeResolver.forget(playerId);
        cartService.handlePlayerQuit(playerId);
    }

    private MetroConfig currentConfig() {
        MetroConfig config = configSupplier.get();
        return config != null ? config : MetroConfig.defaults();
    }
}
