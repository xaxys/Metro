package com.github.xaxys.metro.command;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;

/**
 * Bukkit-safe tab completion engine for {@code /metro} (spec 5).
 *
 * <p>All suggestions are permission-filtered, prefix-filtered, sorted deterministically, and
 * replace ONLY the current last raw token (handling quoted multi-word station names safely without
 * duplicating already-typed words in the client chat bar).
 */
public final class Completions {

    private static final List<String> MODE_NAMES = Collections.unmodifiableList(
            Arrays.asList("normal", "loop", "oneway"));
    private static final List<String> LIST_FILTERS = Collections.singletonList("own");
    private static final List<String> REMOVE_TARGETS = Collections.unmodifiableList(
            Arrays.asList("line", "station", "platform", "router"));
    private static final List<String> DEBUG_ARGS = Collections.unmodifiableList(
            Arrays.asList("on", "off", "compat", "storage"));
    private static final double[] SPEED_PRESETS = {0.4, 0.8, 1.2, 1.6, 2.0};

    private final CommandContext ctx;

    public Completions(CommandContext ctx) {
        this.ctx = Objects.requireNonNull(ctx, "ctx");
    }

    /**
     * Computes filtered tab-completion suggestions for {@code rawArgs}.
     */
    public List<String> complete(CommandSender sender, String[] rawArgs) {
        if (sender == null || rawArgs == null || rawArgs.length == 0) {
            return Collections.emptyList();
        }
        ArgReader.TabParse parse = ArgReader.parseForTabComplete(rawArgs);
        List<String> completed = parse.completedTokens();
        int idx = parse.activeIndex();
        String prefix = parse.lastRawToken();

        if (idx == 0) {
            return filterPrefix(rootSubcommands(sender), prefix);
        }

        String sub = completed.get(0).toLowerCase(Locale.ROOT);
        if ("help".equals(sub) || "admin".equals(sub) || "reload".equals(sub)) {
            return Collections.emptyList();
        }
        if ("list".equals(sub)) {
            if (idx == 1 && (ctx.permissions().canInfo(sender)
                    || ctx.permissions().canManageAnyLine(sender, ctx.registry().lines()))) {
                return filterPrefix(LIST_FILTERS, prefix);
            }
            return Collections.emptyList();
        }
        if ("info".equals(sub)) {
            return completeInfo(sender, completed, idx, prefix);
        }
        if ("mode".equals(sub)) {
            return completeMode(sender, completed, idx, prefix);
        }
        if ("speed".equals(sub)) {
            return completeSpeed(sender, completed, idx, prefix);
        }
        if ("fare".equals(sub)) {
            return completeFare(sender, completed, idx, prefix);
        }
        if ("trust".equals(sub)) {
            return completeTrust(sender, completed, idx, prefix);
        }
        if ("untrust".equals(sub)) {
            return completeUntrust(sender, completed, idx, prefix);
        }
        if ("update".equals(sub)) {
            return completeUpdate(sender, completed, idx, prefix);
        }
        if ("remove".equals(sub)) {
            return completeRemove(sender, completed, idx, parse);
        }
        if ("debug".equals(sub)) {
            if (idx == 1 && ctx.permissions().canReload(sender)) {
                return filterPrefix(DEBUG_ARGS, prefix);
            }
            return Collections.emptyList();
        }
        return Collections.emptyList();
    }

