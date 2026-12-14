package com.github.xaxys.metro.i18n;

import java.util.Locale;

import org.bukkit.ChatColor;

import com.github.xaxys.metro.model.PlatformBound;

/**
 * Immutable, fixed-English templates for text persisted into the Minecraft world or entity/item
 * NBT (platform, router, gate, and signal signs, minecart custom names, and gate fare labels).
 *
 * <p>Unlike {@link MessageService}, which localizes player/console prompts and logs from
 * {@code messages/<locale>.yml}, persisted world and NBT text is intentionally NOT localized and
 * NOT configurable through locale files so changing language settings or editing message catalogs
 * can never desynchronize signs or persisted entities.</p>
 *
 * <p>Templates translate {@code &} color codes before applying
 * {@link String#format(Locale, String, Object...)} with {@link Locale#ROOT}, so user-supplied
 * station or line names never gain injected color codes.</p>
 */
public final class WorldFormats {

    private static final String BOUND_BOTH = "";
    private static final String BOUND_FORWARD = "+";
    private static final String BOUND_BACKWARD = "-";

    private static final String SIGN_TITLE = colorize("&a[&3&lMetro&a]");
    private static final String SIGN_ERROR = colorize("[&4Wrong Metro Format&r]");

    private static final String PLATFORM_LINE_HEADER = colorize("%1$s &7[%2$d%3$s]");
    private static final String PLATFORM_DESTINATION = colorize("&8> &5%1$s &8<");
    private static final String PLATFORM_ARRIVAL_ONLY = colorize("&7[Arrival Only]");
    private static final String PLATFORM_STATION = colorize("%1$s");
    private static final String PLATFORM_BADGE = "%1$s%2$s";

    private static final String ROUTER_TITLE = colorize("&a[&3&lMetro&a]");
    private static final String ROUTER_LINE = colorize("%1$s");
    private static final String ROUTER_RULE = colorize("&l%1$s");
    private static final String ROUTER_RULE_EMPTY = "";
    private static final String ROUTER_MATCH_ALL = colorize("[*]%1$s");

    private static final String GATE_TITLE = colorize("&a[&3&lMetro&a]");
    private static final String GATE_LINE_HEADER = colorize("%1$s &7[%2$s]");
    private static final String GATE_DESTINATION = colorize("&8> &5%1$s &8<");
    private static final String GATE_DESTINATION_FARE = colorize("&8> &5%1$s &6(%2$s)&8<");
    private static final String GATE_ARRIVAL_ONLY = colorize("&7[Arrival Only]");
    private static final String GATE_STATION = colorize("%1$s");

    private static final String SIGNAL_TITLE = colorize("&a[&3&lMetro&a]");
    private static final String SIGNAL_LINE = colorize("%1$s");
    private static final String SIGNAL_STATION = colorize("%1$s &7[%2$s]");
    private static final String SIGNAL_STATE_ON = colorize("&a[ON]");
    private static final String SIGNAL_STATE_OFF = colorize("&7[OFF]");

    private static final String DOOR_TITLE = colorize("&a[&3&lMetro&a]");
    private static final String DOOR_HEADER = colorize("&b[Door]");
    private static final String DOOR_HINT = colorize("&7Right-click");
    private static final String DOOR_ACTION = colorize("&eOpen / Close");

    private static final String CART_CUSTOM_NAME = colorize("%1$s -> %2$s");
    private static final String FARE_SUMMARY_ITEM = colorize("%1$d %2$s");

    private WorldFormats() {
    }

    public static String signTitle() {
        return SIGN_TITLE;
    }

    public static String signError() {
        return SIGN_ERROR;
    }

    public static String boundSymbol(PlatformBound bound) {
        if (bound == null) {
            return BOUND_BOTH;
        }
        switch (bound) {
            case FORWARD:
                return BOUND_FORWARD;
            case BACKWARD:
                return BOUND_BACKWARD;
            case BOTH:
            default:
                return BOUND_BOTH;
        }
    }

    public static String platformBadge(String platformTag, PlatformBound bound) {
        String tag = safe(platformTag);
        String suffix = boundSymbol(bound);
        if (suffix.isEmpty()) {
            return tag;
        }
        return format(PLATFORM_BADGE, tag, suffix);
    }

    public static String platformLineHeader(String lineName, int stationIndex, PlatformBound bound) {
        return format(PLATFORM_LINE_HEADER, safe(lineName), Integer.valueOf(stationIndex), boundSymbol(bound));
    }

    public static String platformDestination(String destinationName) {
        return format(PLATFORM_DESTINATION, safe(destinationName));
    }

    public static String platformArrivalOnly() {
        return PLATFORM_ARRIVAL_ONLY;
    }

    public static String platformStation(String stationName) {
        return format(PLATFORM_STATION, safe(stationName));
    }

    public static String routerTitle() {
        return ROUTER_TITLE;
    }

    public static String routerLine(String lineName) {
        return format(ROUTER_LINE, safe(lineName));
    }

    public static String routerRule(String ruleBody) {
        return format(ROUTER_RULE, safe(ruleBody));
    }

    public static String routerRuleEmpty() {
        return ROUTER_RULE_EMPTY;
    }

    public static String routerMatchAll(String directionShortName) {
        return format(ROUTER_MATCH_ALL, safe(directionShortName));
    }

    public static String gateTitle() {
        return GATE_TITLE;
    }

    public static String gateLineHeader(String lineName, String platformBadge) {
        return format(GATE_LINE_HEADER, safe(lineName), safe(platformBadge));
    }

    public static String gateDestination(String destinationName) {
        return format(GATE_DESTINATION, safe(destinationName));
    }

    public static String gateDestinationFare(String destinationName, String fareText) {
        return format(GATE_DESTINATION_FARE, safe(destinationName), safe(fareText));
    }

    public static String gateArrivalOnly() {
        return GATE_ARRIVAL_ONLY;
    }

    public static String gateStation(String stationName) {
        return format(GATE_STATION, safe(stationName));
    }

    public static String signalTitle() {
        return SIGNAL_TITLE;
    }

    public static String signalLine(String lineName) {
        return format(SIGNAL_LINE, safe(lineName));
    }

    public static String signalStation(String stationName, String platformBadge) {
        return format(SIGNAL_STATION, safe(stationName), safe(platformBadge));
    }

    public static String signalState(boolean powered) {
        return powered ? SIGNAL_STATE_ON : SIGNAL_STATE_OFF;
    }

    public static String signalStateOn() {
        return SIGNAL_STATE_ON;
    }

    public static String signalStateOff() {
        return SIGNAL_STATE_OFF;
    }

    public static String doorTitle() {
        return DOOR_TITLE;
    }

    public static String doorHeader() {
        return DOOR_HEADER;
    }

    public static String doorHint() {
        return DOOR_HINT;
    }

    public static String doorAction() {
        return DOOR_ACTION;
    }

    public static String cartCustomName(String originStationName, String destinationStationName) {
        return format(CART_CUSTOM_NAME, safe(originStationName), safe(destinationStationName));
    }

    public static String fareSummaryItem(int amount, String materialDisplayName) {
        return format(FARE_SUMMARY_ITEM, Integer.valueOf(amount), safe(materialDisplayName));
    }

    private static String colorize(String template) {
        return ChatColor.translateAlternateColorCodes('&', template);
    }

    private static String format(String template, Object... args) {
        return String.format(Locale.ROOT, template, args);
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
