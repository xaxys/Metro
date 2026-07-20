package com.github.xaxys.metro.config;

import com.github.xaxys.metro.Main;
import com.github.xaxys.metro.util.LogUtil;
import org.bukkit.configuration.Configuration;
import org.bukkit.configuration.MemoryConfiguration;

import java.io.File;
import java.util.Arrays;
import java.util.List;

public class Config {

	// Global Config Settings:
	public static boolean DEBUG;
	public static String TITLE;
	public static String ERROR;
	public static int ADJUST_LENGTH = 12;
	public static int BUFFER_LENGTH = 3;
	public static double ASCENDING_MAX_SPEED = 0.6;
	public static double DESCENDING_MAX_SPEED = 1.2;
	public static int LINE_CACHE_SIZE = 128;
	public static int STATION_CACHE_SIZE = 128;
	public static int ROUTER_CACHE_SIZE = 128;
	public static List<String> DISABLE_WORLDS;

	// Constants:
	public static final String L_ST = "§8> §5";
	public static final String L_END = " §8<";
	public static final String MSG_DBG = "§e[Metro] §r";
	public static final String MSG_ERR_ST = "§e[Metro] §eError in §b";
	public static final String MSG_ERR_MID = "§e: §c";
	public static final String MSG_NO_PERM = "§cYou don't have permission for this";
	public static final String CONFIG_PATH = "plugins/Metro/config.yml";
	public static final String DB_PATH = "plugins/Metro/db.bin";
	public static final String DB_PATH_V2 = "plugins/Metro/db_v2.bin";
	public static final double NORMAL_SPEED = 0.4;
	public static final String[] MSG_USAGE = new String[] {
			"§cUsage: /metro reload",
			"§cUsage: /metro mode <MetroLine Name> [normal|loop|oneway]",
			"§cUsage: /metro speed <MetroLine Name> [double value]",
	};
	
	public static MemoryConfiguration defaults = new MemoryConfiguration();
	public static Configuration config = null;

	public static void initDefaults() {
		defaults.set("debug", false);
		defaults.set("title", "&a[&3&lMetro&a]");
		defaults.set("error", "[&4Wrong Metro Format&r]");
		defaults.set("ascending_speed", 0.6);
		defaults.set("descending_speed", 1.2);
		defaults.set("adjust_length", 12);
		defaults.set("buffer_length", 3);
		defaults.set("line_cache_size", 128);
		defaults.set("station_cache_size", 1024);
		defaults.set("router_cache_size", 4096);
		defaults.set("disabled_worlds", Arrays.asList("disabled_world"));
	}

	public static void loadConfig() {
		try {
			File path = new File(CONFIG_PATH);
			if (!path.exists()) {
				Main.plugin.saveDefaultConfig();
			}
			config = Main.plugin.getConfig();
			config.setDefaults(defaults);

			// Load Global Settings:
			DEBUG = config.getBoolean("debug");
			TITLE = c(config.getString("title"));
			ERROR = c(config.getString("error"));
			ASCENDING_MAX_SPEED = config.getDouble("ascending_speed");
			DESCENDING_MAX_SPEED = config.getDouble("descending_speed");
			ADJUST_LENGTH = config.getInt("adjust_length");
			BUFFER_LENGTH = config.getInt("buffer_length");
			LINE_CACHE_SIZE = config.getInt("line_cache_size");
			STATION_CACHE_SIZE = config.getInt("station_cache_size");
			ROUTER_CACHE_SIZE = config.getInt("router_cache_size");
			DISABLE_WORLDS = config.getStringList("disabled_worlds");
		} catch (Exception e) {
			LogUtil.err("loadConfig", "Caught Exception: " + e.getMessage());
		}
	}

	public static String c(String s) {
		return s.replace("&", "§");
	}
}