    private List<String> rootSubcommands(CommandSender sender) {
        PermissionService perms = ctx.permissions();
        List<MetroLine> lines = ctx.registry().lines();
        List<String> out = new ArrayList<String>();
        out.add("help");
        if (sender instanceof Player
                && ctx.config().gui().enabled()
                && (perms.isAdmin(sender) || perms.canManageAnyLine(sender, lines))) {
            out.add("admin");
        }
        if (perms.canInfo(sender)) {
            out.add("list");
            out.add("info");
        } else if (perms.canManageAnyLine(sender, lines)) {
            out.add("list");
        }
        if (perms.canInfo(sender) || perms.canActOnAnyLine(sender, PermissionService.LineAction.MODE, lines)) {
            out.add("mode");
        }
        if (perms.canInfo(sender) || perms.canActOnAnyLine(sender, PermissionService.LineAction.SPEED, lines)) {
            out.add("speed");
        }
        if (perms.canInfo(sender) || perms.canActOnAnyLine(sender, PermissionService.LineAction.FARE, lines)) {
            out.add("fare");
        }
        if (perms.canActOnAnyLine(sender, PermissionService.LineAction.TRUST, lines)) {
            out.add("trust");
            out.add("untrust");
        }
        if (perms.canActOnAnyLine(sender, PermissionService.LineAction.UPDATE, lines)) {
            out.add("update");
        }
        if (perms.canActOnAnyLine(sender, PermissionService.LineAction.REMOVE, lines)) {
            out.add("remove");
        }
        if (perms.canReload(sender)) {
            out.add("reload");
            out.add("debug");
        }
        return out;
    }

    private List<String> completeInfo(CommandSender sender, List<String> completed, int idx, String prefix) {
        PermissionService perms = ctx.permissions();
        if (!perms.canInfo(sender)) {
            return Collections.emptyList();
        }
        if (idx == 1) {
            return filterPrefix(allLineNames(), prefix);
        }
        if (idx == 2 && perms.canInfoVerbose(sender) && ctx.registry().lineByName(completed.get(1)) != null) {
            return filterPrefix(Collections.singletonList(ArgReader.VERBOSE_WORD), prefix);
        }
        return Collections.emptyList();
    }

    private List<String> completeMode(CommandSender sender, List<String> completed, int idx, String prefix) {
        PermissionService perms = ctx.permissions();
        if (idx == 1) {
            List<String> candidates = new ArrayList<String>();
            for (MetroLine line : ctx.registry().lines()) {
                if (perms.canViewLineConfig(sender, PermissionService.LineAction.MODE, line)) {
                    candidates.add(line.name());
                }
            }
            return filterPrefix(candidates, prefix);
        }
        if (idx == 2) {
            MetroLine line = ctx.registry().lineByName(completed.get(1));
            if (line != null && perms.can(sender, PermissionService.LineAction.MODE, line)) {
                return filterPrefix(MODE_NAMES, prefix);
            }
        }
        return Collections.emptyList();
    }

    private List<String> completeSpeed(CommandSender sender, List<String> completed, int idx, String prefix) {
        PermissionService perms = ctx.permissions();
        if (idx == 1) {
            List<String> candidates = new ArrayList<String>();
            for (MetroLine line : ctx.registry().lines()) {
                if (perms.canViewLineConfig(sender, PermissionService.LineAction.SPEED, line)) {
                    candidates.add(line.name());
                }
            }
            return filterPrefix(candidates, prefix);
        }
        if (idx == 2) {
            MetroLine line = ctx.registry().lineByName(completed.get(1));
            if (line != null && perms.can(sender, PermissionService.LineAction.SPEED, line)) {
                double maxSpeed = ctx.config().cart().maxSpeed();
                List<String> presets = new ArrayList<String>();
                for (double value : SPEED_PRESETS) {
                    if (value <= maxSpeed) {
                        presets.add(String.format(Locale.ROOT, "%.1f", Double.valueOf(value)));
                    }
                }
                return filterPrefix(presets, prefix);
            }
        }
        return Collections.emptyList();
    }

