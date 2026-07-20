package com.github.xaxys.metro.storage;

import com.github.xaxys.metro.config.Config;
import com.github.xaxys.metro.data.*;
import com.github.xaxys.metro.util.LogUtil;
import org.bukkit.Location;
import org.jetbrains.annotations.NotNull;
import org.jline.utils.Log;
import org.mapdb.*;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.HashMap;
import java.util.Set;
import java.util.UUID;

public class DataBaseV2 implements DataBase {

    // in-memory database
    private HTreeMap<String, MetroLineV2> lineMap;
    private HTreeMap<Position, MetroStation> stationMap;
    private HashMap<UUID, Route> routeMap;
    private HTreeMap<Position, MetroRouter> routerMap;
    private DB memDB;

    // file database
    private HTreeMap<String, MetroLineV2> serLineMap;
    private HTreeMap<Position, MetroStation> serStationMap;
    private HTreeMap<Position, MetroRouter> serRouterMap;
    private DB fileDB;

    private String path;

    public DataBaseV2(String path) {
        this.path = path;
    }

    @Override
    public String toString() {
        StringBuilder lm = new StringBuilder();
        serLineMap.forEach((k, v) -> lm.append(String.format("{%s:%s},", k, v)));
        StringBuilder sm = new StringBuilder();
        serStationMap.forEach((k, v) -> sm.append(String.format("{%s:%s},", k, v)));
        StringBuilder rm = new StringBuilder();
        serRouterMap.forEach((k, v) -> rm.append(String.format("{%s:%s},", k, v)));
        StringBuilder clm = new StringBuilder();
        lineMap.forEach((k, v) -> clm.append(String.format("{%s:%s},", k, v)));
        StringBuilder csm = new StringBuilder();
        stationMap.forEach((k, v) -> csm.append(String.format("{%s:%s},", k, v)));
        StringBuilder crm = new StringBuilder();
        routerMap.forEach((k, v) -> crm.append(String.format("{%s:%s},", k, v)));
        return String.format("DataBase{LineMap{%s},StationMap{%s},RouterMap{%s},Cache{LineMap{%s},StationMap{%s},RouterMap{%s}}}", lm, sm, rm, clm, csm, crm);
    }

    @Override
    public int getLineSize() {
        return serLineMap.size();
    }

    @Override
    public int getStationSize() {
        return serStationMap.size();
    }

    @Override
    public int getRouteSize() {
        return routeMap.size();
    }

    @Override
    public int getRouterSize() {
        return serRouterMap.size();
    }

    @Override
    public boolean setMode(String lineName, MetroLine.LineMode mode) {
        MetroLineV2 line = lineMap.get(lineName);
        if (line != null) {
            line.setMode(mode);
            lineMap.put(lineName, line);
            return true;
        }
        return false;
    }

    @Override
    public MetroLine.LineMode getMode(String lineName) {
        MetroLine line = lineMap.get(lineName);
        return line == null ? null : line.getMode();
    }

    @Override
    public boolean setSpeed(String lineName, double speed) {
        MetroLineV2 line = lineMap.get(lineName);
        if (line != null) {
            line.setSpeed(speed);
            lineMap.put(lineName, line);
            return true;
        }
        return false;
    }

    @Override
    public Double getSpeed(String lineName) {
        MetroLine line = lineMap.get(lineName);
        return line == null ? null : line.getSpeed();
    }

    @Override
    public void addStation(MetroStation s, int index) {
        if (lineMap.get(s.getLineName()) == null) {
            lineMap.put(s.getLineName(), new MetroLineV2(s.getLineName()));
        }
        MetroLineV2 line = lineMap.get(s.getLineName());
        s.onLoad(line, p -> s);

        if (line.stationSize() <= index) {
            boolean f = line.addStation(s);
            // update index of stop sign
            if (f) s.setIndex(line.stationSize() - 1);
        } else {
            line.addStation(index, s);
            // update the index of all stop signs after it on the line
            for (int i = index; i < line.stationSize(); i++) {
                stationMap.get(line.getStationPos(i)).setIndex(i);
            }
        }

        lineMap.put(s.getLineName(), line);
        stationMap.put(s.getPosition(), s);

        // update the index of all routers on the line
        line.forEachRouterPos((pos) -> {
            MetroRouter router = routerMap.get(pos);
            router.onAddStation(s.getIndex());
            routerMap.put(pos, router);
        });
    }

    @Override
    public void addRoute(UUID uuid, Route route) {
        routeMap.put(uuid, route);
    }

    @Override
    public void addRouter(MetroRouter router) {
        if (lineMap.get(router.getLineName()) == null) return;
        MetroLineV2 line = lineMap.get(router.getLineName());
        router.line = line;
        line.addRouter(router);
        lineMap.put(router.getLineName(), line);
        routerMap.put(router.getPosition(), router);
    }

