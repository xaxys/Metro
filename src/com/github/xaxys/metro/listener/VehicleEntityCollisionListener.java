package com.github.xaxys.metro.listener;

import com.github.xaxys.metro.Main;
import com.github.xaxys.metro.config.Config;
import com.github.xaxys.metro.data.Route;
import com.github.xaxys.metro.util.LogUtil;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Vehicle;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.vehicle.VehicleEntityCollisionEvent;

public class VehicleEntityCollisionListener implements Listener {

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onVehicleCollision(VehicleEntityCollisionEvent e) {
        Vehicle v = e.getVehicle();
        if (!(v instanceof Minecart)) return;

        // Except: disabled world
        if (Config.DISABLE_WORLDS.contains(v.getWorld().getName())) return;

        // Except: non-metro cart
        Route route = Main.DB.getRoute(v.getUniqueId());
        if (route == null) return;

        // Except: empty cart should be able to be collided
        if (v.getPassengers().isEmpty()) return;

        e.setCancelled(true);
        LogUtil.dbg("onVehicleCollision");
    }

}