    private List<String> completeFare(CommandSender sender, List<String> completed, int idx, String prefix) {
        PermissionService perms = ctx.permissions();
        if (idx == 1) {
            List<String> candidates = new ArrayList<String>();
            for (MetroLine line : ctx.registry().lines()) {
                if (perms.canViewLineConfig(sender, PermissionService.LineAction.FARE, line)) {
                    candidates.add(line.name());
                }
            }
            return filterPrefix(candidates, prefix);
        }
        if (idx == 2) {
            MetroLine line = ctx.registry().lineByName(completed.get(1));
            if (line != null) {
                List<String> keywords = new ArrayList<String>(3);
                if (perms.canConfigureFare(sender, line)) {
                    keywords.add("default");
                }
                if (perms.canTogglePublic(sender, line)) {
                    keywords.add("public");
                    if (line.creatorUuid() != null) {
                        keywords.add("private");
                    }
                }
                if (!keywords.isEmpty()) {
                    return filterPrefix(keywords, prefix);
                }
            }
        }
        return Collections.emptyList();
    }

    private List<String> completeTrust(CommandSender sender, List<String> completed, int idx, String prefix) {
        PermissionService perms = ctx.permissions();
        if (idx == 1) {
            return filterPrefix(permittedLineNames(sender, PermissionService.LineAction.TRUST), prefix);
        }
        if (idx == 2) {
            MetroLine line = ctx.registry().lineByName(completed.get(1));
            if (line != null && perms.canManageTrust(sender, line)) {
                List<String> candidates = new ArrayList<String>();
                for (String playerName : ctx.players().onlinePlayerNames()) {
                    CommandContext.ResolvedPlayer resolved = ctx.players().findOnline(playerName);
                    if (resolved != null
                            && !line.isCreator(resolved.uuid())
                            && !line.isManager(resolved.uuid())) {
                        candidates.add(playerName);
                    }
                }
                return filterPrefix(candidates, prefix);
            }
        }
        return Collections.emptyList();
    }

    private List<String> completeUntrust(CommandSender sender, List<String> completed, int idx, String prefix) {
        PermissionService perms = ctx.permissions();
        if (idx == 1) {
            return filterPrefix(permittedLineNames(sender, PermissionService.LineAction.TRUST), prefix);
        }
        if (idx == 2) {
            MetroLine line = ctx.registry().lineByName(completed.get(1));
            if (line != null && perms.canManageTrust(sender, line)) {
                List<String> candidates = new ArrayList<String>(line.managers().size());
                for (UUID managerId : line.managers()) {
                    String name = ctx.players().nameForUuid(managerId);
                    candidates.add(name != null && !name.isEmpty() ? name : managerId.toString());
                }
                Collections.sort(candidates, String.CASE_INSENSITIVE_ORDER);
                return filterPrefix(candidates, prefix);
            }
        }
        return Collections.emptyList();
    }

    private List<String> completeUpdate(CommandSender sender, List<String> completed, int idx, String prefix) {
        PermissionService perms = ctx.permissions();
        if (idx == 1) {
            List<String> candidates = permittedLineNames(sender, PermissionService.LineAction.UPDATE);
            if (perms.hasGlobal(sender, PermissionService.LineAction.UPDATE)
                    && !containsIgnoreCase(candidates, ArgReader.VERBOSE_WORD)) {
                candidates.add(ArgReader.VERBOSE_WORD);
            }
            return filterPrefix(candidates, prefix);
        }
        if (idx == 2) {
            MetroLine line = ctx.registry().lineByName(completed.get(1));
            if (line != null && perms.can(sender, PermissionService.LineAction.UPDATE, line)) {
                return filterPrefix(Collections.singletonList(ArgReader.VERBOSE_WORD), prefix);
            }
        }
        return Collections.emptyList();
    }

