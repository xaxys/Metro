package com.github.xaxys.metro.listener;

import com.github.xaxys.metro.Main;
import com.github.xaxys.metro.config.Config;
import com.github.xaxys.metro.data.MetroRouter;
import com.github.xaxys.metro.data.MetroStation;
import com.github.xaxys.metro.util.LogUtil;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPhysicsEvent;

public class BlockPhysicsListener implements Listener {

    private static final BlockFace[] ADJACENT_FACES = new BlockFace[] {
			BlockFace.SELF,
            BlockFace.NORTH,
            BlockFace.EAST,
            BlockFace.SOUTH,
            BlockFace.WEST
    };

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockPhysics(BlockPhysicsEvent e) {
        // Check disabled world
        if (Config.DISABLE_WORLDS.contains(e.getBlock().getWorld().getName())) return;

        // Since Minecraft 1.20, the physics event may be fired for a block
        // adjacent to the wall sign instead of the sign itself.
        for (BlockFace face : ADJACENT_FACES) {
            Block b = e.getBlock().getRelative(face);
            if (b.getBlockData() instanceof WallSign) {
                WallSign sign = (WallSign) b.getBlockData();
                MetroStation station = Main.DB.getStation(b.getLocation());
                MetroRouter router = Main.DB.getRouter(b.getLocation());

                if (station == null && router == null) continue;

                Block backBlock = b.getRelative(sign.getFacing().getOppositeFace());
                if (!backBlock.getType().isSolid()) {
                    // Avoid firing another physics event recursively.
                    backBlock.setType(Material.STONE, false);
                }
                e.setCancelled(true);
                LogUtil.dbg("cancelSignPhysics");
                break;
            }
        }
    }

}
