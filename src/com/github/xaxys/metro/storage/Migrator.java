package com.github.xaxys.metro.storage;

import com.github.xaxys.metro.data.Direction;
import com.github.xaxys.metro.data.MetroStationV1;
import com.github.xaxys.metro.data.MetroStationV2;
import com.github.xaxys.metro.util.LogUtil;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.WallSign;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;

public class Migrator {

    private static final SimpleDateFormat suffixFormat = new SimpleDateFormat("yyyy_MM_dd_HH_mm_ss");

    public static boolean migrateV1toV2(String pathV1, String pathV2) {
        if (pathV1 == null || pathV2 == null) return false;

        File fileV1 = new File(pathV1);
        if (!fileV1.exists()) return false;

        DataBaseV1 dataBaseV1 = DataBaseV1.readDB(pathV1);
        if (dataBaseV1 == null) return false;

        DataBaseV2 dataBaseV2 = new DataBaseV2(pathV2);
        dataBaseV2.open();

        try {
            // migrate data
            dataBaseV1.MetroMap.forEach((name, line) -> {
                for (int i = 0; i < line.size(); i++) {
                    MetroStationV1 old = line.get(i);
                    Block block = old.Pos.toLocation().getBlock();
                    Direction facing;
                    if (!(block.getBlockData() instanceof WallSign sign)) {
                        LogUtil.err("MigrateV1toV2", String.format("Station %s of line %s at %s is not a wall sign, skip", old.Name, old.LineName, old.Pos));
                        continue;
                    } else {
                        facing = Direction.parse(sign.getFacing());
                    }

                    Direction dire = switch (old.IncDire) {
                        case NORTH -> Direction.SOUTH;
                        case SOUTH -> Direction.NORTH;
                        case EAST -> Direction.WEST;
                        case WEST -> Direction.EAST;
                    };
                    MetroStationV2 neo = new MetroStationV2(old.LineName, old.Name, facing, dire, old.Pos, old.Pos);
                    dataBaseV2.addStation(neo, i);
                }
                dataBaseV2.setMode(name, line.getMode());
                dataBaseV2.setSpeed(name, line.getSpeed());
            });
        } catch (Exception e) {
            e.printStackTrace();
            LogUtil.err("MigrateV1toV2", "Failed to migrate data, please reload the plugin to try again");
            return false;
        } finally {
            dataBaseV2.close();
        }

        // rename old file
        String newPathV1 = pathV1 + ".upgraded_at_" + suffixFormat.format(new Date());
        fileV1.renameTo(new File(newPathV1));

        return true;
    }
}
