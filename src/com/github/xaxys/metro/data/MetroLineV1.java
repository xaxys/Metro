package com.github.xaxys.metro.data;

import com.github.xaxys.metro.config.Config;

import java.util.ArrayList;
import java.util.function.Consumer;

@Deprecated(since = "v1.5.0")
public class MetroLineV1 extends ArrayList<MetroStationV1> implements MetroLine {

	// v1.1.2
	private static final long serialVersionUID = -5903088337869471028L;

	public String Name;
	public boolean isLoop = false;
	public double Speed = Config.NORMAL_SPEED;

	// do something on load data
	// e.g. complete fields after deserialization.
	public void onLoad() {
		this.forEach((s) -> s.onLoad(this));
	}

	@Override
	public double getSpeed() {
		return Speed;
	}

	@Override
	public LineMode getMode() {
		return isLoop ? LineMode.Loop : LineMode.Normal;
	}
}
