package com.github.xaxys.metro.command;

import java.util.List;
import java.util.Objects;

import org.bukkit.command.CommandSender;

import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroLine;

/**
 * Handles {@code /metro mode <line> [normal|loop|oneway]}, {@code /metro speed <line> [value]},
 * and {@code /metro update [line] [verbose]}.
 */
final class LineConfigCommandHandler {

    private final CommandContext ctx;

    LineConfigCommandHandler(CommandContext ctx) {
        this.ctx = Objects.requireNonNull(ctx, "ctx");
    }

    void handleMode(CommandSender sender, List<String> args) {
        MessageService messages = ctx.messages();
        PermissionService perms = ctx.permissions();
        boolean eligible = perms.canInfo(sender)
                || perms.canActOnAnyLine(sender, PermissionService.LineAction.MODE, ctx.registry().lines())
                || (args.size() >= 2 && perms.hasPerLineNode(sender, PermissionService.LineAction.MODE, args.get(1)));
        if (!eligible) {
            messages.send(sender, "common.no-permission");
            return;
        }
        if (args.size() < 2 || args.size() > 3) {
            messages.send(sender, "command.usage.mode");
            return;
        }
        String lineName = args.get(1);
        MetroLine line = ctx.registry().lineByName(lineName);

        if (args.size() == 2) {
            if (line == null) {
                if (!canInspectOrManage(sender, PermissionService.LineAction.MODE, lineName)) {
                    messages.send(sender, "common.no-permission");
                    return;
                }
                messages.send(sender, "common.line-not-found", lineName);
                return;
            }
            if (!perms.canViewLineConfig(sender, PermissionService.LineAction.MODE, line)) {
                messages.send(sender, "common.no-permission");
                return;
            }
            String modeLabel = messages.format(sender, "common.mode." + line.mode().key());
            messages.send(sender, "command.mode.current", line.name(), modeLabel);
            return;
        }

        if (line == null) {
            if (!canMutateUnknownLine(sender, PermissionService.LineAction.MODE, lineName)) {
                messages.send(sender, "common.no-permission");
                return;
            }
            messages.send(sender, "common.line-not-found", lineName);
            return;
        }
        if (!perms.can(sender, PermissionService.LineAction.MODE, line)) {
            messages.send(sender, "common.no-permission");
            return;
        }
        String rawMode = args.get(2);
        LineMode mode = LineMode.parse(rawMode);
        if (mode == null) {
            messages.send(sender, "common.invalid-mode", rawMode);
            return;
        }
        ctx.metroService().setLineMode(sender, line.name(), mode);
        ctx.notifyLineRefreshed(line.id());
    }

    void handleSpeed(CommandSender sender, List<String> args) {
        MessageService messages = ctx.messages();
        PermissionService perms = ctx.permissions();
        boolean eligible = perms.canInfo(sender)
                || perms.canActOnAnyLine(sender, PermissionService.LineAction.SPEED, ctx.registry().lines())
                || (args.size() >= 2 && perms.hasPerLineNode(sender, PermissionService.LineAction.SPEED, args.get(1)));
        if (!eligible) {
            messages.send(sender, "common.no-permission");
            return;
        }
        if (args.size() < 2 || args.size() > 3) {
            messages.send(sender, "command.usage.speed");
            return;
        }
        String lineName = args.get(1);
        MetroLine line = ctx.registry().lineByName(lineName);

        if (args.size() == 2) {
            if (line == null) {
                if (!canInspectOrManage(sender, PermissionService.LineAction.SPEED, lineName)) {
                    messages.send(sender, "common.no-permission");
                    return;
                }
                messages.send(sender, "common.line-not-found", lineName);
                return;
            }
            if (!perms.canViewLineConfig(sender, PermissionService.LineAction.SPEED, line)) {
                messages.send(sender, "common.no-permission");
                return;
            }
            messages.send(sender, "command.speed.current", line.name(), Double.valueOf(line.speed()));
            return;
        }

        if (line == null) {
            if (!canMutateUnknownLine(sender, PermissionService.LineAction.SPEED, lineName)) {
                messages.send(sender, "common.no-permission");
                return;
            }
            messages.send(sender, "common.line-not-found", lineName);
            return;
        }
        if (!perms.can(sender, PermissionService.LineAction.SPEED, line)) {
            messages.send(sender, "common.no-permission");
            return;
        }
        String rawSpeed = args.get(2);
        double speed;
        try {
            speed = Double.parseDouble(rawSpeed);
        } catch (NumberFormatException e) {
            messages.send(sender, "common.invalid-number", rawSpeed);
            return;
        }
        ctx.metroService().setLineSpeed(sender, line.name(), speed);
    }