    private List<String> completeRemove(
            CommandSender sender,
            List<String> completed,
            int idx,
            ArgReader.TabParse parse) {
        PermissionService perms = ctx.permissions();
        String prefix = parse.lastRawToken();
        if (!perms.canActOnAnyLine(sender, PermissionService.LineAction.REMOVE, ctx.registry().lines())) {
            return Collections.emptyList();
        }
        if (idx == 1) {
            return filterPrefix(REMOVE_TARGETS, prefix);
        }

        String target = completed.get(1).toLowerCase(Locale.ROOT);
        if ("line".equals(target)) {
            if (idx == 2) {
                return filterPrefix(permittedLineNames(sender, PermissionService.LineAction.REMOVE), prefix);
            }
            if (idx == 3) {
                MetroLine line = ctx.registry().lineByName(completed.get(2));
                if (line != null && perms.can(sender, PermissionService.LineAction.REMOVE, line)) {
                    return filterPrefix(Collections.singletonList(ArgReader.VERBOSE_WORD), prefix);
                }
            }
            return Collections.emptyList();
        }

        if ("station".equals(target)) {
            if (idx == 2) {
                return filterPrefix(permittedLineNames(sender, PermissionService.LineAction.REMOVE), prefix);
            }
            MetroLine line = ctx.registry().lineByName(completed.get(2));
            if (line == null || !perms.can(sender, PermissionService.LineAction.REMOVE, line)) {
                return Collections.emptyList();
            }
            if (idx == 3) {
                return completeStationSelectors(line, parse);
            }
            MetroStation station = ctx.metroService().resolveStation(line.id(), completed.get(3));
            if (station == null) {
                return Collections.emptyList();
            }
            if (idx == 4) {
                List<String> options = platformTags(station);
                options.add(ArgReader.VERBOSE_WORD);
                return filterPrefix(options, prefix);
            }
            if (idx == 5 && isExistingPlatformTag(station, completed.get(4))) {
                return filterPrefix(Collections.singletonList(ArgReader.VERBOSE_WORD), prefix);
            }
            return Collections.emptyList();
        }

        if ("platform".equals(target)) {
            if (idx == 2) {
                return filterPrefix(permittedLineNames(sender, PermissionService.LineAction.REMOVE), prefix);
            }
            MetroLine line = ctx.registry().lineByName(completed.get(2));
            if (line == null || !perms.can(sender, PermissionService.LineAction.REMOVE, line)) {
                return Collections.emptyList();
            }
            if (idx == 3) {
                return completeStationSelectors(line, parse);
            }
            MetroStation station = ctx.metroService().resolveStation(line.id(), completed.get(3));
            if (station == null) {
                return Collections.emptyList();
            }
            if (idx == 4) {
                return filterPrefix(platformTags(station), prefix);
            }
            if (idx == 5 && isExistingPlatformTag(station, completed.get(4))) {
                return filterPrefix(Collections.singletonList(ArgReader.VERBOSE_WORD), prefix);
            }
            return Collections.emptyList();
        }

        if ("router".equals(target)) {
            if (idx == 2) {
                return filterPrefix(permittedLineNames(sender, PermissionService.LineAction.REMOVE), prefix);
            }
            MetroLine line = ctx.registry().lineByName(completed.get(2));
            if (line == null || !perms.can(sender, PermissionService.LineAction.REMOVE, line)) {
                return Collections.emptyList();
            }
            if (idx == 3) {
                return filterPrefix(routerTags(line), prefix);
            }
            if (idx == 4 && isExistingRouterTag(line, completed.get(3))) {
                return filterPrefix(Collections.singletonList(ArgReader.VERBOSE_WORD), prefix);
            }
            return Collections.emptyList();
        }

        return Collections.emptyList();
    }

