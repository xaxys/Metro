package com.github.xaxys.metro.command;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

import org.bukkit.command.CommandSender;

import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.MetroLine;

/**
 * Handles {@code /metro remove <line|station|platform|router> ...} (spec 5).
 *
 * <p>Never accepts {@code force} or {@code --verbose}; removing a station's last platform via
 * {@code remove station <line> <station> <platform>} or {@code remove platform ...} always passes
 * {@code allowRemoveLastStation = false} so admins are directed to {@code remove station}.
 */
final class RemoveCommandHandler {

    private final CommandContext ctx;

    RemoveCommandHandler(CommandContext ctx) {
        this.ctx = Objects.requireNonNull(ctx, "ctx");
    }

    void handleRemove(CommandSender sender, List<String> args) {
        MessageService messages = ctx.messages();
        PermissionService perms = ctx.permissions();
        boolean eligible = perms.canActOnAnyLine(sender, PermissionService.LineAction.REMOVE, ctx.registry().lines())
                || (args.size() >= 3 && (perms.hasPerLineNode(sender, PermissionService.LineAction.REMOVE, args.get(2))
                        || perms.hasPerLineEditNode(sender, args.get(2))));
        if (!eligible) {
            messages.send(sender, "common.no-permission");
            return;
        }
        if (args.size() < 2) {
            messages.send(sender, "command.usage.remove");
            return;
        }
        String target = args.get(1).toLowerCase(Locale.ROOT);
        if ("line".equals(target)) {
            handleRemoveLine(sender, args);
        } else if ("station".equals(target)) {
            handleRemoveStation(sender, args);
        } else if ("platform".equals(target)) {
            handleRemovePlatform(sender, args);
        } else if ("router".equals(target)) {
            handleRemoveRouter(sender, args);
        } else {
            messages.send(sender, "command.usage.remove");
        }
    }

    private void handleRemoveLine(CommandSender sender, List<String> args) {
        MessageService messages = ctx.messages();
        if (args.size() < 3 || args.size() > 4) {
            messages.send(sender, "command.usage.remove-line");
            return;
        }
        boolean verbose = false;
        if (args.size() == 4) {
            if (!ArgReader.isVerboseWord(args.get(3))) {
                messages.send(sender, "command.usage.remove-line");
                return;
            }
            verbose = true;
        }
        MetroLine line = resolvePermittedLine(sender, args.get(2));
        if (line == null) {
            return;
        }
        ctx.metroService().removeLine(sender, line.name(), verbose);
    }

    private void handleRemoveStation(CommandSender sender, List<String> args) {
        MessageService messages = ctx.messages();
        if (args.size() < 4 || args.size() > 6) {
            messages.send(sender, "command.usage.remove-station");
            return;
        }
        String lineArg = args.get(2);
        String stationArg = args.get(3);
        String platformArg = null;
        boolean verbose = false;

        if (args.size() == 5) {
            String fifth = args.get(4);
            if (ArgReader.isVerboseWord(fifth)) {
                verbose = true;
            } else {
                platformArg = fifth;
            }
        } else if (args.size() == 6) {
            platformArg = args.get(4);
            if (!ArgReader.isVerboseWord(args.get(5))) {
                messages.send(sender, "command.usage.remove-station");
                return;
            }
            verbose = true;
        }

        MetroLine line = resolvePermittedLine(sender, lineArg);
        if (line == null) {
            return;
        }
        if (platformArg != null) {
            ctx.metroService().removePlatform(sender, line.name(), stationArg, platformArg, false, verbose);
        } else {
            ctx.metroService().removeStation(sender, line.name(), stationArg, verbose);
        }
    }

    private void handleRemovePlatform(CommandSender sender, List<String> args) {
        MessageService messages = ctx.messages();
        if (args.size() < 5 || args.size() > 6) {
            messages.send(sender, "command.usage.remove-platform");
            return;
        }
        boolean verbose = false;
        if (args.size() == 6) {
            if (!ArgReader.isVerboseWord(args.get(5))) {
                messages.send(sender, "command.usage.remove-platform");
                return;
            }
            verbose = true;
        }
        MetroLine line = resolvePermittedLine(sender, args.get(2));
        if (line == null) {
            return;
        }
        ctx.metroService().removePlatform(sender, line.name(), args.get(3), args.get(4), false, verbose);
    }

    private void handleRemoveRouter(CommandSender sender, List<String> args) {
        MessageService messages = ctx.messages();
        if (args.size() < 4 || args.size() > 5) {
            messages.send(sender, "command.usage.remove-router");
            return;
        }
        boolean verbose = false;
        if (args.size() == 5) {
            if (!ArgReader.isVerboseWord(args.get(4))) {
                messages.send(sender, "command.usage.remove-router");
                return;
            }
            verbose = true;
        }
        MetroLine line = resolvePermittedLine(sender, args.get(2));
        if (line == null) {
            return;
        }
        ctx.metroService().removeRouter(sender, line.name(), args.get(3), verbose);
    }

    private MetroLine resolvePermittedLine(CommandSender sender, String lineName) {
        MessageService messages = ctx.messages();
        PermissionService perms = ctx.permissions();
        MetroLine line = ctx.registry().lineByName(lineName);
        if (line == null) {
            boolean mayQuery = perms.hasGlobal(sender, PermissionService.LineAction.REMOVE)
                    || perms.hasPerLineNode(sender, PermissionService.LineAction.REMOVE, lineName)
                    || perms.hasPerLineEditNode(sender, lineName)
                    || perms.canActOnAnyLine(sender, PermissionService.LineAction.REMOVE, ctx.registry().lines());
            if (!mayQuery) {
                messages.send(sender, "common.no-permission");
                return null;
            }
            messages.send(sender, "common.line-not-found", lineName);
            return null;
        }
        if (!perms.can(sender, PermissionService.LineAction.REMOVE, line)) {
            messages.send(sender, "common.no-permission");
            return null;
        }
        return line;
    }
}
