package com.github.xaxys.metro.listener;

import com.github.xaxys.metro.Main;
import com.github.xaxys.metro.config.Config;
import com.github.xaxys.metro.data.MetroLine;
import com.github.xaxys.metro.data.MetroStation;
import com.github.xaxys.metro.data.MetroStationV1;
import com.github.xaxys.metro.util.LogUtil;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

public class PlayerInteractListener implements Listener {

    @EventHandler(priority = EventPriority.NORMAL)
    public void onPlayerInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock().getBlockData() instanceof WallSign) {
            // Check disabled world
            if (Config.DISABLE_WORLDS.contains(e.getPlayer().getWorld().getName())) return;

            MetroStation station = Main.DB.getStation(e.getClickedBlock().getLocation());
            if (station == null) return;
            e.setCancelled(true);

            // Check permission
            if (!e.getPlayer().hasPermission(Main.PERM_USE)) {
                LogUtil.msg(e.getPlayer(), Config.MSG_NO_PERM);
                return;
            }
            if (e.getItem() == null || e.getPlayer().isSneaking()) {
                if (!station.spawnCart()) {
                    LogUtil.msg(e.getPlayer(), "Please clean the last minecart first.");
                }
            } else {
                MetroLine line = station.getLine();
                int self = station.getIndex();
                int idx = station.getDestination().getIndex();
                idx = (idx + 1) % line.stationSize();
                if (line.getMode() == MetroLine.LineMode.OneWay && idx < self) idx = self;
                MetroStation dest = Main.DB.getStation(line.getStationPos(idx).toLocation());
                station.setDestination(dest);
            }
        }
    }

}
