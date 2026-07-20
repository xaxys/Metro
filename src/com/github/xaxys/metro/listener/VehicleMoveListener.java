package com.github.xaxys.metro.listener;

import com.github.xaxys.metro.Main;
import com.github.xaxys.metro.config.Config;
import com.github.xaxys.metro.data.*;
import com.github.xaxys.metro.util.LogUtil;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.data.Rail;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.vehicle.*;
import org.bukkit.util.Vector;

public class VehicleMoveListener implements Listener {
	
	@EventHandler(priority = EventPriority.HIGHEST)
	public void onVehicleMove(VehicleMoveEvent e) {
		// Check cart
		if (!(e.getVehicle() instanceof Minecart)) return;
		Minecart cart = (Minecart) e.getVehicle();
		
		// Check disabled world
		if (Config.DISABLE_WORLDS.contains(e.getVehicle().getWorld().getName())) return;

		// Check metro cart
		Route route = Main.DB.getRoute(cart.getUniqueId());
		if (route == null) return;

		// Check if the cart is started
		if (!route.Start) {
			cart.setVelocity(new Vector(0, 0, 0));
			return;
		}

		// Detect station
		if (detectStation(cart, route)) return;

		// Detect railways
		Block railBlock = cart.getLocation().getBlock();
		if (!(railBlock.getBlockData() instanceof Rail)) return;
		Rail.Shape railShape = ((Rail) railBlock.getBlockData()).getShape();

		// Get Velocity Direction
		// When ascending or descending, the velocity of vehicle in Y-axis is still 0
		// So we need to the Rail.Shape to do second check
		Direction direction;
		Direction velocityDirection = Direction.parse(cart.getVelocity());
		Direction shapeDirection = Direction.parse(railShape);
		if (velocityDirection == null) return;
		if (shapeDirection == null) return;

		if (shapeDirection.isAscending()) {
			direction = shapeDirection;
			// if rail is ascending, the velocity direction is opposite to the shape direction
			// then the velocity in Y-axis should be negative (i.e. descending)
			if ((shapeDirection.isEast() || shapeDirection.isWest()) && velocityDirection.isEast() != shapeDirection.isEast()) {
				direction = direction.opposite();
			} else if ((shapeDirection.isNorth() || shapeDirection.isSouth()) && velocityDirection.isNorth() != shapeDirection.isNorth()) {
				direction = direction.opposite();
			}
		} else {
			direction = velocityDirection;
		}

		// Detect Router
		if (direction.isOblique()) {
			Block nextRail = direction.relativeBlock(cart.getLocation().getBlock());
			Direction facing = getFacingDirection(railShape, direction);
			detectRouterN(nextRail, facing, direction, route.Dest.getIndex(), true, 2);
			Direction near = intersectOne(Direction.parse(railShape).separate(), direction.separate());
			Block nearRail = near.relativeBlock(railBlock);
			detectRouterN(nearRail, near.opposite(), direction, route.Dest.getIndex(), true, 2);
		} else {
			Block nextRail = direction.relativeBlock(cart.getLocation().getBlock());
			detectRouter(nextRail, direction.opposite(), route.Dest.getIndex(), true);
		}

		// Handle Speed

		// Slow down or Normal
		// Speed is already limited by the setMaxSpeed() method
		if (route.Speed <= Config.NORMAL_SPEED) {
			// Conf.dbg("No acceleration");
			return;
		}

		// Speed up
		Acceleration:
		{
			// Not Oblique and not Powered Rail
			if (!direction.isOblique() && railBlock.getType() != Material.POWERED_RAIL) break Acceleration;

			// Get Flat Length and Detect Router
			int flatLength = getFlatLength(railBlock, direction, Config.ADJUST_LENGTH + Config.BUFFER_LENGTH, route.Dest.getIndex(), true);

			if (flatLength < Config.BUFFER_LENGTH) break Acceleration;
			flatLength -= Config.BUFFER_LENGTH;
			double coefficient = (double) flatLength / Config.ADJUST_LENGTH;
			double speed = Config.NORMAL_SPEED + (route.Speed - Config.NORMAL_SPEED) * coefficient;

			// ascending max speed
			if (direction.isAscending() && speed > Config.ASCENDING_MAX_SPEED) {
				speed = Config.ASCENDING_MAX_SPEED;
				// Conf.dbg("Speed up: Ascending max speed");
			}

			// descending max speed
			if (direction.isDescending() && speed > Config.DESCENDING_MAX_SPEED) {
				speed = Config.DESCENDING_MAX_SPEED;
				// Conf.dbg("Speed up: Descending max speed");
			}

			cart.setMaxSpeed(speed);
			setCartSpeed(cart, speed);

			// Conf.dbg(String.format("Speed up: %f, Flat Length: %d, Direction: %s", speed, flatLength, direction));
			return;
		}
		cart.setMaxSpeed(Config.NORMAL_SPEED);
		// Conf.dbg("Speed up: Normal Speed");
	}