    /**
     * Completes station selectors for {@code line}: offers both {@code #<index>} forms and
     * station names (quoted when containing spaces). When the user is midway through a multi-word
     * quoted name (such as {@code "Central Str}), returns ONLY the suffix replacing the final
     * space-delimited Bukkit token ({@code Street"}).
     */
    private List<String> completeStationSelectors(MetroLine line, ArgReader.TabParse parse) {
        List<MetroStation> stations = ctx.registry().stations(line.id());
        if (stations.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> results = new ArrayList<String>();
        char activeQuote = parse.activeQuoteChar();
        String lastRaw = parse.lastRawToken();

        if (parse.isInsideMultiWordQuote()) {
            String rawBefore = parse.activeQuotedPrefixBeforeLastRaw();
            String fullTyped = rawBefore + lastRaw;
            String fullTypedLower = fullTyped.toLowerCase(Locale.ROOT);
            for (MetroStation station : stations) {
                String quoted = ArgReader.quoteWith(station.name(), activeQuote);
                if (quoted.length() >= rawBefore.length()
                        && quoted.toLowerCase(Locale.ROOT).startsWith(fullTypedLower)) {
                    results.add(quoted.substring(rawBefore.length()));
                }
            }
            Collections.sort(results, String.CASE_INSENSITIVE_ORDER);
            return results;
        }

        if (activeQuote != 0) {
            List<String> candidates = new ArrayList<String>(stations.size());
            for (MetroStation station : stations) {
                candidates.add(ArgReader.quoteWith(station.name(), activeQuote));
            }
            return filterPrefix(candidates, lastRaw);
        }

        String lowerPrefix = lastRaw == null ? "" : lastRaw.toLowerCase(Locale.ROOT);
        for (MetroStation station : stations) {
            String quoted = ArgReader.quoteIfNeeded(station.name());
            if (quoted.toLowerCase(Locale.ROOT).startsWith(lowerPrefix)
                    || station.name().toLowerCase(Locale.ROOT).startsWith(lowerPrefix)) {
                results.add(quoted);
            }
            String hash = "#" + station.index();
            if (hash.startsWith(lowerPrefix)) {
                results.add(hash);
            }
        }
        return results;
    }

    private List<String> allLineNames() {
        List<MetroLine> lines = ctx.registry().lines();
        List<String> names = new ArrayList<String>(lines.size());
        for (MetroLine line : lines) {
            names.add(line.name());
        }
        return names;
    }

    private List<String> permittedLineNames(CommandSender sender, PermissionService.LineAction action) {
        PermissionService perms = ctx.permissions();
        List<MetroLine> lines = ctx.registry().lines();
        List<String> names = new ArrayList<String>();
        for (MetroLine line : lines) {
            if (perms.can(sender, action, line)) {
                names.add(line.name());
            }
        }
        return names;
    }

    private List<String> platformTags(MetroStation station) {
        List<MetroPlatform> platforms = ctx.registry().platforms(station.id());
        List<String> tags = new ArrayList<String>(platforms.size());
        for (MetroPlatform platform : platforms) {
            tags.add(platform.tag());
        }
        return tags;
    }

    private List<String> routerTags(MetroLine line) {
        List<MetroRouter> routers = ctx.registry().routers(line.id());
        List<String> tags = new ArrayList<String>(routers.size());
        for (MetroRouter router : routers) {
            tags.add(router.tag());
        }
        return tags;
    }

    private boolean isExistingPlatformTag(MetroStation station, String rawTag) {
        int tagNum = MetroPlatform.parseTagNumber(rawTag);
        return tagNum >= 1 && ctx.registry().platformByTag(station.id(), tagNum) != null;
    }

    private boolean isExistingRouterTag(MetroLine line, String rawTag) {
        int tagNum = MetroRouter.parseTagNumber(rawTag);
        return tagNum >= 1 && ctx.registry().routerByTag(line.id(), tagNum) != null;
    }

    private static List<String> filterPrefix(List<String> candidates, String prefix) {
        if (candidates.isEmpty()) {
            return Collections.emptyList();
        }
        String lowerPrefix = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        List<String> matches = new ArrayList<String>();
        for (String candidate : candidates) {
            if (candidate != null && candidate.toLowerCase(Locale.ROOT).startsWith(lowerPrefix)) {
                matches.add(candidate);
            }
        }
        return matches;
    }

    private static boolean containsIgnoreCase(List<String> list, String value) {
        for (String item : list) {
            if (value.equalsIgnoreCase(item)) {
                return true;
            }
        }
        return false;
    }
}
