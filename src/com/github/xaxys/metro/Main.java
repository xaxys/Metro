package com.github.xaxys.metro;

import com.github.xaxys.metro.config.Config;
import com.github.xaxys.metro.command.CommandHandler;
import com.github.xaxys.metro.listener.*;
import com.github.xaxys.metro.storage.DataBaseV2;
import com.github.xaxys.metro.storage.DataBase;
import com.github.xaxys.metro.storage.Migrator;
import com.github.xaxys.metro.util.LogUtil;
import org.bukkit.command.CommandExecutor;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

public class Main extends JavaPlugin implements CommandExecutor {

	public static final String PERM_RELOAD = "metro.reload";
	public static final String PERM_CREATE = "metro.create";
	public static final String PERM_SPEED = "metro.speed";
	public static final String PERM_USE = "metro.use";
	public static Main plugin;
	public static DataBase DB = null;

	@Override
	public void onEnable() {
		plugin = this;
		Config.initDefaults();

		Config.loadConfig();
		LogUtil.log("§bConfiguration loaded!");

		if (Migrator.migrateV1toV2(Config.DB_PATH, Config.DB_PATH_V2)) {
			LogUtil.log("§bDatabase successfully migrated from v1 to v2!");
		}

		DB = new DataBaseV2(Config.DB_PATH_V2).open();
		LogUtil.log(String.format("§b%d Lines, %d Stations, %d Router loaded!", DB.getLineSize(), DB.getStationSize(), DB.getRouterSize()));

		PluginManager pm = getServer().getPluginManager();
		getCommand("metro").setExecutor(new CommandHandler());
		pm.registerEvents(new BlockBreakListener(), this);
		pm.registerEvents(new BlockPhysicsListener(), this);
		pm.registerEvents(new PlayerInteractListener(), this);
		pm.registerEvents(new SignChangeListener(), this);
		pm.registerEvents(new VehicleDestroyListener(), this);
		pm.registerEvents(new VehicleEnterListener(), this);
		pm.registerEvents(new VehicleEntityCollisionListener(), this);
		pm.registerEvents(new VehicleExitListener(), this);
		pm.registerEvents(new VehicleMoveListener(), this);
		LogUtil.log("§bCommandHandler and EventListener registered!");
	}
	
	@Override
	public void onDisable() {
		HandlerList.unregisterAll();
		this.saveConfig();
		if (DB != null) DB.close();
	}

}