	private static void setCartSpeed(Minecart cart, double speed) {
		Vector vel = cart.getVelocity().normalize().multiply(speed);
		try {
			vel.checkFinite();
		} catch (IllegalArgumentException ex) {
			return;
		}
		cart.setVelocity(vel);
	}

	private static boolean detectStation(Minecart cart, Route route) {
		Location loc = cart.getLocation();
		loc.setX(loc.getBlockX());
		loc.setY(loc.getBlockY() + 1);
		loc.setZ(loc.getBlockZ());
		MetroStation station = Main.DB.getStation(loc);
		if (station != null) {
			cart.getPassengers().forEach((p) -> {
				if (p instanceof Player) {
					Player player = (Player) p;
					player.sendTitle(station.getName(), station.getLine().getName(), 10, 70, 20);
					player.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 2, 1);
				}
			});
			if (station == route.Dest) {
				cart.setVelocity(new Vector(0, 0, 0));
				return true;
			}
		}
		return false;
	}

	private static Direction detectRouter(Block railBlock, Direction facingDirection, int destIndex, boolean changeRouter) {
		if (railBlock.getType() != Material.RAIL) return null;
		facingDirection = facingDirection.flat();
		Block routerSign = railBlock.getRelative(0, -2, 0);
		routerSign = facingDirection.relativeBlock(routerSign);

		MetroRouter router = checkRouter(routerSign.getLocation(), facingDirection);
		if (router == null) return null;

		Direction routerDirection = router.matchDirection(destIndex);
		if (routerDirection == null || routerDirection == Direction.NONE) return null;

		if (changeRouter) {
			changeDirection(railBlock, routerDirection);
			LogUtil.dbg(String.format("Router Applied: %s -> %s ", destIndex, routerDirection));
		}
		return routerDirection;
	}

	private static MetroRouter checkRouter(Location loc, Direction facing) {
		MetroRouter r = Main.DB.getRouter(loc);
		if (r == null) return null;
		if (r.getFacing() != facing) return null;

		// Conf.dbg(String.format("Router Detected: %s", router));
		return r;
	}

	private static void changeDirection(Block block, Direction direction) {
		if (block.getType() != Material.RAIL) return;
		Rail rail = (Rail) block.getBlockData();
		rail.setShape(direction.toRailShape());
		block.setBlockData(rail, false);
	}
	
	private static Direction getFacingDirection(Rail.Shape prevRailShape, Direction direction) {
		Direction facingDirection = direction.flat();
		if (direction.isOblique()) {
			Pair<Direction, Direction> velocityDirections = direction.separate();
			Pair<Direction, Direction> shapeDirections = Direction.parse(prevRailShape).separate();
			facingDirection = minusOne(velocityDirections, shapeDirections);
		}
		facingDirection = facingDirection.opposite();
		return facingDirection;
	}

	private static Direction detectRouterN(Block railBlock, Direction facingDirection, Direction direction, int destIndex, boolean changeRouter, int searchRange) {
		Block b = railBlock;
		for (int i = 0; i < searchRange; i++) {
			Direction d = detectRouter(b, facingDirection, destIndex, changeRouter);
			if (d != null) return d;
			b = direction.relativeBlock(b);
		}
		return null;
	}

	private int getFlatLength(Block block, Direction direction, int peekLength, int destIndex, boolean changeRouter) {
		int flatLength = 0;
		Rail.Shape shape = ((Rail) block.getBlockData()).getShape();
		Block relative = direction.relativeBlock(block);
		Direction facingDirection = getFacingDirection(shape, direction);

		while (flatLength < peekLength) {
			// if not powered rail, and the rail is not router, stop
			if (relative.getType() != block.getType() && relative.getType() != Material.RAIL) break;

			Rail.Shape nextShape = ((Rail) relative.getBlockData()).getShape();

			// if is rail, check router
			if (relative.getType() == Material.RAIL && !(direction.isAscending() || direction.isDescending())) {
				Direction routerDirection = detectRouter(relative, facingDirection, destIndex, changeRouter);
				if (routerDirection != null) nextShape = routerDirection.toRailShape();
			}

			if (nextShape != shape) break;
			relative = direction.relativeBlock(relative);
			flatLength++;
		}
		return flatLength;
	}

	private static Direction intersectOne(Pair<Direction, Direction> a, Pair<Direction, Direction> b) {
		if (a.first == b.first) return a.first;
		if (a.first == b.second) return a.first;
		if (a.second == b.first) return a.second;
		if (a.second == b.second) return a.second;
		return null;
	}

	private static Direction minusOne(Pair<Direction, Direction> a, Pair<Direction, Direction> b) {
		if (b == null) return a.first;
		if (a.first == b.first) return a.second;
		if (a.first == b.second) return a.second;
		return a.first;
	}
}
