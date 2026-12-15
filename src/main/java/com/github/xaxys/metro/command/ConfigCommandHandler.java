package com.github.xaxys.metro.command;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import org.bukkit.command.CommandSender;

import com.github.xaxys.metro.config.ConfigService;
import com.github.xaxys.metro.i18n.MessageService;

/**
 * Handles {@code /metro config [list [category]|get <key>|set <key> <value>]}.
 */
final class ConfigCommandHandler {

    private final CommandContext ctx;

    ConfigCommandHandler(CommandContext ctx) {
        this.ctx = Objects.requireNonNull(ctx, "ctx");
    }

    void handleConfig(CommandSender sender, List<String> args) {
        MessageService messages = ctx.messages();
        if (!ctx.permissions().canConfigureGlobal(sender)) {
            messages.send(sender, "common.no-permission");
            return;
        }
        ConfigService service = ctx.configService();
        if (service == null) {
            messages.send(sender, "command.config.unavailable");
            return;
        }
        if (args.size() == 1) {
            listSettings(sender, service, null);
            return;
        }
        String action = args.get(1).toLowerCase(Locale.ROOT);
        if ("list".equals(action)) {
            if (args.size() == 2) {
                listSettings(sender, service, null);
                return;
            }
            if (args.size() == 3) {
                ConfigService.Category cat = ConfigService.Category.parse(args.get(2));
                if (cat == null) {
                    messages.send(sender, "command.config.unknown-category", args.get(2));
                    return;
                }
                listSettings(sender, service, cat);
                return;
            }
            messages.send(sender, "command.usage.config");
            return;
        }
        if ("get".equals(action)) {
            if (args.size() != 3) {
                messages.send(sender, "command.usage.config");
                return;
            }
            String rawKey = args.get(2);
            ConfigService.SettingDef def = service.findSetting(rawKey);
            if (def == null) {
                messages.send(sender, "command.config.unknown-key", rawKey);
                return;
            }
            String val = service.currentValue(def.key());
            messages.send(sender, "command.config.get", def.key(), val);
            return;
        }
        if ("set".equals(action)) {
            if (args.size() != 4) {
                messages.send(sender, "command.usage.config");
                return;
            }
            String rawKey = args.get(2);
            String rawValue = args.get(3);
            ConfigService.UpdateResult result = service.setSingle(sender, rawKey, rawValue);
            if (!result.success()) {
                messages.send(sender, result.error());
                return;
            }
            if (result.noChanges()) {
                ConfigService.SettingDef def = service.findSetting(rawKey);
                String key = def != null ? def.key() : rawKey;
                messages.send(sender, "command.config.unchanged", key, service.currentValue(key));
                return;
            }
            for (Map.Entry<String, String> entry : result.changedEntries().entrySet()) {
                messages.send(sender, "command.config.updated", entry.getKey(), entry.getValue());
            }
            return;
        }
        messages.send(sender, "command.usage.config");
    }

    private void listSettings(CommandSender sender, ConfigService service, ConfigService.Category category) {
        MessageService messages = ctx.messages();
        List<ConfigService.SettingDef> defs = service.settingsInCategory(category);
        if (category == null) {
            messages.send(sender, "command.config.list-header", Integer.valueOf(defs.size()));
        } else {
            messages.send(
                    sender,
                    "command.config.list-category-header",
                    category.key(),
                    Integer.valueOf(defs.size()));
        }
        for (ConfigService.SettingDef def : defs) {
            String value = service.currentValue(def.key());
            messages.sendRaw(sender, "command.config.entry", def.key(), value);
        }
    }
}
