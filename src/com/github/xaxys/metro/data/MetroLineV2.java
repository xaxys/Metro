package com.github.xaxys.metro.data;

import com.github.xaxys.metro.config.Config;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.function.Consumer;

public class MetroLineV2 implements MetroLine, Serializable {

    // v1.5.0
    private static final long serialVersionUID = -1045105253095312890L;

    private ArrayList<Position> stations;
    private HashSet<Position> routers;
    private String name;
    private LineMode mode = LineMode.Normal;
    private double speed = Config.NORMAL_SPEED;

    public MetroLineV2(String name) {
        this.stations = new ArrayList<>();
        this.routers = new HashSet<>();
        this.name = name;
    }

    @Override
    public int stationSize() {
        return stations.size();
    }

    @Override
    public int routerSize() {
        return routers.size();
    }

    @Override
    public void clear() {
        stations.clear();
        routers.clear();
    }

    @Override
    public void addRouter(MetroRouter r) {
        routers.add(r.getPosition());
    }

    @Override
    public boolean addStation(MetroStation s) {
        return stations.add(s.getPosition());
    }

    @Override
    public void addStation(int index, MetroStation s) {
        stations.add(index, s.getPosition());
    }

    @Override
    public boolean delRouter(MetroRouter router) {
        return routers.remove(router);
    }

    @Override
    public int delStation(Object o) {
        int index = stations.indexOf(o);
        if (index != -1) stations.remove(o);
        return index;
    }

    @Override
    public Position getStationPos(int index) {
        return stations.get(index);
    }

    @Override
    public int getStationIndex(Position pos) {
        return stations.indexOf(pos);
    }

    @Override
    public void forEachStationPos(Consumer<? super Position> consumer) {
        stations.forEach(consumer);
    }

    @Override
    public void forEachRouterPos(Consumer<? super Position> consumer) {
        routers.forEach(consumer);
    }

    @Override
    public void onLoad() {
        // do nothing
    }

    @Override
    public void onFlush() {
        // do nothing
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public double getSpeed() {
        return speed;
    }

    @Override
    public void setSpeed(double speed) {
        this.speed = speed;
    }


    @Override
    public LineMode getMode() {
        return mode;
    }

    @Override
    public void setMode(LineMode mode) {
        this.mode = mode;
    }

    @Override
    public String toString() {
        return "MetroLineV2{" +
                "stations=" + stations +
                ", routers=" + routers +
                ", name='" + name + '\'' +
                ", mode=" + mode +
                ", speed=" + speed +
                '}';
    }
}
