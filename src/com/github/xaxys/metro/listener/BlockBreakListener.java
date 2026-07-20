package com.github.xaxys.metro.listener;

import com.github.xaxys.metro.Main;
import com.github.xaxys.metro.config.Config;
import com.github.xaxys.metro.data.MetroRouter;
import com.github.xaxys.metro.data.MetroStation;
import com.github.xaxys.metro.data.MetroStationV1;
import com.github.xaxys.metro.util.LogUtil;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;

public class BlockBreakListener implements Listener {

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent e) {
        if (e.getBlock().getBlockData() instanceof WallSign) {
            // Check disabled world
            if (Config.DISABLE_WORLDS.contains(e.getBlock().getWorld().getName())) return;

            MetroStation station = Main.DB.getStation(e.getBlock().getLocation());
            MetroRouter router = Main.DB.getRouter(e.getBlock().getLocation());
            if (station == null && router == null) return;

            // Check permission
            if (!e.getPlayer().hasPermission(Main.PERM_CREATE)) {
                e.setCancelled(true);
                LogUtil.msg(e.getPlayer(), Config.MSG_NO_PERM);
                return;
            }
            if (station != null) {
                Main.DB.delStation(station);
                LogUtil.msg(e.getPlayer(), "MetroStation Removed!");
            }
            if (router != null) {
                Main.DB.delRouter(router);
                LogUtil.msg(e.getPlayer(), "MetroRouter Removed!");
            }
        }
    }

}
