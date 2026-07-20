package com.github.xaxys.metro.listener;

import com.github.xaxys.metro.Main;
import com.github.xaxys.metro.config.Config;
import com.github.xaxys.metro.data.Route;
import com.github.xaxys.metro.util.LogUtil;
import org.bukkit.Bukkit;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Vehicle;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.vehicle.VehicleExitEvent;

public class VehicleExitListener implements Listener {

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onVehicleExit(VehicleExitEvent e) {
        Vehicle v = e.getVehicle();
        if (v instanceof Minecart) {
            // Check disabled world
            if (Config.DISABLE_WORLDS.contains(v.getWorld().getName())) return;

            Route route = Main.DB.getRoute(v.getUniqueId());
            if (route == null) return;

            Main.DB.delRoute(v.getUniqueId());
            // Remove minecart on the next tick to avoid player falling
            Bukkit.getScheduler().runTask(Main.plugin, v::remove);
            LogUtil.dbg("onVehicleExit");
        }
    }

}
