package com.github.xaxys.metro.command;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.bukkit.command.CommandSender;

import com.github.xaxys.metro.config.FareConfig;
import com.github.xaxys.metro.fare.FareCalculator;
import com.github.xaxys.metro.fare.FareService;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.service.OperationReport;

/**
 * Handles {@code /metro mode <line> [normal|loop|oneway]}, {@code /metro speed <line> [value]},
 * {@code /metro fare <line> [price|default|public|private]},
 * {@code /metro trust <line> <player>}, {@code /metro untrust <line> <player>},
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
                || (args.size() >= 2 && hasPerLineMatch(sender, PermissionService.LineAction.MODE, args.get(1)));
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
                || (args.size() >= 2 && hasPerLineMatch(sender, PermissionService.LineAction.SPEED, args.get(1)));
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

    void handleFare(CommandSender sender, List<String> args) {
        MessageService messages = ctx.messages();
        PermissionService perms = ctx.permissions();
        boolean eligible = perms.canInfo(sender)
                || perms.canActOnAnyLine(sender, PermissionService.LineAction.FARE, ctx.registry().lines())
                || (args.size() >= 2 && hasPerLineMatch(sender, PermissionService.LineAction.FARE, args.get(1)));
        if (!eligible) {
            messages.send(sender, "common.no-permission");
            return;
        }
        if (args.size() < 2 || args.size() > 3) {
            messages.send(sender, "command.usage.fare");
            return;
        }
        String lineName = args.get(1);
        MetroLine line = ctx.registry().lineByName(lineName);

        if (args.size() == 2) {
            if (line == null) {
                if (!canInspectOrManage(sender, PermissionService.LineAction.FARE, lineName)) {
                    messages.send(sender, "common.no-permission");
                    return;
                }
                messages.send(sender, "common.line-not-found", lineName);
                return;
            }
            if (!perms.canViewLineConfig(sender, PermissionService.LineAction.FARE, line)) {
                messages.send(sender, "common.no-permission");
                return;
            }
            FareConfig fareConfig = ctx.config().fare();
            double effective = FareCalculator.resolveUnitPrice(fareConfig, line);
            String priceText = line.fareOverride() != null
                    ? line.fareOverride().toPlainString()
                    : FareService.formatPlainMoney(effective);
            String sourceLabel = messages.format(
                    sender,
                    line.fareOverride() != null ? "command.fare.source-override" : "command.fare.source-default");
            messages.send(sender, "command.fare.current", line.name(), priceText, sourceLabel);
            return;
        }

        if (line == null) {
            if (!canMutateUnknownLine(sender, PermissionService.LineAction.FARE, lineName)) {
                messages.send(sender, "common.no-permission");
                return;
            }
            messages.send(sender, "common.line-not-found", lineName);
            return;
        }
        String rawArg = args.get(2);
        if (!perms.canConfigureFare(sender, line)) {
            messages.send(sender, "common.no-permission");
            return;
        }

        if ("default".equalsIgnoreCase(rawArg)) {
            OperationReport report = ctx.metroService().setLineFareOverride(sender, line.name(), null);
            if (report.success()) {
                ctx.notifyLineFareChanged(line.id());
            }
            return;
        }

        BigDecimal price;
        try {
            price = MetroLine.parseFareOverride(rawArg);
        } catch (IllegalArgumentException e) {
            messages.send(sender, "command.fare.invalid-price", rawArg);
            return;
        }

        if (!perms.hasGlobal(sender, PermissionService.LineAction.FARE)) {
            FareConfig fareConfig = ctx.config().fare();
            double minPrice = fareConfig.minPrice();
            double maxPrice = fareConfig.maxPrice();
            if (price.compareTo(BigDecimal.valueOf(minPrice)) < 0) {
                messages.send(
                        sender,
                        "command.fare.price-below-min",
                        rawArg,
                        FareService.formatPlainMoney(minPrice));
                return;
            }
            if (maxPrice > 0.0 && price.compareTo(BigDecimal.valueOf(maxPrice)) > 0) {
                messages.send(
                        sender,
                        "command.fare.price-above-max",
                        rawArg,
                        FareService.formatPlainMoney(maxPrice));
                return;
            }
        }

        OperationReport report = ctx.metroService().setLineFareOverride(sender, line.name(), price);
        if (report.success()) {
            ctx.notifyLineFareChanged(line.id());
        }
    }

    void handleOwner(CommandSender sender, List<String> args) {
        MessageService messages = ctx.messages();
        PermissionService perms = ctx.permissions();
        boolean eligible = perms.canInfo(sender)
                || perms.canActOnAnyLine(sender, PermissionService.LineAction.OWNER, ctx.registry().lines())
                || (args.size() >= 2 && hasPerLineMatch(sender, PermissionService.LineAction.OWNER, args.get(1)));
        if (!eligible) {
            messages.send(sender, "common.no-permission");
            return;
        }
        if (args.size() < 2 || args.size() > 3) {
            messages.send(sender, "command.usage.owner");
            return;
        }
        String lineName = args.get(1);
        MetroLine line = ctx.registry().lineByName(lineName);

        if (args.size() == 2) {
            if (line == null) {
                if (!canInspectOrManage(sender, PermissionService.LineAction.OWNER, lineName)) {
                    messages.send(sender, "common.no-permission");
                    return;
                }
                messages.send(sender, "common.line-not-found", lineName);
                return;
            }
            if (!perms.canViewLineConfig(sender, PermissionService.LineAction.OWNER, line)) {
                messages.send(sender, "common.no-permission");
                return;
            }
            String creatorLabel;
            if (line.creatorUuid() != null) {
                String resolved = ctx.players().nameForUuid(line.creatorUuid());
                creatorLabel = (resolved != null && !resolved.isEmpty()) ? resolved : line.creatorUuid().toString();
            } else {
                creatorLabel = messages.format(sender, "ui.button.creator-none");
            }
            messages.send(
                    sender,
                    "command.owner.current",
                    line.name(),
                    creatorLabel,
                    Integer.valueOf(line.managers().size()));
            return;
        }

        if (line == null) {
            if (!canMutateUnknownLine(sender, PermissionService.LineAction.OWNER, lineName)) {
                messages.send(sender, "common.no-permission");
                return;
            }
            messages.send(sender, "common.line-not-found", lineName);
            return;
        }

        String targetArg = args.get(2);
        if (isServerTarget(targetArg)) {
            if (!perms.canTransferToServer(sender, line)) {
                messages.send(sender, "common.no-permission");
                return;
            }
            OperationReport report = ctx.metroService().transferLineCreator(sender, line.name(), null, null);
            if (report.success()) {
                ctx.notifyLineFareChanged(line.id());
            }
            return;
        }

        if (!perms.canTransferCreator(sender, line)) {
            messages.send(sender, "common.no-permission");
            return;
        }

        CommandContext.ResolvedPlayer resolved = resolveTargetPlayer(targetArg, line);
        if (resolved == null) {
            messages.send(sender, "command.trust.player-not-found", targetArg);
            return;
        }
        OperationReport report = ctx.metroService().transferLineCreator(
                sender, line.name(), resolved.uuid(), resolved.name());
        if (report.success()) {
            ctx.notifyLineFareChanged(line.id());
        }
    }

    static boolean isServerTarget(String raw) {
        return raw != null && ("server".equalsIgnoreCase(raw) || "none".equalsIgnoreCase(raw));
    }

    void handleTrust(CommandSender sender, List<String> args) {
        MessageService messages = ctx.messages();
        PermissionService perms = ctx.permissions();
        boolean eligible = perms.canActOnAnyLine(sender, PermissionService.LineAction.TRUST, ctx.registry().lines())
                || (args.size() >= 2 && hasPerLineMatch(sender, PermissionService.LineAction.TRUST, args.get(1)));
        if (!eligible) {
            messages.send(sender, "common.no-permission");
            return;
        }
        if (args.size() != 3) {
            messages.send(sender, "command.usage.trust");
            return;
        }
        String lineName = args.get(1);
        MetroLine line = ctx.registry().lineByName(lineName);
        if (line == null) {
            if (!canMutateUnknownLine(sender, PermissionService.LineAction.TRUST, lineName)) {
                messages.send(sender, "common.no-permission");
                return;
            }
            messages.send(sender, "common.line-not-found", lineName);
            return;
        }
        if (!perms.canManageTrust(sender, line)) {
            messages.send(sender, "common.no-permission");
            return;
        }

        String targetArg = args.get(2);
        CommandContext.ResolvedPlayer resolved = resolveTargetPlayer(targetArg, null);
        if (resolved == null) {
            messages.send(sender, "command.trust.player-not-found", targetArg);
            return;
        }
        ctx.metroService().addLineManager(sender, line.name(), resolved.uuid(), resolved.name());
    }

    void handleUntrust(CommandSender sender, List<String> args) {
        MessageService messages = ctx.messages();
        PermissionService perms = ctx.permissions();
        boolean eligible = perms.canActOnAnyLine(sender, PermissionService.LineAction.TRUST, ctx.registry().lines())
                || (args.size() >= 2 && hasPerLineMatch(sender, PermissionService.LineAction.TRUST, args.get(1)));
        if (!eligible) {
            messages.send(sender, "common.no-permission");
            return;
        }
        if (args.size() != 3) {
            messages.send(sender, "command.usage.untrust");
            return;
        }
        String lineName = args.get(1);
        MetroLine line = ctx.registry().lineByName(lineName);
        if (line == null) {
            if (!canMutateUnknownLine(sender, PermissionService.LineAction.TRUST, lineName)) {
                messages.send(sender, "common.no-permission");
                return;
            }
            messages.send(sender, "common.line-not-found", lineName);
            return;
        }
        if (!perms.canManageTrust(sender, line)) {
            messages.send(sender, "common.no-permission");
            return;
        }

        String targetArg = args.get(2);
        CommandContext.ResolvedPlayer resolved = resolveTargetPlayer(targetArg, line);
        if (resolved == null) {
            messages.send(sender, "command.trust.player-not-found", targetArg);
            return;
        }
        ctx.metroService().removeLineManager(sender, line.name(), resolved.uuid(), resolved.name());
    }

    void handleUpdate(CommandSender sender, List<String> args) {
        MessageService messages = ctx.messages();
        PermissionService perms = ctx.permissions();
        boolean eligible = perms.canActOnAnyLine(sender, PermissionService.LineAction.UPDATE, ctx.registry().lines())
                || (args.size() >= 2 && hasPerLineMatch(sender, PermissionService.LineAction.UPDATE, args.get(1)));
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

    private CommandContext.ResolvedPlayer resolveTargetPlayer(String rawToken, MetroLine untrustLine) {
        if (rawToken == null) {
            return null;
        }
        String trimmed = rawToken.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        CommandContext.PlayerLookup lookup = ctx.players();

        // 1. Direct UUID literal (never triggers blocking network calls).
        UUID parsedUuid = tryParseUuid(trimmed);
        if (parsedUuid != null) {
            String displayName = lookup.nameForUuid(parsedUuid);
            return new CommandContext.ResolvedPlayer(parsedUuid, displayName);
        }

        // 2. For untrust, match existing managers first so offline/renamed managers can always be removed.
        if (untrustLine != null) {
            for (UUID managerId : untrustLine.managers()) {
                String knownName = lookup.nameForUuid(managerId);
                if (knownName != null && knownName.equalsIgnoreCase(trimmed)) {
                    return new CommandContext.ResolvedPlayer(managerId, knownName);
                }
            }
        }

        // 3. Online player exact/case-insensitive match.
        CommandContext.ResolvedPlayer online = lookup.findOnline(trimmed);
        if (online != null) {
            return online;
        }

        // 4. Known offline player who has played before (strictly local cache, zero Mojang HTTP lookup).
        return lookup.findKnownOffline(trimmed);
    }

    private static UUID tryParseUuid(String token) {
        if (token.length() != 36 || token.indexOf('-') < 0) {
            return null;
        }
        try {
            return UUID.fromString(token);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private boolean hasPerLineMatch(CommandSender sender, PermissionService.LineAction action, String lineName) {
        PermissionService perms = ctx.permissions();
        return perms.hasPerLineNode(sender, action, lineName) || perms.hasPerLineEditNode(sender, lineName);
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
                || hasPerLineMatch(sender, action, lineName)
                || perms.canActOnAnyLine(sender, action, ctx.registry().lines());
    }
}
