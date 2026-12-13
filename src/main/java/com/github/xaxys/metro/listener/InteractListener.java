package com.github.xaxys.metro.listener;

import java.util.Objects;
import java.util.function.Supplier;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.runtime.CartService;
import com.github.xaxys.metro.service.MetroService;
import com.github.xaxys.metro.service.ProtectionGateway;
import com.github.xaxys.metro.state.MetroRegistry;

/**
 * Hardened Bukkit {@link PlayerInteractEvent} listener for Metro platform and router signs.
 *
 * <p>Interaction semantics (spec 4):
 * <ul>
 *   <li>Main hand right-click on a registered router sign cancels the event to prevent MC 1.20+
 *       in-game editing.</li>
 *   <li>Main hand right-click on a registered platform sign cancels the event, checks
 *       {@code metro.use} and {@link ProtectionGateway.Action#USE}, then:
 *       <ul>
 *         <li>Empty hand OR sneaking (even while holding an item) spawns a cart.</li>
 *         <li>Holding a non-air item while NOT sneaking cycles the destination forward.</li>
 *       </ul>
 *   </li>
 * </ul>
 * </p>
 */
public final class InteractListener implements Listener {

    private final MetroService metroService;
    private final CartService cartService;
    private final MetroRegistry registry;
    private final Supplier<MetroConfig> configSupplier;
    private final MessageService messages;

    public InteractListener(
            MetroService metroService,
            CartService cartService,
            MetroRegistry registry,
            Supplier<MetroConfig> configSupplier,
            MessageService messages) {
        this.metroService = Objects.requireNonNull(metroService, "metroService");
        this.cartService = Objects.requireNonNull(cartService, "cartService");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.messages = Objects.requireNonNull(messages, "messages");
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Block clicked = event.getClickedBlock();
        if (clicked == null) {
            return;
        }
        World world = clicked.getWorld();
        if (world == null || currentConfig().isWorldDisabled(world.getName())) {
            return;
        }

        BlockPos pos = new BlockPos(world.getUID(), clicked.getX(), clicked.getY(), clicked.getZ());

        // Prevent MC 1.20+ edit screen and off-hand dye/glow-ink/block actions on registered signs.
        boolean isRouter = registry.routerAtSign(pos) != null;
        MetroPlatform platform = isRouter ? null : registry.platformAtSign(pos);
        if (!isRouter && platform == null) {
            return;
        }

        event.setCancelled(true);
        if (isRouter || event.getHand() != EquipmentSlot.HAND) {
            return;
        }

        Player player = event.getPlayer();
        if (!player.hasPermission(CartService.PERM_USE)) {
            messages.send(player, "common.no-permission");
            return;
        }

        if (!metroService.protectionGateway().allows(player, ProtectionGateway.Action.USE, clicked.getLocation())) {
            messages.send(player, "integration.protection.denied-use");
            return;
        }

        ItemStack item = event.getItem();
        boolean emptyHand = item == null || item.getType() == Material.AIR;
        if (emptyHand || player.isSneaking()) {
            cartService.spawnAtPlatform(player, platform);
        } else {
            metroService.cycleDestination(player, pos);
        }
    }

    private MetroConfig currentConfig() {
        MetroConfig config = configSupplier.get();
        return config != null ? config : MetroConfig.defaults();
    }
}
