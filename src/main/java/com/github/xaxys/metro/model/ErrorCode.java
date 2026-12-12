package com.github.xaxys.metro.model;

import java.util.Locale;

/**
 * Error codes of model validation and registry mutations. Never English text: the service layer
 * maps {@link #key()} to a message template ({@code error.<kebab-name>}) and fills positional args.
 */
public enum ErrorCode {
    LINE_NAME_EMPTY,
    LINE_NAME_TOO_LONG,
    LINE_NAME_INVALID_CHAR,
    STATION_NAME_EMPTY,
    STATION_NAME_TOO_LONG,
    STATION_NAME_INVALID_CHAR,
    SPEED_NOT_FINITE,
    SPEED_TOO_LOW,
    SPEED_TOO_HIGH,
    PLATFORM_CODE_INVALID,
    RULE_MISSING_DIRECTION,
    RULE_INVALID_DIRECTION,
    RULE_INVALID_TARGET,
    RULE_INVALID_RANGE,
    RULE_OPEN_RANGE_NOT_LAST,
    RULE_NUMBER_TOO_LARGE,
    ROUTER_RULE_COUNT,
    ROUTER_TAG_INVALID,
    ROUTER_FACING_INVALID,
    LINE_NOT_FOUND,
    LINE_NAME_TAKEN,
    STATION_NOT_FOUND,
    STATION_NAME_TAKEN,
    STATION_INDEX_NEGATIVE,
    PLATFORM_NOT_FOUND,
    PLATFORM_TAG_INVALID,
    PLATFORM_FACING_SLOPED,
    PLATFORM_IS_LAST,
    PLATFORM_LAUNCH_NOT_CARDINAL,
    ROUTER_NOT_FOUND,
    SIGN_POSITION_TAKEN,
    DESTINATION_NOT_CANDIDATE,
    ARRIVAL_ONLY;

    /**
     * Message key, e.g. {@code error.rule-invalid-direction}.
     */
    public String key() {
        return "error." + name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
