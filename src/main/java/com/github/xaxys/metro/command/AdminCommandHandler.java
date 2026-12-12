package com.github.xaxys.metro.command;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Level;

import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;

import com.github.xaxys.metro.compat.CompatReport;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.service.OperationReport;
import com.github.xaxys.metro.state.MetroRegistry;

/**
 * Handles {@code /metro reload} and {@code /metro debug [on|off|compat|storage]}.
 */
final class AdminCommandHandler {

    private final CommandContext ctx;

    AdminCommandHandler(CommandContext ctx) {
        this.ctx = Objects.requireNonNull(ctx, "ctx");
    }

    void handleReload(CommandSender sender, List<String> args) {
        MessageService messages = ctx.messages();
        if (!ctx.permissions().canReload(sender)) {
            messages.send(sender, "common.no-permission");
            return;
        }
        if (args.size() != 1) {
            messages.send(sender, "command.usage.reload");
            return;
        }
        ctx.reload(sender);
    }

    void handleDebug(CommandSender sender, List<String> args) {
        MessageService messages = ctx.messages();
        if (!ctx.permissions().canReload(sender)) {
            messages.send(sender, "common.no-permission");
            return;
        }
        if (args.size() == 1) {
            String state = stateLabel(sender, ctx.isDebugEnabled());
            messages.send(sender, "command.debug.status", state);
            return;
        }
        if (args.size() != 2) {
            messages.send(sender, "command.usage.debug");
            return;
        }

        String option = args.get(1).toLowerCase(Locale.ROOT);
        if ("on".equals(option) || "off".equals(option)) {
            boolean enabled = "on".equals(option);
            ctx.setDebugEnabled(enabled);
            messages.send(sender, "command.debug.toggled", stateLabel(sender, enabled));
            String defaultState = messages.formatDefault(enabled ? "command.debug.state-on" : "command.debug.state-off");
            String plainLog = ChatColor.stripColor(messages.formatDefault("command.debug.toggled", defaultState));
            String actorName = (sender != null && sender.getName() != null && !sender.getName().isEmpty())
                    ? sender.getName()
                    : ctx.config().integration().coreProtectActorName();
            messages.log(Level.INFO, OperationReport.LOG_MUTATION_KEY, actorName, plainLog);
            return;
        }

        if ("compat".equals(option)) {
            CompatReport report = ctx.compatReport();
            String flavour = report.get("server.flavour").orElse(CompatReport.UNKNOWN);
            String mc = report.get("server.minecraft").orElse(CompatReport.UNKNOWN);
            String serverSummary = String.format(Locale.ROOT, "%1$s %2$s", flavour, mc);
            String signBinding = report.get("binding.sign-access").orElse(CompatReport.UNKNOWN);
            messages.send(sender, "command.debug.compat", serverSummary, signBinding);
            for (Map.Entry<String, String> entry : report.entries().entrySet()) {
                messages.sendRaw(sender, "command.debug.entry", entry.getKey(), entry.getValue());
            }
            return;
        }

        if ("storage".equals(option)) {
            MetroRegistry registry = ctx.registry();
            messages.send(
                    sender,
                    "command.debug.storage",
                    ctx.storageBackend(),
                    Integer.valueOf(registry.lineCount()),
                    Integer.valueOf(registry.stationCount()),
                    Integer.valueOf(registry.platformCount()),
                    Integer.valueOf(registry.routerCount()));
            for (Map.Entry<String, String> entry : ctx.storageDiagnostics().entrySet()) {
                messages.sendRaw(sender, "command.debug.entry", entry.getKey(), entry.getValue());
            }
            return;
        }

        messages.send(sender, "command.usage.debug");
    }

    private String stateLabel(CommandSender sender, boolean enabled) {
        return ctx.messages().format(sender, enabled ? "command.debug.state-on" : "command.debug.state-off");
    }
}
