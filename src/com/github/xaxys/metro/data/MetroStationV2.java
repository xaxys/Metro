package com.github.xaxys.metro.data;

import com.github.xaxys.metro.Main;
import com.github.xaxys.metro.config.Config;
import com.github.xaxys.metro.util.BlockUtil;
import com.github.xaxys.metro.util.LogUtil;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Minecart;

import java.util.function.Function;

public class MetroStationV2 implements MetroStation {

	// v1.5.0
	private static final long serialVersionUID = -6390181463722350211L;
	
	public String lineName;
	public String name;
	public Direction direction;
	public Direction facing;
	public Position position;
	public Position destinationPosition; // update on flush only

	public transient MetroLine line;
	public transient MetroStation destination;
	public transient Route lastRoute;

	public MetroStationV2(String lineName, String name, Direction facing, Direction direction, Position position, Position destinationPosition) {
		this.lineName = lineName;
		this.name = name;
		this.direction = direction;
		this.facing = facing;
		this.position = position;
		this.destinationPosition = destinationPosition;
	}

	@Override
	public String getLineName() {
		return lineName;
	}

	@Override
	public String getName() {
		return name;
	}

	@Override
	public Direction getDirection() {
		return direction;
	}

	@Override
	public Position getPosition() {
		return position;
	}

	@Override
	public MetroLine getLine() {
		return line;
	}

	@Override
	public MetroStation getDestination() {
		return destination;
	}

	@Override
	public void onLoad(MetroLine line, Function<Position, MetroStation> stationGetter) {
		this.line = line;
		this.destination = stationGetter.apply(destinationPosition);
		LogUtil.dbg("Loading station " + getName() + " on line " + getLineName() + " with destination " + destination);
		repair();
	}

	@Override
	public void onFlush() {
		// update index of destination
		destinationPosition = destination.getPosition();
	}

	@Override
	public boolean equals(Object b) {
		if (b instanceof MetroStationV2 s) {
			return lineName.equals(s.lineName) && name.equals(s.name) && direction.equals(s.direction) && position.equals(s.position);
		}
		return false;
	}
	
	@Override
	public String toString() {
		return String.format("MetroStationV2{lineName=%s, name=%s, incDire=%s, dest=%s}", lineName, name, direction, destination == null ? "null" : destination.equals(this)? "this" : destination);
	}
	
	@Override
	public boolean setDirection(String s) {
		if (s.equalsIgnoreCase("n") || s.equalsIgnoreCase("north")) {
			direction = Direction.NORTH;
			return true;
		} else if (s.equalsIgnoreCase("s") || s.equalsIgnoreCase("south")) {
			direction = Direction.SOUTH;
			return true;
		} else if (s.equalsIgnoreCase("e") || s.equalsIgnoreCase("east")) {
			direction = Direction.EAST;
			return true;
		} else if (s.equalsIgnoreCase("w") || s.equalsIgnoreCase("west")) {
			direction = Direction.WEST;
			return true;
		}
		return false;
	}
	
	@Override
	public void setDestination(MetroStation s) {
		LogUtil.dbg("Set destination to " + s.getName());
		destination = s;
		String destName = Config.L_ST + s.getName() + Config.L_END;
		Block b = position.toLocation().getBlock();
		if (b.getBlockData() instanceof WallSign) {
			BlockUtil.setLine(b, 2, destName);
		}
	}
	
	@Override
	public void setIndex(int n) {
		Block b = position.toLocation().getBlock();
		if (b.getBlockData() instanceof WallSign) {
			BlockUtil.setLine(b, 1, lineName +" §7["+n+"]");
		}
	}

	@Override
	public int getIndex() {
		return line.getStationIndex(this.position);
	}

	// spawn a cart near the station
	// return false if there is an unused cart spawned by this station nearby
	@Override
	public boolean spawnCart() {
		Location loc = position.toLocation();
		if (lastRoute != null && !lastRoute.Start) {
			Entity cart = Bukkit.getEntity(lastRoute.CartUUID);
			if (cart != null) {
				// clean the unused cart spawned by this station faraway
				if (cart.getLocation().distance(loc) > 5) cart.remove();
				else return false;
			}
		}
		Entity cart = loc.getWorld().spawnEntity(loc.add(0.5, -1, 0.5), EntityType.MINECART);
		lastRoute = new Route(this, destination, cart.getUniqueId(), line.getSpeed());
		cart.setCustomName(lastRoute.Orig.getName()+"-"+ lastRoute.Dest.getName());
		cart.setCustomNameVisible(true);
		((Minecart) cart).setMaxSpeed(line.getSpeed());
		LogUtil.dbg("Spawn cart with UUID: "+cart.getUniqueId());
		Main.DB.addRoute(cart.getUniqueId(), lastRoute);
		return true;
	}

	@Override
	public void repair() {
		Block b = position.toLocation().getBlock();
		if (!(b.getBlockData() instanceof WallSign)) {
			b.setType(Material.OAK_WALL_SIGN);
			LogUtil.err("checkStation", String.format("Fixed invalid station without a wall sign: [%s]%s at %s", lineName, name, position));
		}

		WallSign sign = (WallSign) b.getBlockData();
		sign.setFacing(facing.toBlockFace());
		b.setBlockData(sign);

		BlockUtil.setSign(b, new String[] {
				Config.TITLE,
				lineName +" §7["+getIndex()+"]",
				Config.L_ST + destination.getName() + Config.L_END,
				name
		});
	}
}
