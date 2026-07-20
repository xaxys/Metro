package com.github.xaxys.metro.data;

import com.github.xaxys.metro.Main;
import com.github.xaxys.metro.config.Config;
import com.github.xaxys.metro.util.LogUtil;
import com.github.xaxys.metro.util.BlockUtil;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Minecart;

import java.io.Serializable;

public class MetroStationV1 implements MetroStation {

	// v1.1.2
	private static final long serialVersionUID = -6390181463722350211L;
	
	public enum Direction {
		NORTH,
		SOUTH,
		EAST,
		WEST,
	}

	public String LineName;
	public String Name;
	public Direction IncDire;
	public Position Pos;
	public int DestIndex; // update on flush only
	
	public transient MetroLine Line;
	public transient MetroStation Dest;
	public transient Route LastRoute;

	public void onLoad(MetroLineV1 line) {
		this.Line = line;
		this.Dest = line.get(DestIndex);
	}

	@Override
	public boolean equals(Object b) {
		if (b instanceof MetroStationV1 s) {
			return LineName.equals(s.LineName) && Name.equals(s.Name) && IncDire.equals(s.IncDire) && Pos.equals(s.Pos);
		}
		return false;
	}
	
	@Override
	public String toString() {
		return String.format("MetroStationV1{LineName=%s, Name=%s, Dire=%s, Dest=%s}", LineName, Name, IncDire, Dest.equals(this)? "this" : Dest);
	}
}
