package com.github.xaxys.metro.integration.protection;

import java.util.Objects;

import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.plugin.PluginManager;

/**
 * Opt-in synthetic {@link BlockBreakEvent} fallback for unsupported protection plugins.
 * <p>
 * Strictly disabled by default ({@code integration.protection.generic-event-probe: false}) because
 * synthetic break events can trigger third-party loggers (CoreProtect) or anti-cheat checks.
 * Only probes {@link ProtectionAction#CREATE} and {@link ProtectionAction#DESTROY}, uses a
 * {@link ProbeBlockBreakEvent} marker subclass for listener detection, and guards against recursive
 * re-entry on the same thread.
 */
public final class GenericEventProbeHook implements ProtectionHook {

    public static final String HOOK_NAME = "GenericEventProbe";

    private static final ThreadLocal<Boolean> IN_PROBE = new ThreadLocal<Boolean>();

    /**
     * Marker subclass fired by {@link GenericEventProbeHook} so Metro listeners can recognize and
     * ignore synthetic probes via {@link ProtectionService#isSyntheticProbe(org.bukkit.event.Event)}.
     */
    public static final class ProbeBlockBreakEvent extends BlockBreakEvent {
        public ProbeBlockBreakEvent(Block theBlock, Player player) {
            super(theBlock, player);
        }
    }

    private final PluginManager pluginManager;

    public GenericEventProbeHook(PluginManager pluginManager) {
        this.pluginManager = Objects.requireNonNull(pluginManager, "pluginManager");
    }

    @Override
    public String name() {
        return HOOK_NAME;
    }

    @Override
    public String pluginName() {
        return null;
    }

    @Override
    public boolean allows(Player player, ProtectionAction action, Location location) {
        if (action != ProtectionAction.CREATE && action != ProtectionAction.DESTROY) {
            return true;
        }
        if (player == null || location == null || location.getWorld() == null) {
            return false;
        }
        Block block = location.getBlock();
        if (block == null) {
            return false;
        }
        if (Boolean.TRUE.equals(IN_PROBE.get())) {
            return true;
        }
        IN_PROBE.set(Boolean.TRUE);
        try {
            BlockBreakEvent probe = new ProbeBlockBreakEvent(block, player);
            pluginManager.callEvent(probe);
            return !probe.isCancelled();
        } finally {
            IN_PROBE.remove();
        }
    }
}
