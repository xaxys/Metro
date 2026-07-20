package com.github.xaxys.metro.listener;

import com.github.xaxys.metro.Main;
import com.github.xaxys.metro.config.Config;
import com.github.xaxys.metro.data.*;
import com.github.xaxys.metro.util.BlockUtil;
import com.github.xaxys.metro.util.LogUtil;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.SignChangeEvent;

public class SignChangeListener implements Listener {
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSignChange(SignChangeEvent e) {
        if (e.getBlock().getBlockData() instanceof WallSign sign) {
            // Check disabled world
            if (Config.DISABLE_WORLDS.contains(e.getBlock().getWorld().getName())) return;

            Block signBlock = e.getBlock();

            // Check sign type
            if (e.getLine(0).equalsIgnoreCase("[metro]")) {
                // Check permission
                if (!e.getPlayer().hasPermission(Main.PERM_CREATE)) {
                    LogUtil.msg(e.getPlayer(), Config.MSG_NO_PERM);
                    return;
                }

                e.setCancelled(true);

                // Row 0
                BlockUtil.setSign(e.getBlock(), Config.ERROR);

                // Row 1
                String lineName = e.getLine(1);
                if (lineName.isEmpty()) {
                    LogUtil.msg(e.getPlayer(), "MetroLine is empty on row 1!");
                    return;
                }
                if (lineName.contains(" ")) {
                    LogUtil.msg(e.getPlayer(), "MetroLine can't contain space on row 1!");
                    return;
                }

                // Row 3
                String stationName = e.getLine(3);
                if (stationName.isEmpty()) {
                    LogUtil.msg(e.getPlayer(), "StationName is empty on row 3!");
                    return;
                }

                // Row 2
                Rule rule = Rule.parse(e.getBlock().getLocation(), 2, e.getLine(2));
                if (rule == null) {
                    LogUtil.msg(e.getPlayer(), "Invalid Format on row 2!");
                    return;
                }
                Integer stationIdx = rule.getExact();
                if (stationIdx == null) {
                    LogUtil.msg(e.getPlayer(), "Invalid StationIndex on row 2!");
                    return;
                }
                Direction dir = rule.getDirection();
                Direction facing = Direction.parse(sign.getFacing());
                Position pos = new Position(signBlock.getLocation());

                MetroStation s = new MetroStationV2(lineName, stationName, facing, dir, pos, pos);

                if (!s.setDirection(dir.toShortString())) {
                    LogUtil.msg(e.getPlayer(), "Invalid Direction on row 2!");
                    return;
                }

                Main.DB.addStation(s, stationIdx);
                LogUtil.msg(e.getPlayer(), "MetroStation Created");

            } else if (e.getLine(0).equalsIgnoreCase("[metro:router]")) {
                // Check permission
                if (!e.getPlayer().hasPermission(Main.PERM_CREATE)) {
                    LogUtil.msg(e.getPlayer(), Config.MSG_NO_PERM);
                    return;
                }
                e.setCancelled(true);

                // Row 0
                BlockUtil.setSign(e.getBlock(), Config.ERROR);

                // Row 1
                String lineName = e.getLine(1);
                if (lineName.isEmpty()) {
                    LogUtil.msg(e.getPlayer(), "MetroLine is empty on row 1!");
                    return;
                }
                if (lineName.contains(" ")) {
                    LogUtil.msg(e.getPlayer(), "MetroLine can't contain space on row 1!");
                    return;
                }
                if (Main.DB.getLine(lineName) == null) {
                    LogUtil.msg(e.getPlayer(), String.format("MetroLine %s not found!", lineName));
                    return;
                }

                // Row 2-3
                Rule[] rules = new Rule[2];
                for (int i = 2; i < 4; i++) {
                    Rule rule = Rule.parse(signBlock.getLocation(), i, e.getLine(i));
                    if (rule == null) {
                        LogUtil.msg(e.getPlayer(), "Invalid rule on row " + i);
                        return;
                    }
                    rules[i - 2] = rule;
                }

                Position signPos = new Position(signBlock.getLocation());
                Direction signFacing = Direction.parse(sign.getFacing());

                MetroRouter router = new MetroRouter(lineName, signPos, signFacing);
                router.addRule(rules[0]);
                router.addRule(rules[1]);
                Main.DB.addRouter(router);

                BlockUtil.setSign(e.getBlock(), new String[] {
                        Config.TITLE,
                        lineName,
                        rules[0].toString(),
                        rules[1].toString(),
                });
                LogUtil.msg(e.getPlayer(), "Router created");
            }
        }
    }
}
