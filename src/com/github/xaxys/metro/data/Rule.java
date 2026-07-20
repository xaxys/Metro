package com.github.xaxys.metro.data;

import com.github.xaxys.metro.util.BlockUtil;
import org.bukkit.Location;
import org.bukkit.block.Block;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Rule implements Serializable {
    // v1.5.0
    private static final long serialVersionUID = 6584358803902755818L;
    private Value[] values;
    private Direction direction;
    private Position position;
    private int row;

    public Rule(Position pos, int row, Direction direction, Value... values) {
        this.position = pos;
        this.row = row;
        this.direction = direction;
        this.values = values;
    }

    public static Rule parse(Location loc, int row, String rule) {
        Position pos = new Position(loc);
        if (rule.isEmpty()) return new Rule(pos, row, Direction.NONE);

        Pattern rule_pattern = Pattern.compile("^((-?\\d+|-?\\d+--?\\d+)(,(-?\\d+|-?\\d+--?\\d+))*)?(([ADad]?[ESWNeswn])|SE|se|SW|sw|NW|nw|NE|ne)$");
        Matcher m = rule_pattern.matcher(rule);
        if (m.find()) {
            if (m.group(1) != null) {
                String[] values = m.group(1).split(",");
                Value[] value_list = new Value[values.length];
                for (int i = 0; i < values.length; i++) {
                    Pattern range_pattern = Pattern.compile("^(-?\\d+)-(-?\\d+)$");
                    Matcher m2 = range_pattern.matcher(values[i]);
                    if (m2.find()) {
                        String minstr = m2.group(1);
                        String maxstr = m2.group(2);
                        int min = Integer.parseInt(minstr);
                        int max = Integer.parseInt(maxstr);
                        if (min >= max) return null;
                        value_list[i] = new Range(min, max);
                    } else {
                        value_list[i] = new Exact(Integer.parseInt(values[i]));
                    }
                }
                Direction direction = Direction.parse(m.group(5));
                return new Rule(pos, row, direction, value_list);
            } else {
                Direction direction = Direction.parse(m.group(5));
                return new Rule(pos, row, direction, new All());
            }
        }
        return null;
    }

    public Direction getDirection() {
        return direction;
    }

    public Value[] getValues() {
        return values;
    }

    public Position getPosition() {
        return position;
    }

    public Integer getExact() {
        if (values.length == 1 && values[0] instanceof Exact) {
            return ((Exact) values[0]).value;
        } else return null;
    }

    public boolean isMatch(int value) {
        for (Value v : values) {
            if (v.isMatch(value)) return true;
        }
        return false;
    }

    public Rule addAt(int value) {
        for (int i = 0; i < values.length; i++) {
            Value v = values[i];
            values[i] = v.addAt(value);
        }
        update();
        return this;
    }

    public Rule delAt(int value) {
        List<Value> list = new ArrayList<>();
        for (Value v : values) {
            Value newV = v.delAt(value);
            if (newV != null) list.add(newV);
        }
        list.toArray(values);
        update();
        return this;
    }

    void update() {
        Location loc = position.toLocation();
        if (loc != null) {
            Block b = loc.getBlock();
            BlockUtil.setLine(b, row, "§l" + this);
        }
    }

    @Override
    public boolean equals(Object obj) {
        if (obj instanceof Rule r) {
            return Arrays.equals(values, r.values) && direction == r.direction;
        }
        return false;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        if (values != null) {
            for (Value v : values) {
                sb.append(v.toString()).append(",");
            }
            if (sb.length() > 0) sb.deleteCharAt(sb.length() - 1);
        } else {
            sb.append("§m");
        }
        sb.append(direction.toShortString());
        return sb.toString();
    }

    // internal class

    interface Value {
        // [5-10] add at 0 -> [6-11]
        // [5-10] add at 5 -> [6-11]
        // [5-10] add at 6 -> [5-11]
        // [5-10] add at 10 -> [5-11]
        // [5-10] add at 11 -> [5-10]
        // [3]    add at 1 -> [4]
        // [3]    add at 3 -> [4]
        // [3]    add at 5 -> [3]
        Value addAt(int value);

        // [5-10] del at 0 -> [4-9]
        // [5-10] del at 5 -> [5-9]
        // [5-10] del at 6 -> [5-9]
        // [5-10] del at 10 -> [5-9]
        // [5-10] del at 11 -> [5-10]
        // [3-4]  del at 3 -> [4]
        // [3]    del at 1 -> [2]
        // [3]    del at 3 -> []
        // [3]    del at 5 -> [3]
        Value delAt(int value);

        boolean isMatch(int value);
        
        boolean isMatch(Value value);
    }

    static class All implements Value, Serializable {

        @Override
        public Value addAt(int value) {
            return this;
        }

        @Override
        public Value delAt(int value) {
            return this;
        }

        @Override
        public boolean isMatch(int value) {
            return true;
        }

        @Override
        public boolean isMatch(Value value) {
            return true;
        }

        @Override
        public String toString() {
            return "[*]";
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof All;
        }
    }

    static class Exact implements Value, Serializable {
        // v1.5.0
        private static final long serialVersionUID = 3757194880673560539L;
        private int value;

        public Exact(int value) {
            this.value = value;
        }

        @Override
        public Value addAt(int value) {
            if (value <= this.value) this.value++;
            return this;
        }

        @Override
        public Value delAt(int value) {
            if (value == this.value) return null;
            if (value < this.value) this.value--;
            return this;
        }

        @Override
        public boolean isMatch(int value) {
            return this.value == value;
        }

        @Override
        public boolean isMatch(Value value) {
            return value instanceof Exact && this.value == ((Exact)value).value;
        }

        @Override
        public String toString() {
            return String.valueOf(value);
        }

        @Override
        public boolean equals(Object obj) {
            if (obj instanceof Exact e) {
                return value == e.value;
            }
            return false;
        }
    }

    static class Range implements Value, Serializable {
        // v1.5.0
        private static final long serialVersionUID = 7129926329509733181L;
        private int min;
        private int max;

        public Range(int min, int max) {
            this.min = min;
            this.max = max;
        }

        @Override
        public Value addAt(int value) {
            if (value <= this.min) min++;
            if (value <= this.max) max++;
            return this;
        }

        @Override
        public Value delAt(int value) {
            if (value < min) min--;
            if (value <= max) max--;
            if (min == max) return new Exact(min);
            return this;
        }

        @Override
        public boolean isMatch(int value) {
            return value >= min && value <= max;
        }

        @Override
        public boolean isMatch(Value value) {
            if (value instanceof Range) {
                Range range = (Range) value;
                return range.min >= min && range.max <= max;
            } else if (value instanceof Exact) {
                Exact exact = (Exact) value;
                return exact.value >= min && exact.value <= max;
            } else return false;
        }

        @Override
        public String toString() {
            return String.format("%d-%d", min, max);
        }

        @Override
        public boolean equals(Object obj) {
            if (obj instanceof Range r) {
                return min == r.min && max == r.max;
            }
            return false;
        }
    }
}
