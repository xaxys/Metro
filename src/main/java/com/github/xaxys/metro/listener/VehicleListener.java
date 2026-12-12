package com.github.xaxys.metro.listener;

import java.util.Objects;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.vehicle.VehicleEntityCollisionEvent;
import org.bukkit.event.vehicle.VehicleExitEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;

import com.github.xaxys.metro.runtime.CartService;

/**
 * Hardened Bukkit vehicle listener forwarding minecart lifecycle and physics events to
 * {@link CartService}.
 *
 * <p>Note: {@link #onVehicleExit(VehicleExitEvent)} runs at {@link EventPriority#MONITOR} and
 * never cancels the event so protection plugins (such as Residence {@code leaveVehicle()}) can
 * eject riders cleanly.</p>
 */
public final class VehicleListener implements Listener {

    private final CartService cartService;

    public VehicleListener(CartService cartService) {
        this.cartService = Objects.requireNonNull(cartService, "cartService");
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onVehicleEnter(VehicleEnterEvent event) {
        cartService.onVehicleEnter(event);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onVehicleMove(VehicleMoveEvent event) {
        cartService.onVehicleMove(event);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVehicleExit(VehicleExitEvent event) {
        cartService.onVehicleExit(event);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onVehicleDestroy(VehicleDestroyEvent event) {
        cartService.onVehicleDestroy(event);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onVehicleEntityCollision(VehicleEntityCollisionEvent event) {
        cartService.onVehicleEntityCollision(event);
    }
}
