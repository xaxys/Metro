package com.github.xaxys.metro.integration.protection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import com.github.xaxys.metro.compat.reflect.MethodHandleCache;
import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.SemanticVersion;
import com.github.xaxys.metro.config.IntegrationConfig;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

class ProtectionHooksTest {

    private static Player mockPlayer(UUID id, String name) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn(name);
        return player;
    }

    private static Location mockLocation(String worldName) {
        World world = mock(World.class);
        when(world.getName()).thenReturn(worldName);
        Block block = mock(Block.class);
        when(block.getType()).thenReturn(Material.RAIL);
        Location loc = mock(Location.class);
        when(loc.getWorld()).thenReturn(world);
        when(loc.getBlock()).thenReturn(block);
        return loc;
    }

    private static IntegrationConfig resConfig(boolean fallbackNative, boolean resadminBypass) {
        return new IntegrationConfig(
                true,
                true,
                false,
                true,
                "metro-use",
                "metro-build",
                fallbackNative,
                resadminBypass,
                true,
                true,
                true,
                true,
                true,
                true,
                "#metro",
                true,
                false);
    }

    // =========================================================================
    // 1. Residence v5/v6 stub & tests
    // =========================================================================

    public enum StubFlagCombo {
        OnlyTrue,
        OnlyFalse,
        TrueOrNone,
        FalseOrNone
    }

    public static class StubFlagPermissions {
        static final Set<String> registeredFlags = new HashSet<String>();
        final Map<String, Boolean> flags = new HashMap<String, Boolean>();

        public static void addFlag(String flag) {
            registeredFlags.add(flag);
        }

        public boolean playerHas(Player player, String worldName, String flag, boolean def) {
            Boolean v = flags.get(flag);
            return v != null ? v.booleanValue() : def;
        }
    }

    public static class StubResidencePerms extends StubFlagPermissions {
        UUID ownerId;

        public UUID getOwnerUUID() {
            return ownerId;
        }

        public boolean playerHas(Player player, String flag, StubFlagCombo combo) {
            Boolean v = flags.get(flag);
            if (combo == StubFlagCombo.OnlyTrue) {
                return Boolean.TRUE.equals(v);
            }
            if (combo == StubFlagCombo.OnlyFalse) {
                return Boolean.FALSE.equals(v);
            }
            return combo == StubFlagCombo.TrueOrNone ? !Boolean.FALSE.equals(v) : !Boolean.TRUE.equals(v);
        }

        public boolean playerHas(Player player, String flag, boolean def) {
            Boolean v = flags.get(flag);
            return v != null ? v.booleanValue() : def;
        }
    }

    public static class StubClaimedResidence {
        final StubResidencePerms perms = new StubResidencePerms();

        public StubResidencePerms getPermissions() {
            return perms;
        }

        public boolean isOwner(Player player) {
            return perms.ownerId != null && perms.ownerId.equals(player.getUniqueId());
        }
    }

    public static class StubResidenceManager {
        StubClaimedResidence current;

        public StubClaimedResidence getByLoc(Location loc) {
            return current;
        }
    }

    public static class StubWorldFlagManager {
        final Map<String, StubFlagPermissions> byWorld = new HashMap<String, StubFlagPermissions>();

        public StubFlagPermissions getPerms(String worldName) {
            return byWorld.get(worldName);
        }
    }

    public static class StubResidenceV5 {
        static StubResidenceV5 INSTANCE = new StubResidenceV5();
        final StubResidenceManager manager = new StubResidenceManager();
        final StubWorldFlagManager worldFlags = new StubWorldFlagManager();
        final Set<UUID> admins = new HashSet<UUID>();

        public static StubResidenceV5 getInstance() {
            return INSTANCE;
        }

        public StubResidenceManager getResidenceManager() {
            return manager;
        }

        public StubWorldFlagManager getWorldFlags() {
            return worldFlags;
        }

        public boolean isResAdminOn(Player player) {
            return admins.contains(player.getUniqueId());
        }
    }

    // Residence v4 static API stub (no getInstance(), no FlagCombo)
    public static class StubResV4Perms {
        static final Set<String> registeredFlags = new HashSet<String>();
        final Map<String, Boolean> flags = new HashMap<String, Boolean>();

        public static void addFlag(String flag) {
            registeredFlags.add(flag);
        }

        public boolean playerHas(String playerName, String flag, boolean def) {
            Boolean v = flags.get(flag);
            return v != null ? v.booleanValue() : def;
        }

        public boolean playerHas(String playerName, String worldName, String flag, boolean def) {
            Boolean v = flags.get(flag);
            return v != null ? v.booleanValue() : def;
        }
    }

    public static class StubResV4Claimed {
        String ownerName;
        final StubResV4Perms perms = new StubResV4Perms();

        public StubResV4Perms getPermissions() {
            return perms;
        }

        public boolean isOwner(String name) {
            return ownerName != null && ownerName.equals(name);
        }
    }

    public static class StubResV4Manager {
        StubResV4Claimed current;

        public StubResV4Claimed getByLoc(Location loc) {
            return current;
        }
    }

    public static class StubResV4WorldFlags {
        final StubResV4Perms perms = new StubResV4Perms();

        public StubResV4Perms getPerms(String worldName) {
            return perms;
        }
    }

    public static class StubResidenceV4 {
        static final StubResV4Manager MANAGER = new StubResV4Manager();
        static final StubResV4WorldFlags WORLD_FLAGS = new StubResV4WorldFlags();
        static boolean adminOn;

        public static StubResV4Manager getResidenceManager() {
            return MANAGER;
        }

        public static StubResV4WorldFlags getWorldFlags() {
            return WORLD_FLAGS;
        }

        public static boolean isResAdminOn(Player player) {
            return adminOn;
        }
    }

    @Test
    void residenceV5RegistersFlagsChecksClaimedWildernessBypassAndMove() {
        StubResidenceV5.INSTANCE = new StubResidenceV5();
        StubFlagPermissions.registeredFlags.clear();

        ResidenceHook.ClassNames names = new ResidenceHook.ClassNames(
                StubResidenceV5.class.getName(),
                StubFlagPermissions.class.getName(),
                StubFlagCombo.class.getName(),
                StubClaimedResidence.class.getName(),
                StubResidencePerms.class.getName(),
                StubResidenceManager.class.getName(),
                StubWorldFlagManager.class.getName());
        SelectionContext ctx = SelectionContext.of(
                SemanticVersion.of(1, 20, 4),
                Collections.singletonMap("Residence", "5.1.6.2"));

        ResidenceHook hook = ResidenceHook.bind(ctx, resConfig(true, true), names, new MethodHandleCache());
        assertEquals("residence-v5+", hook.bindingId());
        assertTrue(StubFlagPermissions.registeredFlags.contains("metro-use"));
        assertTrue(StubFlagPermissions.registeredFlags.contains("metro-build"));
        assertTrue(StubFlagPermissions.registeredFlags.contains("metro-admin"));

        UUID ownerId = UUID.randomUUID();
        UUID strangerId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        Player owner = mockPlayer(ownerId, "Owner");
        Player stranger = mockPlayer(strangerId, "Stranger");
        Player admin = mockPlayer(adminId, "Admin");
        Location loc = mockLocation("world");

        // Claimed residence
        StubClaimedResidence res = new StubClaimedResidence();
        res.perms.ownerId = ownerId;
        StubResidenceV5.INSTANCE.manager.current = res;

        // Owner allowed everything
        assertTrue(hook.allows(owner, ProtectionAction.CREATE, loc));
        assertTrue(hook.allows(owner, ProtectionAction.DESTROY, loc));
        assertTrue(hook.allows(owner, ProtectionAction.USE, loc));
        assertTrue(hook.canEnter(owner, loc));

        // Stranger denied CREATE/DESTROY/USE by default in claimed residence, allowed ENTER when move unset
        assertFalse(hook.allows(stranger, ProtectionAction.CREATE, loc));
        assertFalse(hook.allows(stranger, ProtectionAction.DESTROY, loc));
        assertFalse(hook.allows(stranger, ProtectionAction.USE, loc));
        assertTrue(hook.canEnter(stranger, loc));

        // Native destroy=true allows DESTROY even when build=false
        res.perms.flags.put("destroy", Boolean.TRUE);
        assertFalse(hook.allows(stranger, ProtectionAction.CREATE, loc));
        assertTrue(hook.allows(stranger, ProtectionAction.DESTROY, loc));

        // Custom metro-build overrides native flags
        res.perms.flags.put("metro-build", Boolean.FALSE);
        assertFalse(hook.allows(stranger, ProtectionAction.DESTROY, loc));
        res.perms.flags.put("metro-build", Boolean.TRUE);
        assertTrue(hook.allows(stranger, ProtectionAction.CREATE, loc));
        assertTrue(hook.allows(stranger, ProtectionAction.DESTROY, loc));

        // Custom metro-use overrides native use
        res.perms.flags.put("use", Boolean.FALSE);
        res.perms.flags.put("metro-use", Boolean.TRUE);
        assertTrue(hook.allows(stranger, ProtectionAction.USE, loc));
        res.perms.flags.put("metro-use", Boolean.FALSE);
        assertFalse(hook.allows(stranger, ProtectionAction.USE, loc));

        // move: false denies entry unless residence.admin.move or resadmin
        res.perms.flags.put("move", Boolean.FALSE);
        assertFalse(hook.canEnter(stranger, loc));
        when(stranger.hasPermission(ResidenceHook.ADMIN_MOVE_PERMISSION)).thenReturn(true);
        assertTrue(hook.canEnter(stranger, loc));
        when(stranger.hasPermission(ResidenceHook.ADMIN_MOVE_PERMISSION)).thenReturn(false);

        // resadmin bypass
        StubResidenceV5.INSTANCE.admins.add(adminId);
        assertTrue(hook.allows(admin, ProtectionAction.CREATE, loc));
        assertTrue(hook.canEnter(admin, loc));

        // When resadminBypass is disabled in config, admin is checked normally
        ResidenceHook strictHook = ResidenceHook.bind(ctx, resConfig(false, false), names, new MethodHandleCache());
        res.perms.flags.clear();
        assertFalse(strictHook.allows(admin, ProtectionAction.CREATE, loc));
        assertTrue(strictHook.allows(admin, ProtectionAction.USE, loc));

        // Wilderness world-level flags (getByLoc == null)
        StubResidenceV5.INSTANCE.manager.current = null;
        StubFlagPermissions worldPerms = new StubFlagPermissions();
        worldPerms.flags.put("build", Boolean.FALSE);
        worldPerms.flags.put("move", Boolean.FALSE);
        StubResidenceV5.INSTANCE.worldFlags.byWorld.put("world", worldPerms);
        assertFalse(hook.allows(stranger, ProtectionAction.CREATE, loc));
        assertFalse(hook.canEnter(stranger, loc));
        assertTrue(hook.allows(stranger, ProtectionAction.USE, loc));

        worldPerms.flags.put("metro-build", Boolean.TRUE);
        assertTrue(hook.allows(stranger, ProtectionAction.CREATE, loc));

        // Residence line-admin delegation (metro-admin, native admin, owner, resadmin, wilderness, disabled toggle)
        assertFalse(hook.hasLineAdminDelegation(stranger, loc), "Wilderness must never grant line admin delegation");
        StubResidenceV5.INSTANCE.manager.current = res;
        res.perms.flags.clear();
        assertTrue(hook.hasLineAdminDelegation(owner, loc), "Residence owner gets line admin delegation");
        assertTrue(hook.hasLineAdminDelegation(admin, loc), "Resadmin gets line admin delegation inside residence");
        assertFalse(hook.hasLineAdminDelegation(stranger, loc), "Stranger without flags denied delegation");

        res.perms.flags.put("admin", Boolean.TRUE);
        assertTrue(hook.hasLineAdminDelegation(stranger, loc), "Native admin=true grants delegation when metro-admin unset");
        res.perms.flags.put("metro-admin", Boolean.FALSE);
        assertFalse(hook.hasLineAdminDelegation(stranger, loc), "Explicit metro-admin=false overrides native admin=true");
        res.perms.flags.put("admin", Boolean.FALSE);
        res.perms.flags.put("metro-admin", Boolean.TRUE);
        assertTrue(hook.hasLineAdminDelegation(stranger, loc), "Explicit metro-admin=true grants delegation");

        IntegrationConfig noDelegateCfg = new IntegrationConfig(
                true, true, false,
                true, "metro-use", "metro-build", "metro-admin", true, true, false,
                true, true, true, true, true, true, "#metro", true, false);
        ResidenceHook noDelegateHook = ResidenceHook.bind(ctx, noDelegateCfg, names, new MethodHandleCache());
        assertFalse(noDelegateHook.hasLineAdminDelegation(owner, loc),
                "delegate-line-management=false must disable delegation even for Residence owner");
        assertFalse(noDelegateHook.hasLineAdminDelegation(stranger, loc));
    }

    @Test
    void residenceV4StaticBackendDispatchesByVersion() {
        StubResV4Perms.registeredFlags.clear();
        StubResidenceV4.adminOn = false;
        StubResV4Claimed res = new StubResV4Claimed();
        res.ownerName = "OwnerV4";
        res.perms.flags.put("build", Boolean.TRUE);
        res.perms.flags.put("move", Boolean.FALSE);
        StubResidenceV4.MANAGER.current = res;

        ResidenceHook.ClassNames names = new ResidenceHook.ClassNames(
                StubResidenceV4.class.getName(),
                StubResV4Perms.class.getName(),
                "non.existent.FlagCombo",
                StubResV4Claimed.class.getName(),
                StubResV4Perms.class.getName(),
                StubResV4Manager.class.getName(),
                StubResV4WorldFlags.class.getName());
        SelectionContext ctx = SelectionContext.of(
                SemanticVersion.of(1, 16, 5),
                Collections.singletonMap("Residence", "4.9.3"));

        ResidenceHook hook = ResidenceHook.bind(ctx, resConfig(true, true), names, new MethodHandleCache());
        assertEquals("residence-v4", hook.bindingId());
        assertTrue(StubResV4Perms.registeredFlags.contains("metro-build"));

        Player stranger = mockPlayer(UUID.randomUUID(), "Guest");
        Location loc = mockLocation("world");
        assertTrue(hook.allows(stranger, ProtectionAction.CREATE, loc));
        assertFalse(hook.canEnter(stranger, loc));

        StubResidenceV4.adminOn = true;
        assertTrue(hook.canEnter(stranger, loc));
    }

    // =========================================================================
    // 2. WorldGuard 7 stub & tests (proper 3-arg varargs StateFlag...)
    // =========================================================================

    public static class StubWeLocation {
        final Location bukkit;

        StubWeLocation(Location bukkit) {
            this.bukkit = bukkit;
        }
    }

    public static class StubWeWorld {
        final World bukkit;

        StubWeWorld(World bukkit) {
            this.bukkit = bukkit;
        }
    }

    public static class StubBukkitAdapter {
        public static StubWeLocation adapt(Location loc) {
            return new StubWeLocation(loc);
        }

        public static StubWeWorld adapt(World world) {
            return new StubWeWorld(world);
        }
    }

    public static class StubLocalPlayer {
        final Player bukkit;

        StubLocalPlayer(Player bukkit) {
            this.bukkit = bukkit;
        }
    }

    public static class StubWgFlag {
        final String name;

        StubWgFlag(String name) {
            this.name = name;
        }
    }

    public static class StubWgStateFlag extends StubWgFlag {
        public enum State {
            ALLOW,
            DENY
        }

        final boolean def;

        public StubWgStateFlag(String name, boolean def) {
            super(name);
            this.def = def;
        }
    }

    public static class StubFlagConflictException extends RuntimeException {
        public StubFlagConflictException(String msg) {
            super(msg);
        }
    }

    public static class StubFlagRegistry {
        final Map<String, StubWgFlag> flags = new HashMap<String, StubWgFlag>();

        public void register(StubWgFlag flag) {
            if (flags.containsKey(flag.name)) {
                throw new StubFlagConflictException(flag.name);
            }
            flags.put(flag.name, flag);
        }

        public StubWgFlag get(String name) {
            return flags.get(name);
        }
    }

    public static class StubWgFlags {
        public static final StubWgStateFlag USE = new StubWgStateFlag("use", false);
        public static final StubWgStateFlag ENTRY = new StubWgStateFlag("entry", true);
    }

    public static class StubRegionQuery {
        boolean buildAllowed = false;
        final Map<String, StubWgStateFlag.State> states = new HashMap<String, StubWgStateFlag.State>();

        public boolean testBuild(StubWeLocation loc, StubLocalPlayer player, StubWgStateFlag... flags) {
            if (flags.length == 0) {
                return buildAllowed;
            }
            boolean anyAllow = buildAllowed;
            for (StubWgStateFlag flag : flags) {
                StubWgStateFlag.State st = queryState(loc, player, flag);
                if (st == StubWgStateFlag.State.DENY) {
                    return false;
                }
                if (st == StubWgStateFlag.State.ALLOW) {
                    anyAllow = true;
                }
            }
            return anyAllow;
        }

        public boolean testState(StubWeLocation loc, StubLocalPlayer player, StubWgStateFlag... flags) {
            for (StubWgStateFlag flag : flags) {
                StubWgStateFlag.State st = queryState(loc, player, flag);
                if (st != StubWgStateFlag.State.ALLOW) {
                    return false;
                }
            }
            return true;
        }

        public StubWgStateFlag.State queryState(StubWeLocation loc, StubLocalPlayer player, StubWgStateFlag... flags) {
            if (flags.length == 0) {
                return null;
            }
            StubWgStateFlag flag = flags[0];
            StubWgStateFlag.State explicit = states.get(flag.name);
            if (explicit != null) {
                return explicit;
            }
            return flag.def ? StubWgStateFlag.State.ALLOW : null;
        }
    }

    public static class StubRegionContainer {
        final StubRegionQuery query = new StubRegionQuery();

        public StubRegionQuery createQuery() {
            return query;
        }
    }

    public static class StubSessionManager {
        final Set<UUID> bypassPlayers = new HashSet<UUID>();

        public boolean hasBypass(StubLocalPlayer player, StubWeWorld world) {
            return bypassPlayers.contains(player.bukkit.getUniqueId());
        }
    }

    public static class StubWgPlatform {
        final StubRegionContainer container = new StubRegionContainer();
        final StubSessionManager sessions = new StubSessionManager();

        public StubRegionContainer getRegionContainer() {
            return container;
        }

        public StubSessionManager getSessionManager() {
            return sessions;
        }
    }

    public static class StubWorldGuard {
        static StubWorldGuard INSTANCE = new StubWorldGuard();
        final StubFlagRegistry registry = new StubFlagRegistry();
        final StubWgPlatform platform = new StubWgPlatform();

        public static StubWorldGuard getInstance() {
            return INSTANCE;
        }

        public StubFlagRegistry getFlagRegistry() {
            return registry;
        }

        public StubWgPlatform getPlatform() {
            return platform;
        }
    }

    public static class StubWorldGuardPlugin {
        static final StubWorldGuardPlugin INST = new StubWorldGuardPlugin();

        public static StubWorldGuardPlugin inst() {
            return INST;
        }

        public StubLocalPlayer wrapPlayer(Player player) {
            return new StubLocalPlayer(player);
        }
    }

    @Test
    void worldGuardRegistersFlagsHandlesConflictChecksBypassAndVarargsQueries() {
        StubWorldGuard.INSTANCE = new StubWorldGuard();
        WorldGuardHook.ClassNames names = new WorldGuardHook.ClassNames(
                StubWorldGuard.class.getName(),
                StubWorldGuardPlugin.class.getName(),
                StubWgPlatform.class.getName(),
                StubWgFlag.class.getName(),
                StubWgStateFlag.class.getName(),
                StubWgStateFlag.State.class.getName(),
                StubWgFlags.class.getName(),
                StubFlagRegistry.class.getName(),
                StubFlagConflictException.class.getName(),
                StubRegionContainer.class.getName(),
                StubRegionQuery.class.getName(),
                StubSessionManager.class.getName(),
                StubLocalPlayer.class.getName(),
                StubBukkitAdapter.class.getName(),
                StubWeLocation.class.getName(),
                StubWeWorld.class.getName());

        MethodHandleCache cache = new MethodHandleCache();
        WorldGuardHook.RegisteredFlags first = WorldGuardHook.registerFlagsOnLoad(names, cache);
        assertTrue(first.hasAny());
        assertNotNull(first.metroUseFlag());
        assertNotNull(first.metroBuildFlag());
        assertTrue(((StubWgStateFlag) first.metroUseFlag()).def);
        assertFalse(((StubWgStateFlag) first.metroBuildFlag()).def);

        // Second registration hits FlagConflictException and reuses existing StateFlags cleanly
        WorldGuardHook.RegisteredFlags second = WorldGuardHook.registerFlagsOnLoad(names, cache);
        assertEquals(first.metroUseFlag(), second.metroUseFlag());
        assertEquals(first.metroBuildFlag(), second.metroBuildFlag());

        SelectionContext ctx = SelectionContext.of(
                SemanticVersion.of(1, 20, 4),
                Collections.singletonMap("WorldGuard", "7.0.9+5934e49"));
        WorldGuardHook hook = WorldGuardHook.bind(ctx, second, names, cache);

        UUID playerId = UUID.randomUUID();
        Player player = mockPlayer(playerId, "Builder");
        Location loc = mockLocation("world");
        StubRegionQuery query = StubWorldGuard.INSTANCE.platform.container.query;

        // Default: metro-build unset (def=false -> queryState null -> testBuild=false!),
        // metro-use unset (def=true -> ALLOW), ENTRY unset (def=true -> ALLOW).
        assertFalse(hook.allows(player, ProtectionAction.CREATE, loc));
        assertFalse(hook.allows(player, ProtectionAction.DESTROY, loc));
        assertTrue(hook.allows(player, ProtectionAction.USE, loc));
        assertTrue(hook.canEnter(player, loc));

        // Region member (testBuild=true) allowed CREATE/DESTROY when metro-build unset
        query.buildAllowed = true;
        assertTrue(hook.allows(player, ProtectionAction.CREATE, loc));
        assertTrue(hook.allows(player, ProtectionAction.DESTROY, loc));
        query.buildAllowed = false;

        // Custom metro-build ALLOW overrides testBuild=false; DENY overrides testBuild=true
        query.states.put("metro-build", StubWgStateFlag.State.ALLOW);
        assertTrue(hook.allows(player, ProtectionAction.CREATE, loc));
        query.buildAllowed = true;
        query.states.put("metro-build", StubWgStateFlag.State.DENY);
        assertFalse(hook.allows(player, ProtectionAction.DESTROY, loc));

        // Custom metro-use DENY denies USE
        query.states.put("metro-use", StubWgStateFlag.State.DENY);
        assertFalse(hook.allows(player, ProtectionAction.USE, loc));

        // Fallback when custom flags are NOT registered: USE falls back to testBuild(..., Flags.USE)
        StubWorldGuard.INSTANCE.registry.flags.clear();
        WorldGuardHook fallbackHook = WorldGuardHook.bind(ctx, WorldGuardHook.RegisteredFlags.EMPTY, names, cache);
        query.states.clear();
        query.buildAllowed = true; // wilderness or region member -> allowed even though Flags.USE has def=false
        assertTrue(fallbackHook.allows(player, ProtectionAction.USE, loc));
        query.buildAllowed = false; // protected region stranger with USE unset -> denied
        assertFalse(fallbackHook.allows(player, ProtectionAction.USE, loc));
        query.states.put("use", StubWgStateFlag.State.ALLOW); // region explicitly allows use -> allowed
        assertTrue(fallbackHook.allows(player, ProtectionAction.USE, loc));
        query.states.put("use", StubWgStateFlag.State.DENY);
        query.buildAllowed = true; // explicit use: deny blocks USE
        assertFalse(fallbackHook.allows(player, ProtectionAction.USE, loc));

        // ENTRY deny blocks canEnter
        query.states.put("entry", StubWgStateFlag.State.DENY);
        assertFalse(hook.canEnter(player, loc));

        // SessionManager#hasBypass bypasses every deny
        StubWorldGuard.INSTANCE.platform.sessions.bypassPlayers.add(playerId);
        assertTrue(hook.allows(player, ProtectionAction.CREATE, loc));
        assertTrue(hook.allows(player, ProtectionAction.DESTROY, loc));
        assertTrue(hook.allows(player, ProtectionAction.USE, loc));
        assertTrue(hook.canEnter(player, loc));
    }

    // =========================================================================
    // 3. GriefPrevention modern (>= 16.18) vs legacy (< 16.18) stubs & tests
    // =========================================================================

    public enum StubGpPermission {
        Build,
        Access
    }

    public static class StubGpModernClaim {
        boolean allowBuild;
        boolean allowAccess;

        public Supplier<String> checkPermission(Player player, StubGpPermission perm, Event event) {
            boolean allowed = perm == StubGpPermission.Build ? allowBuild : allowAccess;
            return allowed ? null : new Supplier<String>() {
                @Override
                public String get() {
                    return "denied";
                }
            };
        }
    }

    public static class StubGpModernDataStore {
        StubGpModernClaim current;

        public StubGpModernClaim getClaimAt(Location loc, boolean ignoreHeight, StubGpModernClaim cached) {
            return current;
        }
    }

    public static class StubGpModernPlugin {
        public static StubGpModernPlugin instance = new StubGpModernPlugin();
        public final StubGpModernDataStore dataStore = new StubGpModernDataStore();
    }

    public static class StubGpLegacyClaim {
        boolean allowBuild;
        boolean allowAccess;

        public String allowBuild(Player player, Material material) {
            return allowBuild ? null : "denied-build";
        }

        public String allowAccess(Player player) {
            return allowAccess ? null : "denied-access";
        }
    }

    public static class StubGpLegacyDataStore {
        StubGpLegacyClaim current;

        public StubGpLegacyClaim getClaimAt(Location loc, boolean ignoreHeight, StubGpLegacyClaim cached) {
            return current;
        }
    }

    public static class StubGpLegacyPlugin {
        public static StubGpLegacyPlugin instance = new StubGpLegacyPlugin();
        public final StubGpLegacyDataStore dataStore = new StubGpLegacyDataStore();
    }

    @Test
    void griefPreventionDispatchesModernCheckPermissionAndLegacyAllowMethods() {
        Player player = mockPlayer(UUID.randomUUID(), "Rider");
        Location loc = mockLocation("world");

        // Modern >= 16.18
        StubGpModernPlugin.instance = new StubGpModernPlugin();
        GriefPreventionHook.ClassNames modernNames = new GriefPreventionHook.ClassNames(
                StubGpModernPlugin.class.getName(),
                StubGpModernDataStore.class.getName(),
                StubGpModernClaim.class.getName(),
                StubGpPermission.class.getName());
        SelectionContext modernCtx = SelectionContext.of(
                SemanticVersion.of(1, 20, 4),
                Collections.singletonMap("GriefPrevention", "16.18.2"));
        GriefPreventionHook modernHook = GriefPreventionHook.bind(modernCtx, modernNames, new MethodHandleCache());
        assertEquals("gp-16.18+", modernHook.bindingId());

        // Wilderness allowed
        assertTrue(modernHook.allows(player, ProtectionAction.CREATE, loc));

        StubGpModernClaim modernClaim = new StubGpModernClaim();
        modernClaim.allowBuild = false;
        modernClaim.allowAccess = true;
        StubGpModernPlugin.instance.dataStore.current = modernClaim;
        assertFalse(modernHook.allows(player, ProtectionAction.CREATE, loc));
        assertFalse(modernHook.allows(player, ProtectionAction.DESTROY, loc));
        assertTrue(modernHook.allows(player, ProtectionAction.USE, loc));
        assertTrue(modernHook.canEnter(player, loc));

        // Legacy < 16.18
        StubGpLegacyPlugin.instance = new StubGpLegacyPlugin();
        GriefPreventionHook.ClassNames legacyNames = new GriefPreventionHook.ClassNames(
                StubGpLegacyPlugin.class.getName(),
                StubGpLegacyDataStore.class.getName(),
                StubGpLegacyClaim.class.getName(),
                "non.existent.ClaimPermission");
        SelectionContext legacyCtx = SelectionContext.of(
                SemanticVersion.of(1, 16, 5),
                Collections.singletonMap("GriefPrevention", "16.17.1"));
        GriefPreventionHook legacyHook = GriefPreventionHook.bind(legacyCtx, legacyNames, new MethodHandleCache());
        assertEquals("gp-legacy", legacyHook.bindingId());

        StubGpLegacyClaim legacyClaim = new StubGpLegacyClaim();
        legacyClaim.allowBuild = true;
        legacyClaim.allowAccess = false;
        StubGpLegacyPlugin.instance.dataStore.current = legacyClaim;
        assertTrue(legacyHook.allows(player, ProtectionAction.CREATE, loc));
        assertFalse(legacyHook.allows(player, ProtectionAction.USE, loc));
    }

    // =========================================================================
    // 4. Towny, Lands, PlotSquared stubs & tests
    // =========================================================================

    public enum StubTownyActionType {
        BUILD,
        DESTROY,
        SWITCH
    }

    public static class StubTownyCacheUtil {
        static final Set<StubTownyActionType> allowed = new HashSet<StubTownyActionType>();

        public static boolean getCachePermission(Player p, Location loc, Material m, StubTownyActionType type) {
            return allowed.contains(type);
        }
    }

    public enum StubLandsTarget {
        PLAYER
    }

    public enum StubLandsCategory {
        ACTION
    }

    public static class StubLandsRoleFlag {
        final String name;

        StubLandsRoleFlag(String name) {
            this.name = name;
        }

        public static StubLandsRoleFlag of(
                StubLandsIntegration api,
                StubLandsTarget target,
                StubLandsCategory category,
                String name) {
            StubLandsRoleFlag flag = new StubLandsRoleFlag(name);
            api.registered.add(name);
            return flag;
        }
    }

    public static class StubLandsFlags {
        public static final StubLandsRoleFlag BLOCK_PLACE = new StubLandsRoleFlag("block_place");
        public static final StubLandsRoleFlag BLOCK_BREAK = new StubLandsRoleFlag("block_break");
        public static final StubLandsRoleFlag INTERACT_GENERAL = new StubLandsRoleFlag("interact_general");
        public static final StubLandsRoleFlag LAND_ENTER = new StubLandsRoleFlag("land_enter");
    }

    public static class StubLandsArea {
        final Set<String> allowedFlags = new HashSet<String>();

        public boolean hasRoleFlag(UUID playerId, StubLandsRoleFlag flag) {
            return allowedFlags.contains(flag.name);
        }
    }

    public static class StubLandsIntegration {
        static StubLandsIntegration INSTANCE = new StubLandsIntegration();
        final Set<String> registered = new HashSet<String>();
        StubLandsArea area;

        public static StubLandsIntegration of(Plugin plugin) {
            return INSTANCE;
        }

        public StubLandsArea getArea(Location location) {
            return area;
        }
    }

    public static class StubPlot {
        boolean owned;
        final Set<UUID> added = new HashSet<UUID>();
        final Set<UUID> denied = new HashSet<UUID>();

        public boolean hasOwner() {
            return owned;
        }

        public boolean isAdded(UUID uuid) {
            return added.contains(uuid);
        }

        public boolean isDenied(UUID uuid) {
            return denied.contains(uuid);
        }
    }

    public static class StubPlotLocation {
        boolean plotArea;
        StubPlot plot;

        public boolean isPlotArea() {
            return plotArea;
        }

        public StubPlot getPlotAbs() {
            return plot;
        }
    }

    public static class StubPlotBukkitUtil {
        static StubPlotLocation next;

        public static StubPlotLocation adapt(Location loc) {
            return next;
        }
    }

    @Test
    void townyLandsAndPlotSquaredHooksBindAndEvaluateCorrectly() {
        UUID playerId = UUID.randomUUID();
        Player player = mockPlayer(playerId, "Citizen");
        Location loc = mockLocation("world");

        // Towny
        StubTownyCacheUtil.allowed.clear();
        StubTownyCacheUtil.allowed.add(StubTownyActionType.SWITCH);
        TownyHook.ClassNames townyNames = new TownyHook.ClassNames(
                StubTownyCacheUtil.class.getName(),
                StubTownyActionType.class.getName());
        TownyHook towny = TownyHook.bind(
                SelectionContext.of(SemanticVersion.of(1, 20, 4), Collections.singletonMap("Towny", "0.100.3")),
                townyNames,
                new MethodHandleCache());
        assertFalse(towny.allows(player, ProtectionAction.CREATE, loc));
        assertFalse(towny.allows(player, ProtectionAction.DESTROY, loc));
        assertTrue(towny.allows(player, ProtectionAction.USE, loc));
        assertTrue(towny.canEnter(player, loc));

        // Lands (onLoad RoleFlag registration + Area#hasRoleFlag)
        StubLandsIntegration.INSTANCE = new StubLandsIntegration();
        LandsHook.ClassNames landsNames = new LandsHook.ClassNames(
                StubLandsIntegration.class.getName(),
                StubLandsArea.class.getName(),
                StubLandsRoleFlag.class.getName(),
                StubLandsTarget.class.getName(),
                StubLandsCategory.class.getName(),
                StubLandsFlags.class.getName());
        Plugin plugin = mock(Plugin.class);
        MethodHandleCache cache = new MethodHandleCache();
        LandsHook.RegisteredFlags landsFlags = LandsHook.registerFlagsOnLoad(plugin, landsNames, cache);
        assertTrue(landsFlags.hasAny());
        assertTrue(StubLandsIntegration.INSTANCE.registered.contains("metro_use"));
        assertTrue(StubLandsIntegration.INSTANCE.registered.contains("metro_build"));

        LandsHook lands = LandsHook.bind(
                plugin,
                SelectionContext.of(SemanticVersion.of(1, 20, 4), Collections.singletonMap("Lands", "7.10.0")),
                landsFlags,
                landsNames,
                cache);
        // Wilderness
        assertTrue(lands.allows(player, ProtectionAction.CREATE, loc));

        StubLandsArea area = new StubLandsArea();
        area.allowedFlags.add("metro_use");
        StubLandsIntegration.INSTANCE.area = area;
        assertFalse(lands.allows(player, ProtectionAction.CREATE, loc));
        assertTrue(lands.allows(player, ProtectionAction.USE, loc));
        assertFalse(lands.canEnter(player, loc));
        area.allowedFlags.add("land_enter");
        assertTrue(lands.canEnter(player, loc));

        // PlotSquared
        PlotSquaredHook.ClassNames plotNames = new PlotSquaredHook.ClassNames(
                StubPlotBukkitUtil.class.getName(),
                StubPlotLocation.class.getName(),
                StubPlot.class.getName());
        PlotSquaredHook plotHook = PlotSquaredHook.bind(
                SelectionContext.of(SemanticVersion.of(1, 20, 4), Collections.singletonMap("PlotSquared", "7.3.0")),
                plotNames,
                new MethodHandleCache());

        StubPlotLocation psLoc = new StubPlotLocation();
        psLoc.plotArea = true;
        psLoc.plot = null; // road
        StubPlotBukkitUtil.next = psLoc;
        assertFalse(plotHook.allows(player, ProtectionAction.CREATE, loc));
        assertTrue(plotHook.allows(player, ProtectionAction.USE, loc));

        StubPlot plot = new StubPlot();
        plot.owned = true;
        psLoc.plot = plot;
        assertFalse(plotHook.allows(player, ProtectionAction.CREATE, loc));
        assertTrue(plotHook.canEnter(player, loc));

        plot.added.add(playerId);
        assertTrue(plotHook.allows(player, ProtectionAction.CREATE, loc));

        plot.denied.add(playerId);
        assertFalse(plotHook.canEnter(player, loc));
        assertFalse(plotHook.allows(player, ProtectionAction.USE, loc));
    }
}
