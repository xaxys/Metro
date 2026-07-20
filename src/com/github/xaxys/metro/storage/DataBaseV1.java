package com.github.xaxys.metro.storage;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.util.HashMap;
import java.util.Set;
import java.util.UUID;

import com.github.xaxys.metro.config.Config;
import com.github.xaxys.metro.data.*;
import com.github.xaxys.metro.util.LogUtil;
import org.bukkit.Location;

@Deprecated(since = "v1.5.0")
public class DataBaseV1 implements Serializable, DataBase {

	// v1.1.2 deprecated
	private static final long serialVersionUID = -6319034836500942224L;

	public HashMap<String, MetroLineV1> MetroMap;
	public HashMap<Position, MetroStationV1> PositionMap;
	public transient HashMap<UUID, Route> RouteMap;
	
	public DataBaseV1() {
		MetroMap = new HashMap<>();
		PositionMap = new HashMap<>();
		RouteMap = new HashMap<>();
	}

	@Override
	public String toString() {
		StringBuilder mmsb = new StringBuilder();
		MetroMap.forEach((k, v) -> mmsb.append(String.format("{%s:%s},", k, v)));
		StringBuilder pmsb = new StringBuilder();
		PositionMap.forEach((k, v) -> pmsb.append(String.format("{%s:%s},", k, v)));
		return String.format("DataBase{MetroMap{%s},PositionMap{%s}}", mmsb, pmsb);
	}

	private void complete() {
		MetroMap.forEach((k, v) -> v.onLoad());
		RouteMap = new HashMap<>();
	}

	public static DataBaseV1 readDB(String path) {
		FileInputStream fos;
		ObjectInputStream oos;
		DataBaseV1 db = null;
		try {
			fos = new FileInputStream(path);
			oos = new HackedObjectInputStream(fos);
			db = (DataBaseV1) oos.readObject();
			db.complete();
			fos.close();
			oos.close();
		} catch (IOException | ClassNotFoundException e) {
			LogUtil.err("readDB", e.getMessage());
		}
		return db;
	}

}