    @Override
    public MetroLineV2 getLine(String line) {
        return lineMap.get(line);
    }

    @Override
    public Set<String> getLineNames() {
        return serLineMap.keySet();
    }

    @Override
    public MetroStation getStation(Location loc) {
        return stationMap.get(new Position(loc));
    }

    @Override
    public Route getRoute(UUID uuid) {
        return routeMap.get(uuid);
    }

    @Override
    public MetroRouter getRouter(Location loc) {
        return routerMap.get(loc);
    }

    // private methods, must be called after all stations of the line are removed
    private void delLine(MetroLine line) {
        if (line.stationSize() > 0) return;
        line.forEachRouterPos(r -> routerMap.remove(r));
        lineMap.remove(line.getName());
    }

    @Override
    public void delStation(MetroStation s) {
        stationMap.remove(s.getPosition());

        MetroLine line = s.getLine();
        int index = line.delStation(s);
        if (index != -1) {
            // update the index of all stop signs after it on the line
            for (int i = index; i < line.stationSize(); i++) {
                MetroStation station = stationMap.get(line.getStationPos(i));
                station.setIndex(i);
                stationMap.put(station.getPosition(), station);
            }

            // update the index of all routers on the line
            line.forEachRouterPos((pos) -> {
                MetroRouter router = routerMap.get(pos);
                router.onDelStation(index);
                routerMap.put(pos, router);
            });
        }
        lineMap.put(line.getName(), (MetroLineV2) line);

        if (line.stationSize() == 0) delLine(line);
    }

    @Override
    public void delRoute(UUID uuid) {
        routeMap.remove(uuid);
    }

    @Override
    public void delRouter(MetroRouter router) {
        routerMap.remove(router);

        MetroLine line = router.line;
        line.delRouter(router);
        lineMap.put(line.getName(), (MetroLineV2) line);
    }

    private void load() {
        serLineMap.forEach((k, line) -> {
            line.forEachStationPos(pos -> {
                MetroStation s = stationMap.get(pos);
                s.onLoad(line, p -> stationMap.get(p));
            });
            line.forEachRouterPos(r -> routerMap.get(r).onLoad(line));
        });
    }

    private void flush() {
        lineMap.clearWithExpire();
        serLineMap.forEach((k, line) -> {
            lineMap.put(k, line);
            line.forEachStationPos(pos -> {
                MetroStation s = stationMap.get(pos);
                s.onFlush();
                stationMap.put(pos, s);
            });
            line.forEachRouterPos(pos -> {
                MetroRouter r = routerMap.get(pos);
                r.onFlush();
                routerMap.put(pos, r);
            });
        });
    }

    public DataBaseV2 open() {
        fileDB = DBMaker
                .fileDB(path)
                .closeOnJvmShutdown()
                .fileMmapEnableIfSupported()
                .fileMmapPreclearDisable()
                .cleanerHackEnable()
                .make();

        memDB = DBMaker
                .heapDB()
                .closeOnJvmShutdown()
                .make();

        Serializer<MetroLineV2> lineSer = new DataSerializer<>();

        serLineMap = fileDB.hashMap("line.v2")
                .keySerializer(Serializer.STRING)
                .valueSerializer(lineSer)
                .counterEnable()
                .createOrOpen();

        lineMap = memDB.hashMap("line")
                .keySerializer(Serializer.STRING)
                .valueSerializer(lineSer)
                .expireMaxSize(Config.LINE_CACHE_SIZE)
                .expireAfterCreate()
                .expireAfterUpdate()
                .expireOverflow(serLineMap)
                .create();

        Serializer<Position> posSer = new DataSerializer<>();

        Serializer<MetroStation> stationSer = new DataSerializer<>();

        serStationMap = fileDB.hashMap("station.v2")
                .keySerializer(posSer)
                .valueSerializer(stationSer)
                .counterEnable()
                .createOrOpen();

        stationMap = memDB.hashMap("station")
                .keySerializer(posSer)
                .valueSerializer(stationSer)
                .expireMaxSize(Config.STATION_CACHE_SIZE)
                .expireAfterCreate()
                .expireAfterUpdate()
                .expireOverflow(serStationMap)
                .create();

        routeMap = new HashMap<>();

        Serializer<MetroRouter> routerSer = new DataSerializer<>();

        serRouterMap = fileDB.hashMap("router.v1")
                .keySerializer(posSer)
                .valueSerializer(routerSer)
                .counterEnable()
                .createOrOpen();

        routerMap = memDB.hashMap("router")
                .keySerializer(posSer)
                .valueSerializer(routerSer)
                .expireMaxSize(Config.ROUTER_CACHE_SIZE)
                .expireAfterCreate()
                .expireAfterUpdate()
                .expireOverflow(serRouterMap)
                .create();

        load();

        return this;
    }

