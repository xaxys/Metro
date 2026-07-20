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
import org.bukkit.event.vehicle.VehicleDestroyEvent;

public class VehicleDestroyListener implements Listener {

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onVehicleDestroy(VehicleDestroyEvent e) {
        Vehicle v = e.getVehicle();
        if (v instanceof Minecart) {
            // Check disabled world
            if (Config.DISABLE_WORLDS.contains(v.getWorld().getName())) return;

            Route route = Main.DB.getRoute(v.getUniqueId());
            if (route == null) return;

            Main.DB.delRoute(v.getUniqueId());
            v.remove();
            e.setCancelled(true);
            LogUtil.dbg("onVehicleDestroy");
        }
    }

}
