package com.github.xaxys.metro.psd;

import java.util.Objects;

import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.model.ErrorCode;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.NameRules;
import com.github.xaxys.metro.model.PlatformBound;

/**
 * Pure parser for {@code [Metro:gate]} and {@code [Metro:signal]} signs (spec 8):
 * <pre>
 * line 0: [Metro:gate]   or   [Metro:signal]   (case-insensitive)
 * line 1: (optional) &lt;LineName&gt;
 * line 2: (optional) &lt;StationName&gt;  or  #&lt;index&gt;
 * line 3: (optional) + | - | P&lt;n&gt;
 * </pre>
 *
 * <p>When lines 1-3 are omitted (for example a single-line {@code [Metro:gate]} sign), registration
 * automatically binds to the strictly closest unambiguous platform within the configured search
 * radius. Any populated filter lines narrow candidate platforms accordingly.</p>
 */
public final class PsdSignParser {

    public static final String GATE_HEADER = "[Metro:gate]";
    public static final String SIGNAL_HEADER = "[Metro:signal]";
    public static final String DOOR_HEADER = "[Metro:door]";

    private PsdSignParser() {
    }

    public enum Kind {
        NONE,
        GATE,
        SIGNAL,
        DOOR
    }

    public enum BindingMode {
        NEAREST,
        BOUND,
        TAG
    }

    /** Detects whether {@code lines} begins with a {@code [Metro:gate]}, {@code [Metro:signal]}, or {@code [Metro:door]} header. */
    public static Kind detectKind(String[] lines) {
        if (lines == null || lines.length == 0 || lines[0] == null) {
            return Kind.NONE;
        }
        String header = lines[0].trim();
        if (GATE_HEADER.equalsIgnoreCase(header)) {
            return Kind.GATE;
        }
        if (SIGNAL_HEADER.equalsIgnoreCase(header)) {
            return Kind.SIGNAL;
        }
        if (DOOR_HEADER.equalsIgnoreCase(header)) {
            return Kind.DOOR;
        }
        return Kind.NONE;
    }

    /** Parses a {@code [Metro:gate]}, {@code [Metro:signal]}, or {@code [Metro:door]} sign into a typed result. */
    public static ParseResult parse(String[] lines) {
        if (lines == null || lines.length < 1) {
            return ParseResult.failure(LocalizedMessage.of("service.sign.invalid-format"));
        }
        Kind kind = detectKind(lines);
        if (kind == Kind.NONE) {
            return ParseResult.failure(LocalizedMessage.of("service.sign.invalid-format"));
        }
        if (kind == Kind.DOOR) {
            return ParseResult.success(new ParsedPsdSign(Kind.DOOR, null, null, BindingMode.NEAREST, null, 0));
        }

        String rawLineName = lines.length >= 2 ? safeTrim(lines[1]) : "";
        String lineName = null;
        if (!rawLineName.isEmpty()) {
            ErrorCode lineErr = NameRules.checkLineName(rawLineName);
            if (lineErr != null) {
                return ParseResult.failure(LocalizedMessage.of("common.invalid-line-name", rawLineName));
            }
            lineName = rawLineName;
        }

        String rawStation = lines.length >= 3 && lines[2] != null
                ? NameRules.normalizeStationName(lines[2])
                : "";
        String stationSelector = rawStation.isEmpty() ? null : rawStation;

        String rawBinding = lines.length >= 4 ? safeTrim(lines[3]) : "";
        if (rawBinding.isEmpty()) {
            return ParseResult.success(
                    new ParsedPsdSign(kind, lineName, stationSelector, BindingMode.NEAREST, null, 0));
        }
        if ("+".equals(rawBinding)) {
            return ParseResult.success(
                    new ParsedPsdSign(kind, lineName, stationSelector, BindingMode.BOUND, PlatformBound.FORWARD, 0));
        }
        if ("-".equals(rawBinding)) {
            return ParseResult.success(
                    new ParsedPsdSign(kind, lineName, stationSelector, BindingMode.BOUND, PlatformBound.BACKWARD, 0));
        }
        int tagNumber = MetroPlatform.parseTagNumber(rawBinding);
        if (tagNumber >= 1) {
            return ParseResult.success(
                    new ParsedPsdSign(kind, lineName, stationSelector, BindingMode.TAG, null, tagNumber));
        }
        return ParseResult.failure(LocalizedMessage.of("psd.invalid-binding", rawBinding));
    }

    private static String safeTrim(String value) {
        return value == null ? "" : value.trim();
    }

    public static final class ParseResult {
        private final ParsedPsdSign value;
        private final LocalizedMessage error;

        private ParseResult(ParsedPsdSign value, LocalizedMessage error) {
            this.value = value;
            this.error = error;
        }

        public static ParseResult success(ParsedPsdSign value) {
            return new ParseResult(Objects.requireNonNull(value, "value"), null);
        }

        public static ParseResult failure(LocalizedMessage error) {
            return new ParseResult(null, Objects.requireNonNull(error, "error"));
        }

        public boolean isSuccess() {
            return value != null;
        }

        public ParsedPsdSign value() {
            return value;
        }

        public LocalizedMessage error() {
            return error;
        }
    }

    public static final class ParsedPsdSign {
        private final Kind kind;
        private final String lineName;
        private final String stationSelector;
        private final BindingMode bindingMode;
        private final PlatformBound boundFilter;
        private final int platformTagNumber;

        public ParsedPsdSign(
                Kind kind,
                String lineName,
                String stationSelector,
                BindingMode bindingMode,
                PlatformBound boundFilter,
                int platformTagNumber) {
            this.kind = Objects.requireNonNull(kind, "kind");
            this.lineName = lineName;
            this.stationSelector = stationSelector;
            this.bindingMode = Objects.requireNonNull(bindingMode, "bindingMode");
            this.boundFilter = boundFilter;
            this.platformTagNumber = platformTagNumber;
        }

        public Kind kind() {
            return kind;
        }

        public boolean hasLineName() {
            return lineName != null && !lineName.isEmpty();
        }

        public String lineName() {
            return lineName;
        }

        public boolean hasStationSelector() {
            return stationSelector != null && !stationSelector.isEmpty();
        }

        public String stationSelector() {
            return stationSelector;
        }

        public BindingMode bindingMode() {
            return bindingMode;
        }

        public PlatformBound boundFilter() {
            return boundFilter;
        }

        public int platformTagNumber() {
            return platformTagNumber;
        }
    }
}