    void handleUpdate(CommandSender sender, List<String> args) {
        MessageService messages = ctx.messages();
        PermissionService perms = ctx.permissions();
        boolean eligible = perms.canActOnAnyLine(sender, PermissionService.LineAction.UPDATE, ctx.registry().lines())
                || (args.size() >= 2 && perms.hasPerLineNode(sender, PermissionService.LineAction.UPDATE, args.get(1)));
        if (!eligible) {
            messages.send(sender, "common.no-permission");
            return;
        }
        if (args.size() > 3) {
            messages.send(sender, "command.usage.update");
            return;
        }
        if (args.size() == 1) {
            if (!perms.hasGlobal(sender, PermissionService.LineAction.UPDATE)) {
                messages.send(sender, "common.no-permission");
                return;
            }
            ctx.metroService().updateLine(sender, null, false);
            ctx.notifyLineRefreshed(null);
            return;
        }

        if (args.size() == 2) {
            String first = args.get(1);
            MetroLine line = ctx.registry().lineByName(first);
            if (line == null && ArgReader.isVerboseWord(first)) {
                if (!perms.hasGlobal(sender, PermissionService.LineAction.UPDATE)) {
                    messages.send(sender, "common.no-permission");
                    return;
                }
                ctx.metroService().updateLine(sender, null, true);
                ctx.notifyLineRefreshed(null);
                return;
            }
            if (line == null) {
                if (!canMutateUnknownLine(sender, PermissionService.LineAction.UPDATE, first)) {
                    messages.send(sender, "common.no-permission");
                    return;
                }
                messages.send(sender, "common.line-not-found", first);
                return;
            }
            if (!perms.can(sender, PermissionService.LineAction.UPDATE, line)) {
                messages.send(sender, "common.no-permission");
                return;
            }
            ctx.metroService().updateLine(sender, line.name(), false);
            ctx.notifyLineRefreshed(line.id());
            return;
        }

        // args.size() == 3: /metro update <line> verbose
        if (!ArgReader.isVerboseWord(args.get(2))) {
            messages.send(sender, "command.usage.update");
            return;
        }
        String lineName = args.get(1);
        MetroLine line = ctx.registry().lineByName(lineName);
        if (line == null) {
            if (!canMutateUnknownLine(sender, PermissionService.LineAction.UPDATE, lineName)) {
                messages.send(sender, "common.no-permission");
                return;
            }
            messages.send(sender, "common.line-not-found", lineName);
            return;
        }
        if (!perms.can(sender, PermissionService.LineAction.UPDATE, line)) {
            messages.send(sender, "common.no-permission");
            return;
        }
        ctx.metroService().updateLine(sender, line.name(), true);
        ctx.notifyLineRefreshed(line.id());
    }

    private boolean canInspectOrManage(
            CommandSender sender,
            PermissionService.LineAction action,
            String lineName) {
        return ctx.permissions().canInfo(sender) || canMutateUnknownLine(sender, action, lineName);
    }

    private boolean canMutateUnknownLine(
            CommandSender sender,
            PermissionService.LineAction action,
            String lineName) {
        PermissionService perms = ctx.permissions();
        return perms.hasGlobal(sender, action)
                || perms.hasPerLineNode(sender, action, lineName)
                || perms.canActOnAnyLine(sender, action, ctx.registry().lines());
    }
}
