package com.github.xaxys.metro.command;

import com.github.xaxys.metro.Main;
import com.github.xaxys.metro.config.Config;
import com.github.xaxys.metro.data.MetroLine;
import com.github.xaxys.metro.util.LogUtil;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.TabExecutor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class CommandHandler implements TabExecutor {

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        SuccessfulHandle:
        {
            if (args.length == 0) break SuccessfulHandle;
            if (args[0].equalsIgnoreCase("mode")) {

                if (!(sender instanceof ConsoleCommandSender) && !sender.hasPermission(Main.PERM_CREATE)) {
                    LogUtil.msg(sender, Config.MSG_NO_PERM);
                    return true;
                }

                if (args.length == 3) {

                    // switch a line to oneway/loop/normal line

                    MetroLine.LineMode mode = MetroLine.LineMode.Normal;
                    if (args[2].equalsIgnoreCase("l") || args[2].equalsIgnoreCase("loop")) {
                        mode = MetroLine.LineMode.Loop;
                    } else if (args[2].equalsIgnoreCase("o") || args[2].equalsIgnoreCase("oneway")) {
                        mode = MetroLine.LineMode.OneWay;
                    } else if (args[2].equalsIgnoreCase("n") || args[2].equalsIgnoreCase("normal")) {
                        mode = MetroLine.LineMode.Normal;
                    } else {
                        LogUtil.msg(sender, "Mode must be one of { normal | loop | oneway }");
                        return true;
                    }
                    if (Main.DB.setMode(args[1], mode)) {
                        LogUtil.msg(sender, String.format("MetroLine %s mode set to %s", args[1], mode));
                    } else {
                        LogUtil.msg(sender, String.format("MetroLine %s not found", args[1]));
                    }
                } else if (args.length == 2) {

                    // get oneway/loop/normal status of line

                    MetroLine.LineMode mode = Main.DB.getMode(args[1]);
                    if (mode != null) {
                        LogUtil.msg(sender, String.format("MetroLine %s mode is %s", args[1], mode));
                    } else {
                        LogUtil.msg(sender, String.format("MetroLine %s not found", args[1]));
                    }
                } else {
                    break SuccessfulHandle;
                }
            } else if (args[0].equalsIgnoreCase("speed")) {

                if (!(sender instanceof ConsoleCommandSender) && !sender.hasPermission(Main.PERM_SPEED)) {
                    sender.sendMessage(Config.MSG_NO_PERM);
                    break SuccessfulHandle;
                }

                if (args.length == 3) {

                    // set speed of line

                    double speed = Config.NORMAL_SPEED;
                    try {
                        speed = Double.parseDouble(args[2]);
                    } catch (NumberFormatException e) { }

                    if (Main.DB.setSpeed(args[1], speed)) {
                        sender.sendMessage(Config.MSG_DBG + "MetroLine " + args[1] + " speed set to " + speed);
                    } else {
                        sender.sendMessage(Config.MSG_DBG + "MetroLine " + args[1] + " not found");
                    }
                } else if (args.length == 2) {

                    // display speed of line

                    Double speed = Main.DB.getSpeed(args[1]);
                    if (speed != null) {
                        sender.sendMessage(Config.MSG_DBG + "MetroLine " + args[1] + " speed is " + speed);
                    } else {
                        sender.sendMessage(Config.MSG_DBG + "MetroLine " + args[1] + " not found");
                    }
                } else {
                    break SuccessfulHandle;
                }
            } else if (args[0].equalsIgnoreCase("reload")) {

                if (!(sender instanceof ConsoleCommandSender) && !sender.hasPermission(Main.PERM_RELOAD)) {
                    sender.sendMessage(Config.MSG_NO_PERM);
                    break SuccessfulHandle;
                }

                // reload configuration

                Config.loadConfig();
                sender.sendMessage("§aMetro plugin reloaded!");
            } else if (args[0].equalsIgnoreCase("debug")) {

                if (!(sender instanceof ConsoleCommandSender) && !sender.hasPermission(Main.PERM_RELOAD)) {
                    sender.sendMessage(Config.MSG_NO_PERM);
                    break SuccessfulHandle;
                }

                if (args.length == 1) {
                    // enable/disable debug mode
                    Config.DEBUG = !Config.DEBUG;
                    Config.config.set("debug", Config.DEBUG);
                    sender.sendMessage("§aMetro plugin debug set to " + Config.DEBUG);
                } else if (args.length == 2 && args[1].equalsIgnoreCase("db")) {
                    // print database info
                    sender.sendMessage(Main.DB.toString());
                } else {
                    break SuccessfulHandle;
                }
            }
            return true;
        }

        UnsuccessfulHandle:
        {
            sender.sendMessage(Config.MSG_USAGE);
            return true;
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1) {
            List<String> subCommands = new ArrayList<>();
            if (sender.hasPermission(Main.PERM_CREATE)) {
                subCommands.add("mode");
            }
            if (sender.hasPermission(Main.PERM_SPEED)) {
                subCommands.add("speed");
            }
            if (sender.hasPermission(Main.PERM_RELOAD)) {
                subCommands.add("reload");
            }
            return subCommands;
        } else if (args.length == 2) {
            if (args[0].equals("mode") || args[0].equals("speed")) {
                return new ArrayList<>(Main.DB.getLineNames());
            }
        } else if (args.length == 3) {
            if (args[0].equals("mode")) {
                return Arrays.asList("normal", "loop", "oneway");
            } else if (args[0].equals("speed")) {
                return Arrays.asList("[double value]");
            }
        }
        return Collections.emptyList();
    }
}
