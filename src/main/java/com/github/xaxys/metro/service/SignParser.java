package com.github.xaxys.metro.service;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.ErrorCode;
import com.github.xaxys.metro.model.MetroException;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.NameRules;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.model.RouterRule;

/**
 * Pure parser for {@code [Metro]} platform signs and {@code [Metro:router]} router signs
 * (spec 2.3 and 2.4).
 *
 * <p>All validation errors are returned as typed {@link LocalizedMessage} values referencing i18n
 * keys (never raw English exception text).
 */
public final class SignParser {

    public static final String PLATFORM_HEADER = "[Metro]";
    public static final String ROUTER_HEADER = "[Metro:router]";

    private SignParser() {
    }

    /**
     * Recognized Metro sign header kinds.
     */
    public enum Kind {
        NONE,
        PLATFORM,
        ROUTER
    }

    /**
     * Detects which kind of Metro sign header line 0 represents (case-insensitive).
     *
     * @param lines raw sign lines (may be null or short)
     * @return detected sign kind, never null
     */
    public static Kind detectKind(String[] lines) {
        if (lines == null || lines.length == 0 || lines[0] == null) {
            return Kind.NONE;
        }
        String header = lines[0].trim();
        if (PLATFORM_HEADER.equalsIgnoreCase(header)) {
            return Kind.PLATFORM;
        }
        if (ROUTER_HEADER.equalsIgnoreCase(header)) {
            return Kind.ROUTER;
        }
        return Kind.NONE;
    }

    /**
     * Parses a {@code [Metro]} platform sign:
     * <pre>
     * line 0: [Metro]
     * line 1: &lt;LineName&gt;
     * line 2: &lt;index&gt;&lt;dir&gt;&lt;bound&gt;  or  &lt;dir&gt;&lt;bound&gt;
     * line 3: &lt;StationName&gt;
     * </pre>
     *
     * @param lines raw sign lines
     * @return typed parse result carrying either {@link ParsedPlatformSign} or a localized error
     */
    public static ParseResult<ParsedPlatformSign> parsePlatformSign(String[] lines) {
        if (lines == null || lines.length < 4 || detectKind(lines) != Kind.PLATFORM) {
            return ParseResult.failure(LocalizedMessage.of("service.sign.invalid-format"), null);
        }
        String lineName = safeTrim(lines[1]);
        ErrorCode lineError = NameRules.checkLineName(lineName);
        if (lineError != null) {
            return ParseResult.failure(LocalizedMessage.of("common.invalid-line-name", lineName), lineError);
        }

        String rawCode = safeTrim(lines[2]);
        MetroPlatform.SignCode signCode;
        try {
            signCode = MetroPlatform.parseSignCode(rawCode);
        } catch (MetroException e) {
            return ParseResult.failure(
                    LocalizedMessage.of("service.sign.invalid-platform-code", rawCode), e.code());
        }

        String stationName = NameRules.normalizeStationName(lines[3] == null ? "" : lines[3]);
        ErrorCode stationError = NameRules.checkStationName(stationName);
        if (stationError != null) {
            return ParseResult.failure(
                    LocalizedMessage.of("common.invalid-station-name", stationName), stationError);
        }

        ParsedPlatformSign parsed = new ParsedPlatformSign(
                lineName,
                signCode.index(),
                signCode.launchDirection(),
                signCode.bound(),
                stationName);
        return ParseResult.success(parsed);
    }

    /**
     * Parses a {@code [Metro:router]} sign:
     * <pre>
     * line 0: [Metro:router]
     * line 1: &lt;LineName&gt;
     * line 2: &lt;rule row 0&gt;
     * line 3: &lt;rule row 1&gt;
     * </pre>
     *
     * @param lines raw sign lines
     * @return typed parse result carrying either {@link ParsedRouterSign} or a localized error
     */
    public static ParseResult<ParsedRouterSign> parseRouterSign(String[] lines) {
        if (lines == null || lines.length < 4 || detectKind(lines) != Kind.ROUTER) {
            return ParseResult.failure(LocalizedMessage.of("service.sign.invalid-format"), null);
        }
        String lineName = safeTrim(lines[1]);
        ErrorCode lineError = NameRules.checkLineName(lineName);
        if (lineError != null) {
            return ParseResult.failure(LocalizedMessage.of("common.invalid-line-name", lineName), lineError);
        }

        String rawRule0 = safeTrim(lines[2]);
        RouterRule rule0;
        try {
            rule0 = RouterRule.parse(rawRule0);
        } catch (MetroException e) {
            return ParseResult.failure(
                    LocalizedMessage.of("service.sign.invalid-router-rule", rawRule0), e.code());
        }

        String rawRule1 = safeTrim(lines[3]);
        RouterRule rule1;
        try {
            rule1 = RouterRule.parse(rawRule1);
        } catch (MetroException e) {
            return ParseResult.failure(
                    LocalizedMessage.of("service.sign.invalid-router-rule", rawRule1), e.code());
        }

        return ParseResult.success(new ParsedRouterSign(lineName, rule0, rule1));
    }