    @Override
    public void close() {
        flush();

        lineMap.clearWithExpire();
        stationMap.clearWithExpire();
        routeMap.clear();
        routerMap.clearWithExpire();

        serLineMap.close();
        serStationMap.close();
        serRouterMap.close();
    }

    private static class DataSerializer<T> implements Serializer<T> {
        @Override
        public void serialize(@NotNull DataOutput2 out, @NotNull T value) throws IOException {
            ObjectOutputStream out2 = new ObjectOutputStream(out);
            out2.writeObject(value);
            out2.flush();
        }

        @Override
        public T deserialize(@NotNull DataInput2 in, int i) throws IOException {
            ObjectInputStream in2 = new ObjectInputStream(new DataInput2.DataInputToStream(in));
            try {
                return (T) in2.readObject();
            } catch (ClassNotFoundException e) {
                throw new RuntimeException(e);
            }
        }
    }

//    // Deprecated for that Elsa is using Thread.currentThread().getContextClassLoader() to load class,
//    // which can not correctly load class in plugin. (maybe caused by unknown class path of bukkit plugin)
//    // Bukkit provide its own class loader PluginClassLoader to load class in plugin.
//    // And in normal case, the class loader should be acquired from the caller.
//    public DataBaseV2 open() {
//        fileDB = DBMaker
//                .fileDB(path)
//                .closeOnJvmShutdown()
//                .fileMmapEnableIfSupported()
//                .fileMmapPreclearDisable()
//                .cleanerHackEnable()
//                .make();
//
//        memDB = DBMaker
//                .heapDB()
//                .closeOnJvmShutdown()
//                .make();
//
//        ElsaSerializer lineSerializer = new ElsaMaker()
//                .registerClasses(MetroLineV2.class)
//                .registerClasses(MetroLine.LineMode.class)
//                .registerClasses(Position.class)
//                .make();
//
//        Serializer<MetroLineV2> lineSer = new DataSerializer<>(lineSerializer);
//
//        serLineMap = fileDB.hashMap("line.v2")
//                .keySerializer(Serializer.STRING)
//                .valueSerializer(lineSer)
//                .counterEnable()
//                .createOrOpen();
//
//        lineMap = memDB.hashMap("line")
//                .keySerializer(Serializer.STRING)
//                .valueSerializer(lineSer)
//                .expireMaxSize(Config.LINE_CACHE_SIZE)
//                .expireAfterCreate()
//                .expireAfterUpdate()
//                .expireOverflow(serLineMap)
//                .create();
//
//        Serializer<Position> posSer = new DataSerializer<>(new ElsaMaker().make());
//
//        ElsaSerializer stationSerializer = new ElsaMaker()
//                .registerClasses(MetroStationV1.Direction.class)
//                .registerClasses(Position.class)
//                .make();
//
//        Serializer<MetroStation> stationSer = new DataSerializer<>(stationSerializer);
//
//        serStationMap = fileDB.hashMap("station.v2")
//                .keySerializer(posSer)
//                .valueSerializer(stationSer)
//                .counterEnable()
//                .createOrOpen();
//
//        stationMap = memDB.hashMap("station")
//                .keySerializer(posSer)
//                .valueSerializer(stationSer)
//                .expireMaxSize(Config.STATION_CACHE_SIZE)
//                .expireAfterCreate()
//                .expireAfterUpdate()
//                .expireOverflow(serStationMap)
//                .create();
//
//        routeMap = new HashMap<>();
//
//        ElsaSerializer routerSerializer = new ElsaMaker()
//                .registerClasses(Direction.class)
//                .registerClasses(Position.class)
//                .make();
//
//        Serializer<MetroRouter> routerSer = new DataSerializer<>(routerSerializer);
//
//        serRouterMap = fileDB.hashMap("router.v1")
//                .keySerializer(posSer)
//                .valueSerializer(routerSer)
//                .counterEnable()
//                .createOrOpen();
//
//        routerMap = memDB.hashMap("router")
//                .keySerializer(posSer)
//                .valueSerializer(routerSer)
//                .expireMaxSize(Config.ROUTER_CACHE_SIZE)
//                .expireAfterCreate()
//                .expireAfterUpdate()
//                .expireOverflow(serRouterMap)
//                .create();
//
//        load();
//
//        return this;
//    }
//
//    public static class DataSerializer<T> implements Serializer<T> {
//        private final ElsaSerializer ser;
//
//        public DataSerializer(ElsaSerializer ser) {
//            this.ser = ser;
//        }
//
//        @Override
//        public void serialize(@NotNull DataOutput2 out, @NotNull T value) throws IOException {
//            ser.serialize(out, value);
//        }
//
//        @Override
//        public T deserialize(@NotNull DataInput2 dataInput2, int i) throws IOException {
//            return ser.deserialize(dataInput2);
//        }
//    }
}
