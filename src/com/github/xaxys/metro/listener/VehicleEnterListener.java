package com.github.xaxys.metro.listener;

import com.github.xaxys.metro.Main;
import com.github.xaxys.metro.config.Config;
import com.github.xaxys.metro.data.Direction;
import com.github.xaxys.metro.data.MetroLine;
import com.github.xaxys.metro.data.Route;
import com.github.xaxys.metro.util.LogUtil;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.entity.Vehicle;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.util.Vector;

public class VehicleEnterListener implements Listener {

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onVehicleEnter(VehicleEnterEvent e) {
        Vehicle v = e.getVehicle();
        if (v instanceof Minecart) {
            // Check disabled world
            if (Config.DISABLE_WORLDS.contains(v.getWorld().getName())) return;

            Route route = Main.DB.getRoute(v.getUniqueId());
            if (route == null) return;

            // Check permission
            if (e.getEntered() instanceof Player) {
                Player player = (Player) e.getEntered();
                if (!player.hasPermission(Main.PERM_USE)) {
                    e.setCancelled(true);
                    LogUtil.msg(player, Config.MSG_NO_PERM);
                    return;
                }
            }

            route.Start = true;
            Direction direction = route.Orig.getDirection();
            Vector velocity = direction.toVector();
            if (route.Orig.getLine().getMode() != MetroLine.LineMode.Loop) {
                velocity.multiply(Integer.compare(route.Dest.getIndex(), route.Orig.getIndex()));
            }
            v.setVelocity(direction.toVector());
            LogUtil.dbg("onVehicleEnter");
        }
    }

}
