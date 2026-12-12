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
 * line 1: &lt;LineName&gt;
 * line 2: &lt;StationName&gt;  or   #&lt;index&gt;
 * line 3: (optional) + | - | P&lt;n&gt;
 * </pre>
 */
public final class PsdSignParser {

    public static final String GATE_HEADER = "[Metro:gate]";
    public static final String SIGNAL_HEADER = "[Metro:signal]";

    private PsdSignParser() {
    }

    public enum Kind {
        NONE,
        GATE,
        SIGNAL
    }

    public enum BindingMode {
        NEAREST,
        BOUND,
        TAG
    }

    /** Detects whether {@code lines} begins with a {@code [Metro:gate]} or {@code [Metro:signal]} header. */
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
        return Kind.NONE;
    }

    /** Parses a {@code [Metro:gate]} or {@code [Metro:signal]} sign into a typed result. */
    public static ParseResult parse(String[] lines) {
        if (lines == null || lines.length < 3) {
            return ParseResult.failure(LocalizedMessage.of("service.sign.invalid-format"));
        }
        Kind kind = detectKind(lines);
        if (kind == Kind.NONE) {
            return ParseResult.failure(LocalizedMessage.of("service.sign.invalid-format"));
        }

        String lineName = safeTrim(lines[1]);
        ErrorCode lineErr = NameRules.checkLineName(lineName);
        if (lineErr != null) {
            return ParseResult.failure(LocalizedMessage.of("common.invalid-line-name", lineName));
        }

        String stationSelector = NameRules.normalizeStationName(lines[2] == null ? "" : lines[2]);
        if (stationSelector.isEmpty()) {
            return ParseResult.failure(LocalizedMessage.of("common.invalid-station-name", stationSelector));
        }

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
            this.lineName = Objects.requireNonNull(lineName, "lineName");
            this.stationSelector = Objects.requireNonNull(stationSelector, "stationSelector");
            this.bindingMode = Objects.requireNonNull(bindingMode, "bindingMode");
            this.boundFilter = boundFilter;
            this.platformTagNumber = platformTagNumber;
        }

        public Kind kind() {
            return kind;
        }

        public String lineName() {
            return lineName;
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
