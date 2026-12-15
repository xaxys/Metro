package com.github.xaxys.metro.command;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import com.github.xaxys.metro.i18n.MessageService;

/**
 * Root {@link TabExecutor} for {@code /metro} (spec 5).
 *
 * <p>Tokenizes arguments via {@link ArgReader} (preserving quoted multi-word station names and
 * {@code #<index>} selectors), routes subcommands to modular handlers, and delegates tab
 * completion to {@link Completions}.
 */
public final class MetroCommand implements TabExecutor {

    private final CommandContext ctx;
    private final InfoCommandHandler infoHandler;
    private final LineConfigCommandHandler lineConfigHandler;
    private final RemoveCommandHandler removeHandler;
    private final AdminCommandHandler adminHandler;
    private final ConfigCommandHandler configHandler;
    private final Completions completions;

    public MetroCommand(CommandContext ctx) {
        this.ctx = Objects.requireNonNull(ctx, "ctx");
        this.infoHandler = new InfoCommandHandler(ctx);
        this.lineConfigHandler = new LineConfigCommandHandler(ctx);
        this.removeHandler = new RemoveCommandHandler(ctx);
        this.adminHandler = new AdminCommandHandler(ctx);
        this.configHandler = new ConfigCommandHandler(ctx);
        this.completions = new Completions(ctx);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] rawArgs) {
        MessageService messages = ctx.messages();
        ArgReader.ParseResult parsed = ArgReader.parse(rawArgs);
        if (!parsed.isSuccess()) {
            messages.send(sender, parsed.errorKey());
            return true;
        }
        List<String> args = parsed.tokens();
        if (args.isEmpty()) {
            handleRoot(sender);
            return true;
        }

        String sub = args.get(0).toLowerCase(Locale.ROOT);
        if ("help".equals(sub)) {
            sendHelp(sender);
            return true;
        }
        if ("admin".equals(sub)) {
            handleAdminPanel(sender, args);
            return true;
        }
        if ("list".equals(sub)) {
            infoHandler.handleList(sender, args);
            return true;
        }
        if ("info".equals(sub)) {
            infoHandler.handleInfo(sender, args);
            return true;
        }
        if ("mode".equals(sub)) {
            lineConfigHandler.handleMode(sender, args);
            return true;
        }
        if ("speed".equals(sub)) {
            lineConfigHandler.handleSpeed(sender, args);
            return true;
        }
        if ("fare".equals(sub)) {
            lineConfigHandler.handleFare(sender, args);
            return true;
        }
        if ("owner".equals(sub)) {
            lineConfigHandler.handleOwner(sender, args);
            return true;
        }
        if ("trust".equals(sub)) {
            lineConfigHandler.handleTrust(sender, args);
            return true;
        }
        if ("untrust".equals(sub)) {
            lineConfigHandler.handleUntrust(sender, args);
            return true;
        }
        if ("update".equals(sub)) {
            lineConfigHandler.handleUpdate(sender, args);
            return true;
        }
        if ("remove".equals(sub)) {
            removeHandler.handleRemove(sender, args);
            return true;
        }
        if ("config".equals(sub)) {
            configHandler.handleConfig(sender, args);
            return true;
        }
        if ("reload".equals(sub)) {
            adminHandler.handleReload(sender, args);
            return true;
        }
        if ("debug".equals(sub)) {
            adminHandler.handleDebug(sender, args);
            return true;
        }

        messages.send(sender, "common.unknown-command", args.get(0));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return completions.complete(sender, args);
    }

    private void handleRoot(CommandSender sender) {
        CommandContext.PanelOpener opener = ctx.panelOpener();
        if (!(sender instanceof Player) || !ctx.config().gui().enabled() || opener == null) {
            sendHelp(sender);
            return;
        }
        Player player = (Player) sender;
        PermissionService perms = ctx.permissions();
        if (perms.isAdmin(player)
                || perms.canConfigureGlobal(player)
                || perms.canManageAnyLine(player, ctx.registry().lines())) {
            opener.openLineBrowser(player, true);
        } else if (perms.canInfo(player)) {
            opener.openLineBrowser(player, false);
        } else {
            ctx.messages().send(sender, "common.no-permission");
        }
    }

    private void handleAdminPanel(CommandSender sender, List<String> args) {
        MessageService messages = ctx.messages();
        if (!(sender instanceof Player)) {
            messages.send(sender, "common.player-only");
            return;
        }
        Player player = (Player) sender;
        PermissionService perms = ctx.permissions();
        if (!perms.isAdmin(player)
                && !perms.canConfigureGlobal(player)
                && !perms.canManageAnyLine(player, ctx.registry().lines())) {
            messages.send(sender, "common.no-permission");
            return;
        }
        if (args.size() != 1) {
            messages.send(sender, "command.usage.admin");
            return;
        }
        CommandContext.PanelOpener opener = ctx.panelOpener();
        if (!ctx.config().gui().enabled() || opener == null) {
            messages.send(sender, "ui.disabled");
            return;
        }
        opener.openLineBrowser(player, true);
    }

    private void sendHelp(CommandSender sender) {
        MessageService messages = ctx.messages();
        messages.sendRaw(sender, "command.help.header");
        messages.sendLines(sender, "command.usage.root");
        messages.sendRaw(sender, "command.help.footer");
    }
}
