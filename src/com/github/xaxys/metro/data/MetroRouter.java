package com.github.xaxys.metro.data;

import com.github.xaxys.metro.config.Config;
import com.github.xaxys.metro.util.BlockUtil;
import com.github.xaxys.metro.util.LogUtil;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.WallSign;

import java.io.Serializable;
import java.util.ArrayList;

public class MetroRouter implements Serializable {
    // v1.5.0
    private static final long serialVersionUID = 933823931758620843L;

    private final ArrayList<Rule> rules;
    private final String lineName;
    private final Position position;
    private final Direction facing;

    public transient MetroLine line;

    public MetroRouter(String lineName, Position position, Direction facing) {
        this.lineName = lineName;
        this.facing = facing;
        this.position = position;
        this.rules = new ArrayList<>();
    }

    public void onLoad(MetroLine line) {
        this.line = line;
        repair();
    }

    public void onFlush() {

    }

    public String getLineName() {
        return lineName;
    }

    public Direction getFacing() {
        return facing;
    }

    public Position getPosition() {
        return position;
    }

    public void addRule(Rule rule) {
        rules.add(rule);
    }

    public boolean delRule(Rule rule) {
        return rules.remove(rule);
    }

    public void delRuleAt(Location loc) {
        rules.forEach(rule -> {
            Position pos = new Position(loc);
            if (rule.getPosition().equals(pos)) rules.remove(rule);
        });
    }

    public void onAddStation(int index) {
        rules.forEach(rule -> rule.addAt(index));
    }

    public void onDelStation(int index) {
        rules.forEach(rule -> rule.delAt(index));
    }

    public Direction matchDirection(int value) {
        for (Rule rule : rules) {
            if (rule.isMatch(value)) return rule.getDirection();
        }
        return Direction.NONE;
    }

    public void repair() {
        Block b = position.toLocation().getBlock();
        if (!(b.getBlockData() instanceof WallSign)) {
            b.setType(Material.OAK_WALL_SIGN);
            LogUtil.err("checkRouter", String.format("Fixed invalid router without a wall sign: [%s] at %s", lineName, position));
        }

        WallSign sign = (WallSign) b.getBlockData();
        sign.setFacing(facing.toBlockFace());
        b.setBlockData(sign);

        BlockUtil.setSign(b, new String[] {
                Config.TITLE,
                lineName,
                "",
                "",
        });

        rules.forEach(Rule::update);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        for (Rule rule : rules) {
            sb.append(rule.toString()).append(";");
        }
        if (sb.length() > 0) sb.deleteCharAt(sb.length() - 1);
        return sb.toString();
    }
}
