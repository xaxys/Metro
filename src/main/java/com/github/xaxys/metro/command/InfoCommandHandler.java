package com.github.xaxys.metro.command;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.DestinationPlanner;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.model.PlatformBound;
import com.github.xaxys.metro.state.MetroRegistry;

/**
 * Handles {@code /metro list} and {@code /metro info <line> [verbose]}.
 */
final class InfoCommandHandler {

    private final CommandContext ctx;

    InfoCommandHandler(CommandContext ctx) {
        this.ctx = Objects.requireNonNull(ctx, "ctx");
    }

    void handleList(CommandSender sender, List<String> args) {
        MessageService messages = ctx.messages();
        PermissionService perms = ctx.permissions();
        MetroRegistry registry = ctx.registry();

        if (args.size() > 2) {
            if (!perms.canInfo(sender) && !perms.canManageAnyLine(sender, registry.lines())) {
                messages.send(sender, "common.no-permission");
                return;
            }
            messages.send(sender, "command.usage.list");
            return;
        }

        boolean ownOnly = false;
        if (args.size() == 2) {
            String filter = args.get(1).toLowerCase(Locale.ROOT);
            if ("own".equals(filter) || "mine".equals(filter)) {
                ownOnly = true;
            } else {
                if (!perms.canInfo(sender) && !perms.canManageAnyLine(sender, registry.lines())) {
                    messages.send(sender, "common.no-permission");
                    return;
                }
                messages.send(sender, "command.usage.list");
                return;
            }
        }

        if (ownOnly) {
            if (!perms.canInfo(sender) && !perms.canManageAnyLine(sender, registry.lines())) {
                messages.send(sender, "common.no-permission");
                return;
            }
        } else if (!perms.canInfo(sender)) {
            messages.send(sender, "common.no-permission");
            return;
        }

        List<MetroLine> lines = ownOnly
                ? perms.getManageableLines(sender, registry.lines())
                : registry.lines();
        if (lines.isEmpty()) {
            messages.send(sender, ownOnly ? "command.list.own-empty" : "command.list.empty");
            return;
        }
        messages.sendRaw(
                sender,
                ownOnly ? "command.list.own-header" : "command.list.header",
                Integer.valueOf(lines.size()));
        UUID senderUuid = (sender instanceof Player) ? ((Player) sender).getUniqueId() : null;
        for (MetroLine line : lines) {
            List<MetroStation> stations = registry.stations(line.id());
            int platformCount = countPlatforms(registry, stations);
            int routerCount = registry.routers(line.id()).size();
            String modeLabel = messages.format(sender, "common.mode." + line.mode().key());
            String roleTag = formatRoleTag(sender, senderUuid, line, messages);
            messages.sendRaw(
                    sender,
                    "command.list.entry",
                    line.name(),
                    modeLabel,
                    Double.valueOf(line.speed()),
                    Integer.valueOf(stations.size()),
                    Integer.valueOf(platformCount),
                    Integer.valueOf(routerCount),
                    roleTag);
        }
    }

    private static String formatRoleTag(
            CommandSender sender,
            UUID senderUuid,
            MetroLine line,
            MessageService messages) {
        if (senderUuid == null) {
            return "";
        }
        if (line.isCreator(senderUuid)) {
            return messages.format(sender, "command.list.tag-own");
        }
        if (line.isManager(senderUuid)) {
            return messages.format(sender, "command.list.tag-manager");
        }
        return "";
    }

    void handleInfo(CommandSender sender, List<String> args) {
        MessageService messages = ctx.messages();
        if (!ctx.permissions().canInfo(sender)) {
            messages.send(sender, "common.no-permission");
            return;
        }
        if (args.size() < 2 || args.size() > 3) {
            messages.send(sender, "command.usage.info");
            return;
        }
        boolean verbose = false;
        if (args.size() == 3) {
            if (!ArgReader.isVerboseWord(args.get(2))) {
                messages.send(sender, "command.usage.info");
                return;
            }
            if (!ctx.permissions().canInfoVerbose(sender)) {
                messages.send(sender, "common.no-permission");
                return;
            }
            verbose = true;
        }

        MetroRegistry registry = ctx.registry();
        String lineName = args.get(1);
        MetroLine line = registry.lineByName(lineName);
        if (line == null) {
            messages.send(sender, "common.line-not-found", lineName);
            return;
        }

        List<MetroStation> stations = registry.stations(line.id());
        List<MetroRouter> routers = registry.routers(line.id());
        int platformCount = countPlatforms(registry, stations);
        String modeLabel = messages.format(sender, "common.mode." + line.mode().key());
        messages.sendRaw(
                sender,
                "command.info.header",
                line.name(),
                modeLabel,
                Double.valueOf(line.speed()),
                Integer.valueOf(stations.size()),
                Integer.valueOf(platformCount),
                Integer.valueOf(routers.size()));

        for (MetroStation station : stations) {
            List<MetroPlatform> platforms = registry.platforms(station.id());
            messages.sendRaw(
                    sender,
                    "command.info.station",
                    Integer.valueOf(station.index()),
                    station.name(),
                    Integer.valueOf(platforms.size()));
            for (MetroPlatform platform : platforms) {
                String boundLabel = messages.format(sender, boundMessageKey(platform.bound()));
                if (verbose) {
                    BlockPos p = platform.signPos();
                    messages.sendRaw(
                            sender,
                            "command.info.platform-verbose",
                            Integer.valueOf(platform.tagNumber()),
                            boundLabel,
                            platform.launchDirection().shortName(),
                            ctx.worlds().worldName(p.worldId()),
                            Integer.valueOf(p.x()),
                            Integer.valueOf(p.y()),
                            Integer.valueOf(p.z()));
                } else {
                    MetroStation dest = DestinationPlanner.resolveDestination(
                            line.mode(),
                            platform.bound(),
                            stations,
                            station.index(),
                            platform.selectedDestStationId());
                    String destLabel = dest != null
                            ? dest.name()
                            : ChatColor.stripColor(messages.format(sender, "command.info.arrival-only"));
                    messages.sendRaw(
                            sender,
                            "command.info.platform",
                            Integer.valueOf(platform.tagNumber()),
                            boundLabel,
                            platform.launchDirection().shortName(),
                            destLabel);
                }
            }
        }

        if (verbose) {
            for (MetroRouter router : routers) {
                BlockPos rp = router.signPos();
                String r0 = router.rule(0).isEmpty() ? "-" : router.rule(0).format();
                String r1 = router.rule(1).isEmpty() ? "-" : router.rule(1).format();
                messages.sendRaw(
                        sender,
                        "command.info.router-verbose",
                        Integer.valueOf(router.tagNumber()),
                        ctx.worlds().worldName(rp.worldId()),
                        Integer.valueOf(rp.x()),
                        Integer.valueOf(rp.y()),
                        Integer.valueOf(rp.z()),
                        r0,
                        r1);
            }
        }
    }

    private static int countPlatforms(MetroRegistry registry, List<MetroStation> stations) {
        int count = 0;
        for (MetroStation station : stations) {
            count += registry.platforms(station.id()).size();
        }
        return count;
    }

    private static String boundMessageKey(PlatformBound bound) {
        switch (bound) {
            case FORWARD:
                return "common.bound.forward";
            case BACKWARD:
                return "common.bound.backward";
            case BOTH:
            default:
                return "common.bound.both";
        }
    }
}