    private static String safeTrim(String value) {
        return value == null ? "" : value.trim();
    }

    /**
     * Typed result of parsing a sign.
     *
     * @param <T> parsed payload type
     */
    public static final class ParseResult<T> {
        private final T value;
        private final LocalizedMessage error;
        private final ErrorCode errorCode;

        private ParseResult(T value, LocalizedMessage error, ErrorCode errorCode) {
            this.value = value;
            this.error = error;
            this.errorCode = errorCode;
        }

        public static <T> ParseResult<T> success(T value) {
            return new ParseResult<T>(Objects.requireNonNull(value, "value"), null, null);
        }

        public static <T> ParseResult<T> failure(LocalizedMessage error, ErrorCode errorCode) {
            return new ParseResult<T>(null, Objects.requireNonNull(error, "error"), errorCode);
        }

        public boolean isSuccess() {
            return value != null;
        }

        public T value() {
            return value;
        }

        public LocalizedMessage error() {
            return error;
        }

        public ErrorCode errorCode() {
            return errorCode;
        }
    }

    /**
     * Parsed fields of a {@code [Metro]} platform sign.
     */
    public static final class ParsedPlatformSign {
        private final String lineName;
        private final Integer index;
        private final Direction launchDirection;
        private final PlatformBound bound;
        private final String stationName;

        public ParsedPlatformSign(
                String lineName,
                Integer index,
                Direction launchDirection,
                PlatformBound bound,
                String stationName) {
            this.lineName = Objects.requireNonNull(lineName, "lineName");
            this.index = index;
            this.launchDirection = Objects.requireNonNull(launchDirection, "launchDirection");
            this.bound = Objects.requireNonNull(bound, "bound");
            this.stationName = Objects.requireNonNull(stationName, "stationName");
        }

        public String lineName() {
            return lineName;
        }

        /** Requested station index, or {@code null} if omitted on the sign. */
        public Integer index() {
            return index;
        }

        public Direction launchDirection() {
            return launchDirection;
        }

        public PlatformBound bound() {
            return bound;
        }

        public String stationName() {
            return stationName;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof ParsedPlatformSign)) {
                return false;
            }
            ParsedPlatformSign other = (ParsedPlatformSign) o;
            return lineName.equals(other.lineName)
                    && Objects.equals(index, other.index)
                    && launchDirection == other.launchDirection
                    && bound == other.bound
                    && stationName.equals(other.stationName);
        }

        @Override
        public int hashCode() {
            return Objects.hash(lineName, index, launchDirection, bound, stationName);
        }
    }

    /**
     * Parsed fields of a {@code [Metro:router]} sign.
     */
    public static final class ParsedRouterSign {
        private final String lineName;
        private final RouterRule rule0;
        private final RouterRule rule1;
        private final List<RouterRule> rules;

        public ParsedRouterSign(String lineName, RouterRule rule0, RouterRule rule1) {
            this.lineName = Objects.requireNonNull(lineName, "lineName");
            this.rule0 = Objects.requireNonNull(rule0, "rule0");
            this.rule1 = Objects.requireNonNull(rule1, "rule1");
            this.rules = Collections.unmodifiableList(Arrays.asList(rule0, rule1));
        }

        public String lineName() {
            return lineName;
        }

        public RouterRule rule0() {
            return rule0;
        }

        public RouterRule rule1() {
            return rule1;
        }

        public List<RouterRule> rules() {
            return rules;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof ParsedRouterSign)) {
                return false;
            }
            ParsedRouterSign other = (ParsedRouterSign) o;
            return lineName.equals(other.lineName)
                    && rule0.equals(other.rule0)
                    && rule1.equals(other.rule1);
        }

        @Override
        public int hashCode() {
            return Objects.hash(lineName, rule0, rule1);
        }
    }
}
