package com.github.xaxys.metro.util;

import com.github.xaxys.metro.Main;
import com.github.xaxys.metro.config.Config;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

public class LogUtil {
    public static void log(String str) {
        String msg = Config.MSG_DBG + str;
        Bukkit.getConsoleSender().sendMessage(msg);
    }

    public static void dbg(String str) {
        if (Config.DEBUG) {
            String msg = Config.MSG_DBG + str;
            Bukkit.getConsoleSender().sendMessage(msg);
            Bukkit.getOnlinePlayers()
                    .parallelStream()
                    .filter(p -> p.hasPermission(Main.PERM_RELOAD))
                    .forEach(p -> p.sendMessage(msg));
        }
    }

    public static void err(String func, String cause) {
        String msg = Config.MSG_ERR_ST + func + Config.MSG_ERR_MID + cause;
        Bukkit.getConsoleSender().sendMessage(msg);
        if (Config.DEBUG) {
            Bukkit.getOnlinePlayers()
                    .parallelStream()
                    .filter(p -> p.hasPermission(Main.PERM_RELOAD))
                    .forEach(p -> p.sendMessage(msg));
        }
    }

    public static void msg(CommandSender p, String str) {
        String msg = Config.MSG_DBG + str;
        p.sendMessage(msg);
    }
}
