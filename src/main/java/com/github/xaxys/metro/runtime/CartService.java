package com.github.xaxys.metro.runtime;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiFunction;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;

import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.vehicle.VehicleEntityCollisionEvent;
import org.bukkit.event.vehicle.VehicleExitEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;
import org.bukkit.util.Vector;

import com.github.xaxys.metro.compat.BlockCompat;
import com.github.xaxys.metro.compat.ChatCompat;
import com.github.xaxys.metro.compat.CompatLayer;
import com.github.xaxys.metro.compat.SoundCompat;
import com.github.xaxys.metro.config.CartConfig;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.i18n.WorldFormats;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.DestinationPlanner;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.model.MetroStation;
import com.github.xaxys.metro.model.RailShape;
import com.github.xaxys.metro.service.AuditGateway;
import com.github.xaxys.metro.service.ProtectionGateway;
import com.github.xaxys.metro.service.TripCancelHook;
import com.github.xaxys.metro.service.WorldLookup;
import com.github.xaxys.metro.state.MetroRegistry;
import com.github.xaxys.metro.state.TripSnapshot;

/**
 * Main-thread coordinator for Metro minecart spawning, boarding, movement physics,
 * station announcements, router switching, idle cleanup, orphan cleanup, and stall watchdog.
 *
 * <p>Compatibility &amp; safety guarantees:
 * <ul>
 *   <li>Spawns carts exclusively via 2-arg {@link World#spawn(Location, Class)} (1.13-26.x safe).</li>
 *   <li>Tags carts via {@link Entity#addScoreboardTag(String)} with {@value #CART_TAG} (no PDC).</li>
 *   <li>Never cancels {@link VehicleExitEvent} so protection plugins (Residence) eject cleanly.</li>
 *   <li>Never schedules tasks when the plugin is disabled.</li>
 *   <li>Never touches untagged vanilla player minecarts.</li>
 * </ul>
 * </p>
 */
public final class CartService implements TripCancelHook {

    /** Scoreboard tag placed on every Metro-managed minecart. */
    public static final String CART_TAG = "metro_cart";
    /** Namespaced Minecraft sound key played on station pass-through and arrival. */
    public static final String BELL_SOUND_KEY = "block.note_block.bell";
    /** Permission required to ride/enter Metro carts. */
    public static final String PERM_USE = "metro.use";

    private static final float BELL_VOLUME = 2.0f;
    private static final float BELL_PITCH = 1.0f;
    private static final double STALL_DISPLACEMENT_SQ = 1.0e-4;
    private static final int PASSING_TITLE_FADE_IN = 10;
    private static final int PASSING_TITLE_STAY = 40;
    private static final int PASSING_TITLE_FADE_OUT = 10;
    private static final int ARRIVED_TITLE_FADE_IN = 10;
    private static final int ARRIVED_TITLE_STAY = 70;
    private static final int ARRIVED_TITLE_FADE_OUT = 20;

    private final MetroRegistry registry;
    private final Supplier<MetroConfig> configSupplier;
    private final BlockCompat blockCompat;
    private final SoundCompat soundCompat;
    private final ChatCompat chatCompat;
    private final MessageService messages;
    private final SchedulerAdapter scheduler;
    private final WorldLookup worldLookup;
    private final LongSupplier clockMillis;

    private volatile ProtectionGateway protectionGateway = ProtectionGateway.ALLOW_ALL;
    private volatile AuditGateway auditGateway = AuditGateway.NOOP;
    private volatile BiFunction<Block, UUID, Optional<MetroRouter>> legacyRouterAdopter;
    private volatile BoardingGatekeeper boardingGatekeeper = BoardingGatekeeper.NO_OP;
    private final CopyOnWriteArrayList<PlatformActivityListener> activityListeners =
            new CopyOnWriteArrayList<PlatformActivityListener>();

    private final Map<UUID, ActiveTrip> tripsByCart = new HashMap<UUID, ActiveTrip>();
    private final Map<UUID, UUID> waitingCartByPlatform = new HashMap<UUID, UUID>();
    private SchedulerAdapter.ScheduledHandle watchdogHandle = SchedulerAdapter.ScheduledHandle.NO_OP;
    private long watchdogTick;

    public CartService(
            MetroRegistry registry,
            Supplier<MetroConfig> configSupplier,
            CompatLayer compat,
            MessageService messages,
            SchedulerAdapter scheduler,
            WorldLookup worldLookup) {
        this(
                registry,
                configSupplier,
                Objects.requireNonNull(compat, "compat").blocks(),
                compat.sounds(),
                compat.chat(),
                messages,
                scheduler,
                worldLookup,
                System::currentTimeMillis);
    }

    public CartService(
            MetroRegistry registry,
            Supplier<MetroConfig> configSupplier,
            BlockCompat blockCompat,
            SoundCompat soundCompat,
            ChatCompat chatCompat,
            MessageService messages,
            SchedulerAdapter scheduler,
            WorldLookup worldLookup,
            LongSupplier clockMillis) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.blockCompat = Objects.requireNonNull(blockCompat, "blockCompat");
        this.soundCompat = Objects.requireNonNull(soundCompat, "soundCompat");
        this.chatCompat = Objects.requireNonNull(chatCompat, "chatCompat");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.worldLookup = Objects.requireNonNull(worldLookup, "worldLookup");
        this.clockMillis = Objects.requireNonNull(clockMillis, "clockMillis");
    }

    // -------------------------------------------------------------------------
    // Extension hooks & lifecycle
    // -------------------------------------------------------------------------

    public ProtectionGateway protectionGateway() {
        return protectionGateway;
    }

    public void setProtectionGateway(ProtectionGateway protectionGateway) {
        this.protectionGateway = protectionGateway == null ? ProtectionGateway.ALLOW_ALL : protectionGateway;
    }

    public AuditGateway auditGateway() {
        return auditGateway;
    }

    public void setAuditGateway(AuditGateway auditGateway) {
        this.auditGateway = auditGateway == null ? AuditGateway.NOOP : auditGateway;
    }

    public void setLegacyRouterAdopter(BiFunction<Block, UUID, Optional<MetroRouter>> legacyRouterAdopter) {
        this.legacyRouterAdopter = legacyRouterAdopter;
    }

    public void setBoardingGatekeeper(BoardingGatekeeper gatekeeper) {
        this.boardingGatekeeper = gatekeeper == null ? BoardingGatekeeper.NO_OP : gatekeeper;
    }

    public BoardingGatekeeper boardingGatekeeper() {
        return boardingGatekeeper;
    }

    public void addPlatformActivityListener(PlatformActivityListener listener) {
        Objects.requireNonNull(listener, "listener");
        activityListeners.addIfAbsent(listener);
    }

    public void removePlatformActivityListener(PlatformActivityListener listener) {
        if (listener != null) {
            activityListeners.remove(listener);
        }
    }

    /** Starts the repeating stall/health watchdog task (safe to call on enable). */
    public void start() {
        stopWatchdog();
        watchdogHandle = scheduler.runRepeating(1L, 1L, new Runnable() {
            @Override
            public void run() {
                tickWatchdog();
            }
        });
    }

    /**
     * Stops the watchdog and cleanly ejects/removes all active and waiting Metro carts.
     * Safe to call on plugin disable.
     */
    public void shutdown() {
        stopWatchdog();
        List<ActiveTrip> snapshot = new ArrayList<ActiveTrip>(tripsByCart.values());
        for (ActiveTrip trip : snapshot) {
            abortTripAndRemoveCart(trip, true);
        }
        tripsByCart.clear();
        waitingCartByPlatform.clear();
        registry.asyncSnapshot().clearTrips();
        registry.asyncSnapshot().setActiveCartCount(0);
    }

    private void stopWatchdog() {
        SchedulerAdapter.ScheduledHandle handle = watchdogHandle;
        watchdogHandle = SchedulerAdapter.ScheduledHandle.NO_OP;
        if (handle != null) {
            handle.cancel();
        }
    }

    // -------------------------------------------------------------------------
    // Queries & admin cancellation hooks
    // -------------------------------------------------------------------------

    public ActiveTrip activeTrip(UUID cartId) {
        return cartId == null ? null : tripsByCart.get(cartId);
    }

    public int activeCartCount() {
        return tripsByCart.size();
    }

    public boolean hasWaitingCart(UUID platformId) {
        if (platformId == null) {
            return false;
        }
        UUID cartId = waitingCartByPlatform.get(platformId);
        if (cartId == null) {
            return false;
        }
        ActiveTrip trip = tripsByCart.get(cartId);
        return trip != null && !trip.isStarted() && !trip.isEnded() && isCartEntityAlive(trip.cart());
    }

    @Override
    public void cancelTripsForLine(UUID lineId) {
        if (lineId == null || tripsByCart.isEmpty()) {
            return;
        }
        List<ActiveTrip> snapshot = new ArrayList<ActiveTrip>(tripsByCart.values());
        for (ActiveTrip trip : snapshot) {
            if (lineId.equals(trip.lineId())) {
                abortTripAndRemoveCart(trip, true);
            }
        }
    }

    @Override
    public void cancelTripsForStation(UUID stationId) {
        if (stationId == null || tripsByCart.isEmpty()) {
            return;
        }
        List<ActiveTrip> snapshot = new ArrayList<ActiveTrip>(tripsByCart.values());
        for (ActiveTrip trip : snapshot) {
            if (stationId.equals(trip.originStationId()) || stationId.equals(trip.destStationId())) {
                abortTripAndRemoveCart(trip, true);
            }
        }
    }

    @Override
    public void cancelTripsForPlatform(UUID platformId) {
        if (platformId == null || tripsByCart.isEmpty()) {
            return;
        }
        List<ActiveTrip> snapshot = new ArrayList<ActiveTrip>(tripsByCart.values());
        for (ActiveTrip trip : snapshot) {
            if (platformId.equals(trip.originPlatformId())
                    || platformId.equals(trip.waitingPlatformId())
                    || platformId.equals(trip.arrivedPlatformId())) {
                abortTripAndRemoveCart(trip, true);
            }
        }
    }

    /** Cleans up any active trip or unboarded waiting cart for a disconnecting player. */
    public void handlePlayerQuit(UUID playerId) {
        if (playerId == null || tripsByCart.isEmpty()) {
            return;
        }
        List<ActiveTrip> snapshot = new ArrayList<ActiveTrip>(tripsByCart.values());
        for (ActiveTrip trip : snapshot) {
            if (playerId.equals(trip.riderId())
                    || (!trip.isStarted() && playerId.equals(trip.spawnerId()))) {
                abortTripAndRemoveCart(trip, false);
            }
        }
        registry.asyncSnapshot().removeTrip(playerId);
    }

    // -------------------------------------------------------------------------
    // Orphan cleanup (never touches untagged vanilla carts)
    // -------------------------------------------------------------------------

    /**
     * Removes unoccupied orphaned carts tagged with {@value #CART_TAG} in all loaded worlds.
     * Safe to run in {@code onEnable()}.
     */
    public int cleanupOrphanCartsOnStartup(Server server) {
        if (server == null) {
            return 0;
        }
        MetroConfig config = currentConfig();
        int removed = 0;
        for (World world : server.getWorlds()) {
            if (world == null || config.isWorldDisabled(world.getName())) {
                continue;
            }
            removed += cleanupOrphanCarts(world.getEntitiesByClass(Minecart.class));
        }
        return removed;
    }

    /**
     * Removes unoccupied orphaned carts tagged with {@value #CART_TAG} in a newly loaded chunk.
     */
    public int cleanupOrphanCartsInChunk(Chunk chunk) {
        if (chunk == null) {
            return 0;
        }
        World world = chunk.getWorld();
        if (world == null || currentConfig().isWorldDisabled(world.getName())) {
            return 0;
        }
        Entity[] entities = chunk.getEntities();
        if (entities == null || entities.length == 0) {
            return 0;
        }
        int removed = 0;
        for (Entity entity : entities) {
            if (isOrphanMetroCart(entity)) {
                entity.remove();
                removed++;
            }
        }
        return removed;
    }

    private int cleanupOrphanCarts(Collection<? extends Entity> entities) {
        if (entities == null || entities.isEmpty()) {
            return 0;
        }
        int removed = 0;
        for (Entity entity : entities) {
            if (isOrphanMetroCart(entity)) {
                entity.remove();
                removed++;
            }
        }
        return removed;
    }

    private boolean isOrphanMetroCart(Entity entity) {
        if (!(entity instanceof Minecart)) {
            return false;
        }
        if (!entity.getScoreboardTags().contains(CART_TAG)) {
            return false;
        }
        if (tripsByCart.containsKey(entity.getUniqueId())) {
            return false;
        }
        return entity.getPassengers().isEmpty();
    }

    // -------------------------------------------------------------------------
    // Cart spawning
    // -------------------------------------------------------------------------

    /** Convenience overload looking up the platform at {@code signPos}. */
    public boolean spawnAtPlatform(Player player, BlockPos signPos) {
        if (player == null || signPos == null) {
            return false;
        }
        MetroPlatform platform = registry.platformAtSign(signPos);
        if (platform == null) {
            return false;
        }
        return spawnAtPlatform(player, platform);
    }

    /**
     * Spawns a Metro minecart at {@code platform} for {@code player}.
     *
     * @return true if a cart was successfully spawned (and boarded when {@code auto-board} is on)
     */
    public boolean spawnAtPlatform(Player player, MetroPlatform platform) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(platform, "platform");

        MetroPlatform livePlatform = registry.platform(platform.id());
        if (livePlatform == null) {
            return false;
        }
        MetroStation origin = registry.station(livePlatform.stationId());
        if (origin == null) {
            return false;
        }
        MetroLine line = registry.line(origin.lineId());
        if (line == null) {
            return false;
        }
        List<MetroStation> lineStations = registry.stations(line.id());

        MetroStation destination = DestinationPlanner.resolveDestination(
                line.mode(),
                livePlatform.bound(),
                lineStations,
                origin.index(),
                livePlatform.selectedDestStationId());
        if (destination == null) {
            if (DestinationPlanner.isArrivalOnly(
                    line.mode(), livePlatform.bound(), origin.index(), lineStations.size())) {
                messages.send(player, "runtime.platform.arrival-only", origin.name());
            } else {
                messages.send(player, "runtime.platform.no-destination");
            }
            return false;
        }

        MetroConfig config = currentConfig();
        BlockPos railPos = livePlatform.railPos();
        World world = worldLookup.getWorld(railPos.worldId());
        if (world == null || config.isWorldDisabled(world.getName())) {
            return false;
        }

        Optional<Block> railOpt = blockCompat.getBlockIfLoaded(world, railPos.x(), railPos.y(), railPos.z());
        if (!railOpt.isPresent() || !blockCompat.isRail(railOpt.get())) {
            messages.send(player, "service.sign.no-rail-below");
            return false;
        }

        // Clean up any stale/dead/expired waiting cart so a platform can never lock permanently.
        if (hasLiveWaitingCart(livePlatform.id(), config)) {
            messages.send(player, "runtime.cart.already-waiting");
            return false;
        }

        // Optional destination access pre-check (Residence move / WG entry).
        if (config.integration().checkDestinationMove() && !canEnterDestination(player, destination)) {
            messages.send(player, "integration.protection.denied-destination", destination.name());
            return false;
        }

        Direction launchDirection = DestinationPlanner.launchDirection(
                line, lineStations, origin, livePlatform, destination);

        // Phase-2 extension hook (e.g. boarding fare).
        BoardingDecision decision = boardingGatekeeper.beforeSpawn(player, line, origin, livePlatform, destination);
        if (decision == null) {
            decision = BoardingDecision.allow();
        }
        if (!decision.allowed()) {
            if (decision.denialMessage() != null) {
                messages.send(player, decision.denialMessage());
            }
            return false;
        }

        // Spawn strictly via 2-arg World#spawn(Location, Class) for MC 1.13-26.x compatibility.
        Location spawnLoc = new Location(world, railPos.x() + 0.5, railPos.y() + 0.0625, railPos.z() + 0.5);
        Minecart cart;
        try {
            cart = world.spawn(spawnLoc, Minecart.class);
        } catch (RuntimeException ex) {
            decision.refundOnce();
            messages.log(Level.WARNING, ex, "runtime.cart.spawn-failed", line.name(), origin.name());
            return false;
        }
        if (cart == null) {
            decision.refundOnce();
            return false;
        }

        cart.addScoreboardTag(CART_TAG);
        String cartName = WorldFormats.cartCustomName(origin.name(), destination.name());
        if (!cartName.isEmpty()) {
            cart.setCustomName(cartName);
        }
        // Keep waiting cart stationary on powered rails until startTrip restores cruising maxSpeed.
        cart.setMaxSpeed(0.0);
        cart.setVelocity(new Vector(0, 0, 0));

        ActiveTrip trip = new ActiveTrip(
                cart,
                line.id(),
                origin.id(),
                livePlatform.id(),
                livePlatform.bound(),
                destination.id(),
                launchDirection,
                clockMillis.getAsLong(),
                player.getUniqueId(),
                decision);

        tripsByCart.put(trip.cartId(), trip);
        waitingCartByPlatform.put(livePlatform.id(), trip.cartId());
        syncActiveCartCount();

        if (config.cart().autoBoard()) {
            trip.setAutoBoarding(true);
            boolean boarded;
            try {
                boarded = cart.addPassenger(player);
            } finally {
                trip.setAutoBoarding(false);
            }
            if (!boarded || trip.isEnded() || !isCartEntityAlive(cart)) {
                trip.markEnded();
                removeTripState(trip);
                removeCartQuietly(cart);
                decision.refundOnce();
                messages.send(player, "runtime.cart.board-blocked");
                return false;
            }
            notifyCartWaiting(livePlatform.id());
            startTrip(cart, trip, player, line, lineStations, origin, destination);
        } else {
            long timeoutTicks = Math.max(1L, config.cart().idleTimeoutSeconds()) * 20L;
            final UUID spawnedCartId = trip.cartId();
            trip.setIdleTimeoutHandle(scheduler.runLater(timeoutTicks, new Runnable() {
                @Override
                public void run() {
                    handleIdleTimeout(spawnedCartId);
                }
            }));
            notifyCartWaiting(livePlatform.id());
        }

        BlockPos signPos = livePlatform.signPos();
        Location signLoc = new Location(world, signPos.x(), signPos.y(), signPos.z());
        auditGateway.logCartSpawn(player.getName(), signLoc);
        messages.send(player, "runtime.cart.spawned", destination.name());
        return true;
    }

    private boolean hasLiveWaitingCart(UUID platformId, MetroConfig config) {
        UUID existingCartId = waitingCartByPlatform.get(platformId);
        if (existingCartId == null) {
            return false;
        }
        ActiveTrip existing = tripsByCart.get(existingCartId);
        if (existing == null || existing.isStarted() || existing.isEnded()) {
            waitingCartByPlatform.remove(platformId, existingCartId);
            return false;
        }
        if (!isCartEntityAlive(existing.cart())) {
            abortTripAndRemoveCart(existing, false);
            return false;
        }
        long idleLimitMillis = Math.max(1L, config.cart().idleTimeoutSeconds()) * 1000L;
        if (clockMillis.getAsLong() - existing.spawnedAtMillis() >= idleLimitMillis) {
            handleIdleTimeout(existingCartId);
            return false;
        }
        return true;
    }

    private void handleIdleTimeout(UUID cartId) {
        ActiveTrip trip = tripsByCart.get(cartId);
        if (trip == null || trip.isStarted() || trip.isEnded()) {
            return;
        }
        Minecart cart = trip.cart();
        if (isCartEntityAlive(cart) && !cart.getPassengers().isEmpty()) {
            return;
        }
        UUID platformId = trip.waitingPlatformId();
        if (!trip.markEnded()) {
            return;
        }
        removeTripState(trip);
        removeCartQuietly(cart);
        if (platformId != null) {
            notifyCartCleared(platformId);
        }
        if (currentConfig().debug()) {
            messages.log(Level.INFO, "runtime.cart.idle-removed");
        }
    }

    // -------------------------------------------------------------------------
    // Vehicle event handlers
    // -------------------------------------------------------------------------

    /** Handles {@link VehicleEnterEvent} (priority HIGH, ignoreCancelled = true). */
    public void onVehicleEnter(VehicleEnterEvent event) {
        if (!(event.getVehicle() instanceof Minecart)) {
            return;
        }
        Minecart cart = (Minecart) event.getVehicle();
        if (isWorldDisabled(cart.getWorld())) {
            return;
        }
        ActiveTrip trip = tripsByCart.get(cart.getUniqueId());
        if (trip == null) {
            return;
        }

        // Only players may enter or start Metro carts (block mobs/villagers/armor stands).
        if (!(event.getEntered() instanceof Player)) {
            event.setCancelled(true);
            return;
        }
        // During arrival rail-snap, allow re-mounting the existing rider without re-starting the trip.
        if (trip.isSnapping()) {
            return;
        }
        if (trip.isStarted() || trip.isEnded()) {
            event.setCancelled(true);
            return;
        }

        Player player = (Player) event.getEntered();
        if (!player.hasPermission(PERM_USE)) {
            event.setCancelled(true);
            messages.send(player, "common.no-permission");
            return;
        }

        // During auto-board, spawnAtPlatform finishes startTrip once addPassenger returns true.
        if (trip.isAutoBoarding()) {
            return;
        }

        // Prevent hijacking / free-fare bypass on a waiting cart spawned by another player.
        UUID spawnerId = trip.spawnerId();
        if (spawnerId != null && !spawnerId.equals(player.getUniqueId())) {
            event.setCancelled(true);
            messages.send(player, "runtime.cart.board-blocked");
            return;
        }

        MetroLine line = registry.line(trip.lineId());
        MetroStation origin = registry.station(trip.originStationId());
        MetroStation destination = registry.station(trip.destStationId());
        if (line == null || origin == null || destination == null) {
            event.setCancelled(true);
            abortTripAndRemoveCart(trip, false);
            return;
        }

        if (currentConfig().integration().checkDestinationMove() && !canEnterDestination(player, destination)) {
            event.setCancelled(true);
            messages.send(player, "integration.protection.denied-destination", destination.name());
            return;
        }

        startTrip(cart, trip, player, line, registry.stations(line.id()), origin, destination);
    }

    private void startTrip(
            Minecart cart,
            ActiveTrip trip,
            Player rider,
            MetroLine line,
            List<MetroStation> lineStations,
            MetroStation origin,
            MetroStation destination) {
        // Clean up any stale prior trip still linked to this rider so snapshots stay consistent.
        UUID riderId = rider.getUniqueId();
        List<ActiveTrip> existingTrips = new ArrayList<ActiveTrip>(tripsByCart.values());
        for (ActiveTrip other : existingTrips) {
            if (other != trip && riderId.equals(other.riderId())) {
                abortTripAndRemoveCart(other, false);
            }
        }

        UUID waitingPlatformId = trip.waitingPlatformId();
        if (waitingPlatformId != null) {
            waitingCartByPlatform.remove(waitingPlatformId, trip.cartId());
        }

        MetroPlatform originPlatform = registry.platform(trip.originPlatformId());
        BlockPos startRailPos = originPlatform != null ? originPlatform.railPos() : toBlockPos(cart.getLocation());
        trip.markStarted(riderId, startRailPos, cart.getLocation());

        double initialSpeed = Math.min(CartConfig.DEFAULT_SPEED, line.speed());
        Vector launchVelocity = trip.launchDirection().toVector().multiply(initialSpeed);
        cart.setMaxSpeed(initialSpeed);
        cart.setVelocity(launchVelocity);

        String nextStationName = CartPhysics.resolveNextStationName(
                line, lineStations, origin, destination, trip.originBound());
        TripSnapshot snapshot = new TripSnapshot(
                line.id(),
                line.name(),
                line.mode(),
                origin.name(),
                destination.name(),
                origin.name(),
                nextStationName,
                trip.launchDirection(),
                line.speed());
        registry.asyncSnapshot().putTrip(rider.getUniqueId(), snapshot);

        if (waitingPlatformId != null) {
            notifyCartDeparted(waitingPlatformId);
        }
    }

    /** Handles {@link VehicleMoveEvent} (priority HIGHEST). */
    public void onVehicleMove(VehicleMoveEvent event) {
        if (!(event.getVehicle() instanceof Minecart)) {
            return;
        }
        Minecart cart = (Minecart) event.getVehicle();
        if (isWorldDisabled(cart.getWorld())) {
            return;
        }
        ActiveTrip trip = tripsByCart.get(cart.getUniqueId());
        if (trip == null || trip.isEnded()) {
            return;
        }

        if (!trip.isStarted()) {
            cart.setMaxSpeed(0.0);
            cart.setVelocity(new Vector(0, 0, 0));
            return;
        }
        if (trip.isArrived()) {
            cart.setMaxSpeed(0.0);
            cart.setVelocity(new Vector(0, 0, 0));
            return;
        }

        MetroLine line = registry.line(trip.lineId());
        MetroStation destination = registry.station(trip.destStationId());
        if (line == null || destination == null) {
            abortTripAndRemoveCart(trip, true);
            return;
        }

        Player rider = findPlayerPassenger(cart, trip.riderId());
        if (rider == null) {
            abortTripAndRemoveCart(trip, false);
            return;
        }

        MetroConfig config = currentConfig();
        Location from = event.getFrom();
        Location to = event.getTo();
        World world = to != null && to.getWorld() != null ? to.getWorld() : cart.getWorld();
        if (world == null) {
            return;
        }
        UUID worldId = world.getUID();
        boolean hasSameWorldFromTo = from != null
                && to != null
                && from.getWorld() != null
                && to.getWorld() != null
                && worldId.equals(from.getWorld().getUID())
                && worldId.equals(to.getWorld().getUID());
        int fromX = hasSameWorldFromTo ? from.getBlockX() : 0;
        int fromY = hasSameWorldFromTo ? from.getBlockY() : 0;
        int fromZ = hasSameWorldFromTo ? from.getBlockZ() : 0;
        int toX = hasSameWorldFromTo ? to.getBlockX() : 0;
        int toY = hasSameWorldFromTo ? to.getBlockY() : 0;
        int toZ = hasSameWorldFromTo ? to.getBlockZ() : 0;
        boolean sameBlockMove = hasSameWorldFromTo && fromX == toX && fromY == toY && fromZ == toZ;

        // 0. Zero-allocation fast-exit for sub-block micro-moves inside an already-processed block.
        if (sameBlockMove
                && trip.matchesProcessedBlock(worldId, toX, toY, toZ)
                && Double.compare(trip.cachedLineSpeed(), line.speed()) == 0) {
            Vector velocity = cart.getVelocity();
            double speedMag = vectorLength(velocity);
            boolean movedEnough = isDisplaced(from, to);
            if (!Double.isFinite(speedMag) || speedMag < CartPhysics.STALL_SPEED_THRESHOLD || !movedEnough) {
                int stalled = trip.recordStallObservation(watchdogTick);
                if (stalled >= config.cart().stallTimeoutTicks()) {
                    handleStall(cart, trip, rider);
                }
                return;
            }
            if (watchdogTick == 0L) {
                trip.resetStall();
            } else if (trip.stallTicks() >= 2) {
                trip.invalidateProcessedBlock();
                trip.invalidateLookaheadCache();
                cart.setMaxSpeed(CartConfig.DEFAULT_SPEED);
                return;
            }
            if (trip.hasCachedPoweredBoost()) {
                double targetSpeed = trip.cachedTargetSpeed();
                if (Math.abs(cart.getMaxSpeed() - targetSpeed) > 1.0e-4
                        || Math.abs(speedMag - targetSpeed) > 1.0e-4) {
                    Vector scaled = trip.hasCachedDiagonalBoost()
                            ? CartPhysics.computeDiagonalVelocity(trip.currentDirection(), targetSpeed)
                            : CartPhysics.computeScaledVelocity(velocity, targetSpeed);
                    if (scaled != null) {
                        cart.setMaxSpeed(targetSpeed);
                        cart.setVelocity(scaled);
                    } else {
                        cart.setMaxSpeed(CartConfig.DEFAULT_SPEED);
                    }
                }
            }
            return;
        }

        // 1. Swept block segment check: zero-allocation fast path for 0/1-block cardinal moves;
        // full DDA sweep when moving >1 block/tick so stations, routers, and boundaries are never skipped.
        boolean checkBoundary = config.integration().checkDestinationMove();
        BiFunction<Block, UUID, Optional<MetroRouter>> adopter =
                config.migration().adoptLegacyRouters() ? legacyRouterAdopter : null;
        int manhattan = hasSameWorldFromTo
                ? Math.abs(toX - fromX) + Math.abs(toY - fromY) + Math.abs(toZ - fromZ)
                : Integer.MAX_VALUE;
        if (manhattan == 0) {
            if (checkBlockBoundaryAndStation(
                    world, worldId, toX, toY, toZ, checkBoundary, from, cart, trip, rider, line, destination,
                    config.cart())) {
                return;
            }
        } else if (manhattan == 1) {
            if (!trip.matchesProcessedBlock(worldId, fromX, fromY, fromZ)) {
                if (checkBlockBoundaryAndStation(
                        world, worldId, fromX, fromY, fromZ, checkBoundary, from, cart, trip, rider, line, destination,
                        config.cart())) {
                    return;
                }
            }
            if (checkBlockBoundaryAndStation(
                    world, worldId, toX, toY, toZ, checkBoundary, from, cart, trip, rider, line, destination,
                    config.cart())) {
                return;
            }
            if (toX != fromX || toZ != fromZ) {
                CartPhysics.switchSingleStepRouter(
                        world, worldId, toX, toY, toZ, toX - fromX, toZ - fromZ,
                        line.id(), destination.index(), registry, blockCompat, adopter);
            }
        } else {
            List<BlockPos> swept = SweptBlockIterator.sweep(from, to);
            for (int i = 0; i < swept.size(); i++) {
                BlockPos pos = swept.get(i);
                if (checkBlockBoundaryAndStation(
                        world, pos.worldId(), pos.x(), pos.y(), pos.z(), checkBoundary, from, cart, trip, rider, line,
                        destination, config.cart())) {
                    return;
                }
            }
            CartPhysics.switchSweptRouters(world, swept, line.id(), destination.index(), registry, blockCompat, adopter);
        }

        // 2. Stall detection: never boost a stalled, halted, or bounced-back cart.
        Vector velocity = cart.getVelocity();
        double speedMag = vectorLength(velocity);
        boolean movedEnough = isDisplaced(from, to);
        if (!Double.isFinite(speedMag) || speedMag < CartPhysics.STALL_SPEED_THRESHOLD || !movedEnough) {
            int stalled = trip.recordStallObservation(watchdogTick);
            if (stalled >= config.cart().stallTimeoutTicks()) {
                handleStall(cart, trip, rider);
            }
            return;
        }
        if (watchdogTick == 0L) {
            trip.resetStall();
        } else if (trip.stallTicks() >= 2) {
            // Cart failed to make net tick-to-tick progress (for example bounced back by a region boundary);
            // stop boosting and clamp maxSpeed to default to prevent jitter while watchdog counts down.
            trip.invalidateProcessedBlock();
            trip.invalidateLookaheadCache();
            cart.setMaxSpeed(CartConfig.DEFAULT_SPEED);
            return;
        }

        // 3. Current rail shape and travel direction (single BlockData read, zero BlockPos/Location alloc).
        int railX;
        int railY;
        int railZ;
        if (hasSameWorldFromTo) {
            railX = toX;
            railY = toY;
            railZ = toZ;
        } else {
            Location currentLoc = to != null ? to : cart.getLocation();
            if (currentLoc == null || currentLoc.getWorld() == null) {
                return;
            }
            world = currentLoc.getWorld();
            worldId = world.getUID();
            railX = currentLoc.getBlockX();
            railY = currentLoc.getBlockY();
            railZ = currentLoc.getBlockZ();
        }
        if (!blockCompat.isChunkLoadedAt(world, railX, railZ)) {
            trip.invalidateProcessedBlock();
            trip.invalidateLookaheadCache();
            cart.setMaxSpeed(Math.min(CartConfig.DEFAULT_SPEED, line.speed()));
            return;
        }
        Block railBlock = world.getBlockAt(railX, railY, railZ);
        Optional<RailShape> railShapeOpt = blockCompat.getRailShape(railBlock);
        if (!railShapeOpt.isPresent()) {
            trip.invalidateProcessedBlock();
            trip.invalidateLookaheadCache();
            cart.setMaxSpeed(Math.min(CartConfig.DEFAULT_SPEED, line.speed()));
            return;
        }
        RailShape railShape = railShapeOpt.get();

        Direction travelDirection = CartPhysics.resolveTravelDirection(velocity, railShape);
        if (travelDirection == null) {
            return;
        }
        if (travelDirection != trip.currentDirection()) {
            trip.setCurrentDirection(travelDirection);
            updateSnapshotDirection(rider.getUniqueId(), travelDirection);
        }

        // 4. Just-in-time router switching (scaled to current speed, strictly line-scoped).
        double effectiveSwitchSpeed = Math.max(speedMag, cart.getMaxSpeed());
        CartPhysics.switchUpcomingRouters(
                world,
                railX,
                railY,
                railZ,
                railShape,
                travelDirection,
                line.id(),
                destination.index(),
                effectiveSwitchSpeed,
                registry,
                blockCompat,
                adopter);

        // 5. Speed & acceleration (on active powered POWERED_RAIL, or continuous 45-degree diagonal curved RAIL).
        if (line.speed() <= CartConfig.DEFAULT_SPEED) {
            trip.invalidateLookaheadCache();
            trip.recordProcessedBlock(worldId, railX, railY, railZ, false, line.speed(), line.speed());
            cart.setMaxSpeed(line.speed());
            return;
        }
        boolean activePoweredRail = blockCompat.isPoweredRailLit(railBlock);
        boolean diagonalZigzagRail = !activePoweredRail
                && travelDirection.isDiagonal()
                && blockCompat.isRegularRail(railBlock)
                && CartPhysics.isDiagonalZigzagRail(railShape, travelDirection);
        if (!activePoweredRail && !diagonalZigzagRail) {
            trip.invalidateLookaheadCache();
            trip.recordProcessedBlock(worldId, railX, railY, railZ, false, CartConfig.DEFAULT_SPEED, line.speed());
            cart.setMaxSpeed(CartConfig.DEFAULT_SPEED);
            return;
        }

        int maxLookahead = config.cart().adjustLength() + config.cart().bufferLength();
        int flatLength = CartPhysics.computeIncrementalLookahead(
                trip,
                world,
                worldId,
                railX,
                railY,
                railZ,
                railShape,
                travelDirection,
                line.id(),
                destination.id(),
                destination.index(),
                maxLookahead,
                config.cart().bufferLength(),
                registry,
                blockCompat);

        if (diagonalZigzagRail && flatLength < config.cart().bufferLength()) {
            // Single 90-degree curve or final braking band before diagonal exit: clamp maxSpeed
            // (and ease down if still overspeed) without pushing slow carts into brake rails.
            cart.setMaxSpeed(CartConfig.DEFAULT_SPEED);
            if (speedMag > CartConfig.DEFAULT_SPEED + 1.0e-4) {
                Vector braked = CartPhysics.computeScaledVelocity(velocity, CartConfig.DEFAULT_SPEED);
                if (braked != null) {
                    cart.setVelocity(braked);
                }
            }
            trip.recordProcessedBlock(worldId, railX, railY, railZ, false, CartConfig.DEFAULT_SPEED, line.speed());
            return;
        }

        double targetSpeed = CartPhysics.computeTargetSpeed(flatLength, line.speed(), travelDirection, config.cart());
        Vector scaled = diagonalZigzagRail
                ? CartPhysics.computeDiagonalVelocity(travelDirection, targetSpeed)
                : CartPhysics.computeScaledVelocity(velocity, targetSpeed);
        if (scaled != null) {
            cart.setMaxSpeed(targetSpeed);
            cart.setVelocity(scaled);
            if (CartPhysics.computeLinearSwitchLookahead(targetSpeed)
                    > CartPhysics.computeLinearSwitchLookahead(effectiveSwitchSpeed)) {
                CartPhysics.switchUpcomingRouters(
                        world,
                        railX,
                        railY,
                        railZ,
                        railShape,
                        travelDirection,
                        line.id(),
                        destination.index(),
                        targetSpeed,
                        registry,
                        blockCompat,
                        adopter);
            }
            trip.recordProcessedBlock(
                    worldId, railX, railY, railZ, true, diagonalZigzagRail, targetSpeed, line.speed());
        } else {
            trip.recordProcessedBlock(worldId, railX, railY, railZ, false, CartConfig.DEFAULT_SPEED, line.speed());
            cart.setMaxSpeed(CartConfig.DEFAULT_SPEED);
        }
    }

    /**
     * Checks boundary access (when enabled) and station arrival/pass-through at {@code (x, y, z)}
     * without allocating {@link BlockPos} or {@link Location} on normal non-station blocks.
     *
     * @return {@code true} if the trip terminated or arrived and {@link #onVehicleMove} must stop
     */
    private boolean checkBlockBoundaryAndStation(
            World world,
            UUID worldId,
            int x,
            int y,
            int z,
            boolean checkBoundary,
            Location from,
            Minecart cart,
            ActiveTrip trip,
            Player rider,
            MetroLine line,
            MetroStation destination,
            CartConfig cartConfig) {
        if (checkBoundary && !trip.matchesLastBoundaryBlock(worldId, x, y, z)) {
            trip.setLastBoundaryBlock(worldId, x, y, z);
            Location checkLoc = new Location(world, x + 0.5, y, z + 0.5);
            if (!protectionGateway.canEnter(rider, checkLoc)) {
                handleBoundaryBlocked(cart, trip, rider, from);
                return true;
            }
        }
        MetroPlatform platform = registry.platformAtRail(worldId, x, y, z);
        if (platform == null) {
            return false;
        }
        MetroStation station = registry.station(platform.stationId());
        if (station == null || !line.id().equals(station.lineId())) {
            return false;
        }
        if (station.id().equals(destination.id())) {
            handleArrival(cart, trip, rider, line, station, platform, cartConfig);
            return true;
        }
        if (!station.id().equals(trip.lastAnnouncedStationId())) {
            handleIntermediateStation(trip, rider, line, station, destination, cartConfig);
        }
        return false;
    }

    private void handleArrival(
            Minecart cart,
            ActiveTrip trip,
            Player rider,
            MetroLine line,
            MetroStation destination,
            MetroPlatform platform,
            CartConfig cartConfig) {
        trip.markArrived(platform.id());
        cart.setMaxSpeed(0.0);
        cart.setVelocity(new Vector(0, 0, 0));
        boolean stillOccupied = snapCartToPlatformRail(cart, trip, platform);

        if (!destination.id().equals(trip.lastAnnouncedStationId())) {
            trip.setLastAnnouncedStationId(destination.id());
            announceArrival(rider, destination, cartConfig.announceMode());
        }

        TripSnapshot existing = registry.asyncSnapshot().trip(rider.getUniqueId());
        if (existing != null) {
            registry.asyncSnapshot().putTrip(
                    rider.getUniqueId(),
                    existing.withProgress(destination.name(), null, null));
        }

        notifyCartArrived(platform.id());

        if (!stillOccupied && trip.markEnded()) {
            removeTripState(trip);
            notifyCartCleared(platform.id());
            scheduleRemoveCart(cart);
        }
    }

    private void handleIntermediateStation(
            ActiveTrip trip,
            Player rider,
            MetroLine line,
            MetroStation station,
            MetroStation destination,
            CartConfig cartConfig) {
        trip.setLastAnnouncedStationId(station.id());
        announcePassing(rider, station, destination, cartConfig.announceMode());

        String nextStationName = CartPhysics.resolveNextStationName(
                line, registry.stations(line.id()), station, destination, trip.originBound());
        TripSnapshot existing = registry.asyncSnapshot().trip(rider.getUniqueId());
        if (existing != null) {
            registry.asyncSnapshot().putTrip(
                    rider.getUniqueId(),
                    existing.withProgress(station.name(), nextStationName, trip.currentDirection()));
        }
    }

    private void announcePassing(
            Player rider,
            MetroStation station,
            MetroStation destination,
            CartConfig.AnnounceMode mode) {
        if (mode == CartConfig.AnnounceMode.NONE) {
            return;
        }
        String text = messages.format(rider, "runtime.cart.passing", station.name(), destination.name());
        if (mode == CartConfig.AnnounceMode.ACTIONBAR) {
            if (!text.isEmpty()) {
                chatCompat.sendActionBar(rider, text);
            }
        } else if (mode == CartConfig.AnnounceMode.TITLE) {
            String title = messages.format(rider, "runtime.cart.title-station", station.name());
            chatCompat.sendTitle(
                    rider,
                    title,
                    text,
                    PASSING_TITLE_FADE_IN,
                    PASSING_TITLE_STAY,
                    PASSING_TITLE_FADE_OUT);
        }
        soundCompat.playSound(rider, rider.getLocation(), BELL_SOUND_KEY, BELL_VOLUME, BELL_PITCH);
    }

    private void announceArrival(
            Player rider,
            MetroStation destination,
            CartConfig.AnnounceMode mode) {
        if (mode == CartConfig.AnnounceMode.NONE) {
            return;
        }
        String text = messages.format(rider, "runtime.cart.arrived", destination.name());
        if (mode == CartConfig.AnnounceMode.ACTIONBAR) {
            if (!text.isEmpty()) {
                chatCompat.sendActionBar(rider, text);
            }
        } else if (mode == CartConfig.AnnounceMode.TITLE) {
            String title = messages.format(rider, "runtime.cart.title-station", destination.name());
            chatCompat.sendTitle(
                    rider,
                    title,
                    text,
                    ARRIVED_TITLE_FADE_IN,
                    ARRIVED_TITLE_STAY,
                    ARRIVED_TITLE_FADE_OUT);
        }
        soundCompat.playSound(rider, rider.getLocation(), BELL_SOUND_KEY, BELL_VOLUME, BELL_PITCH);
    }

    /**
     * Handles {@link VehicleExitEvent} (priority MONITOR, ignoreCancelled = true).
     * NEVER cancels the event so Residence {@code leaveVehicle()} and vanilla dismount work cleanly.
     */
    public void onVehicleExit(VehicleExitEvent event) {
        if (!(event.getVehicle() instanceof Minecart)) {
            return;
        }
        final Minecart cart = (Minecart) event.getVehicle();
        if (isWorldDisabled(cart.getWorld())) {
            return;
        }
        ActiveTrip trip = tripsByCart.get(cart.getUniqueId());
        if (trip == null || trip.isSnapping()) {
            return;
        }
        UUID clearedPlatformId = trip.arrivedPlatformId() != null
                ? trip.arrivedPlatformId()
                : trip.waitingPlatformId();
        if (!trip.markEnded()) {
            return;
        }
        removeTripState(trip);
        if (clearedPlatformId != null) {
            notifyCartCleared(clearedPlatformId);
        }

        scheduleRemoveCart(cart);
    }

    private void scheduleRemoveCart(final Minecart cart) {
        if (scheduler.isEnabled()) {
            scheduler.runLater(1L, new Runnable() {
                @Override
                public void run() {
                    removeCartQuietly(cart);
                }
            });
        } else {
            removeCartQuietly(cart);
        }
    }

    /**
     * Handles {@link VehicleDestroyEvent} (priority HIGH, ignoreCancelled = true).
     * Removes any Metro cart without dropping a minecart item (prevents item duping).
     */
    public void onVehicleDestroy(VehicleDestroyEvent event) {
        if (!(event.getVehicle() instanceof Minecart)) {
            return;
        }
        Minecart cart = (Minecart) event.getVehicle();
        if (isWorldDisabled(cart.getWorld())) {
            return;
        }
        ActiveTrip trip = tripsByCart.get(cart.getUniqueId());
        boolean tagged = cart.getScoreboardTags().contains(CART_TAG);
        if (trip == null && !tagged) {
            return;
        }
        event.setCancelled(true);
        if (trip != null) {
            abortTripAndRemoveCart(trip, false);
        } else {
            removeCartQuietly(cart);
        }
    }

    /**
     * Handles {@link VehicleEntityCollisionEvent} (priority HIGH, ignoreCancelled = true).
     * Prevents mobs and stray entities from derailing occupied Metro trains or nudging waiting carts.
     */
    public void onVehicleEntityCollision(VehicleEntityCollisionEvent event) {
        if (!(event.getVehicle() instanceof Minecart)) {
            return;
        }
        Minecart cart = (Minecart) event.getVehicle();
        if (isWorldDisabled(cart.getWorld())) {
            return;
        }
        ActiveTrip trip = tripsByCart.get(cart.getUniqueId());
        if (trip == null) {
            return;
        }
        event.setCancelled(true);
        event.setCollisionCancelled(true);
        event.setPickupCancelled(true);
    }

    // -------------------------------------------------------------------------
    // Watchdog & cleanup helpers
    // -------------------------------------------------------------------------

    /**
     * Runs one watchdog tick. Invoked automatically every tick by {@link #start()}, and package-visible
     * for deterministic testing.
     */
    void tickWatchdog() {
        watchdogTick++;
        if (tripsByCart.isEmpty()) {
            return;
        }
        MetroConfig config = currentConfig();
        int stallThreshold = config.cart().stallTimeoutTicks();

        List<ActiveTrip> snapshot = new ArrayList<ActiveTrip>(tripsByCart.values());
        for (ActiveTrip trip : snapshot) {
            if (trip.isEnded()) {
                removeTripState(trip);
                continue;
            }
            Minecart cart = trip.cart();
            if (!isCartEntityAlive(cart)) {
                abortTripAndRemoveCart(trip, false);
                continue;
            }
            if (!trip.isStarted()) {
                continue;
            }
            if (trip.isArrived()) {
                if (cart.getPassengers().isEmpty()) {
                    abortTripAndRemoveCart(trip, false);
                }
                continue;
            }

            Player rider = findPlayerPassenger(cart, trip.riderId());
            if (rider == null) {
                abortTripAndRemoveCart(trip, false);
                continue;
            }

            double speed = vectorLength(cart.getVelocity());
            Location currentLoc = cart.getLocation();
            Location prevLoc = trip.lastWatchdogLocation();
            boolean displaced = isDisplaced(prevLoc, currentLoc);
            trip.setLastWatchdogLocation(currentLoc);
            boolean stalledNow = !Double.isFinite(speed)
                    || speed < CartPhysics.STALL_SPEED_THRESHOLD
                    || (prevLoc != null && !displaced);
            if (stalledNow) {
                int stalled = trip.recordStallObservation(watchdogTick);
                if (stalled >= stallThreshold) {
                    handleStall(cart, trip, rider);
                }
            } else {
                trip.resetStall();
            }
        }
    }

    private void handleStall(Minecart cart, ActiveTrip trip, Player rider) {
        if (!trip.markEnded()) {
            return;
        }
        cart.setVelocity(new Vector(0, 0, 0));
        cart.setMaxSpeed(CartConfig.DEFAULT_SPEED);
        removeTripState(trip);
        messages.send(rider, "runtime.cart.stalled");
        cart.eject();
        removeCartQuietly(cart);
    }

    /**
     * Snaps an overshot arrived cart cleanly onto {@code platform.railPos()} center.
     *
     * <p>On live Spigot/Paper ({@code CraftEntity#teleport}), teleporting an entity that still has
     * passengers unconditionally returns {@code false}. When that happens, this method temporarily
     * ejects passengers under {@link ActiveTrip#setSnapping(boolean)}, teleports the empty cart and
     * each passenger to the rail center (preserving yaw/pitch), and re-mounts them.</p>
     *
     * @return {@code true} if the cart remains occupied (or no snap was needed), {@code false} if
     *         re-mounting was rejected by another plugin leaving the arrived cart empty
     */
    private boolean snapCartToPlatformRail(Minecart cart, ActiveTrip trip, MetroPlatform platform) {
        BlockPos railPos = platform.railPos();
        World world = worldLookup.getWorld(railPos.worldId());
        Location current = cart.getLocation();
        if (world == null && current != null) {
            world = current.getWorld();
        }
        if (world == null) {
            return true;
        }
        float yaw = current != null ? current.getYaw() : 0.0f;
        float pitch = current != null ? current.getPitch() : 0.0f;
        Location railCenter = new Location(
                world, railPos.x() + 0.5, railPos.y() + 0.0625, railPos.z() + 0.5, yaw, pitch);
        boolean needsSnap = current == null
                || current.getWorld() == null
                || !world.equals(current.getWorld())
                || current.getBlockX() != railPos.x()
                || current.getBlockY() != railPos.y()
                || current.getBlockZ() != railPos.z()
                || current.distanceSquared(railCenter) > 0.04;
        if (!needsSnap) {
            return true;
        }
        if (cart.teleport(railCenter)) {
            return true;
        }
        List<Entity> existingPassengers = cart.getPassengers();
        if (existingPassengers == null || existingPassengers.isEmpty()) {
            return true;
        }
        List<Entity> passengers = new ArrayList<Entity>(existingPassengers);
        boolean anyRemounted = false;
        trip.setSnapping(true);
        try {
            cart.eject();
            List<Entity> remaining = cart.getPassengers();
            if (remaining != null && !remaining.isEmpty()) {
                for (Entity p : passengers) {
                    cart.removePassenger(p);
                }
            }
            cart.teleport(railCenter);
            cart.setMaxSpeed(0.0);
            cart.setVelocity(new Vector(0, 0, 0));
            for (Entity passenger : passengers) {
                if (passenger == null || passenger.isDead()) {
                    continue;
                }
                Location passengerTarget = railCenter.clone();
                Location passengerLoc = passenger.getLocation();
                if (passengerLoc != null) {
                    passengerTarget.setYaw(passengerLoc.getYaw());
                    passengerTarget.setPitch(passengerLoc.getPitch());
                }
                passenger.teleport(passengerTarget);
                if (cart.addPassenger(passenger)) {
                    anyRemounted = true;
                }
            }
        } finally {
            trip.setSnapping(false);
        }
        return anyRemounted;
    }

    private void handleBoundaryBlocked(Minecart cart, ActiveTrip trip, Player rider, Location safeReturnLocation) {
        if (!trip.markEnded()) {
            return;
        }
        cart.setMaxSpeed(0.0);
        cart.setVelocity(new Vector(0, 0, 0));
        removeTripState(trip);
        messages.send(rider, "runtime.cart.region-blocked");
        cart.eject();
        removeCartQuietly(cart);
        if (safeReturnLocation != null && safeReturnLocation.getWorld() != null) {
            Location riderLoc = rider.getLocation();
            Location target = safeReturnLocation.clone();
            if (riderLoc != null) {
                target.setYaw(riderLoc.getYaw());
                target.setPitch(riderLoc.getPitch());
            }
            rider.teleport(target);
        }
    }

    private void abortTripAndRemoveCart(ActiveTrip trip, boolean ejectPassengers) {
        UUID clearedPlatformId = trip.arrivedPlatformId() != null
                ? trip.arrivedPlatformId()
                : trip.waitingPlatformId();
        if (!trip.markEnded()) {
            return;
        }
        removeTripState(trip);
        if (clearedPlatformId != null) {
            notifyCartCleared(clearedPlatformId);
        }
        Minecart cart = trip.cart();
        if (ejectPassengers && isCartEntityAlive(cart)) {
            cart.eject();
        }
        removeCartQuietly(cart);
    }

    private void removeTripState(ActiveTrip trip) {
        tripsByCart.remove(trip.cartId(), trip);
        UUID waitingPlatformId = trip.waitingPlatformId();
        if (waitingPlatformId != null) {
            waitingCartByPlatform.remove(waitingPlatformId, trip.cartId());
        }
        UUID riderId = trip.riderId();
        if (riderId != null) {
            registry.asyncSnapshot().removeTrip(riderId);
        }
        syncActiveCartCount();
        BoardingDecision pendingRefund = trip.takePendingBoardingIfUnstarted();
        if (pendingRefund != null) {
            try {
                pendingRefund.refundOnce();
            } catch (RuntimeException ex) {
                messages.log(Level.WARNING, ex, "runtime.activity.callback-failed", "refundOnce");
            }
        }
    }

    private void syncActiveCartCount() {
        registry.asyncSnapshot().setActiveCartCount(tripsByCart.size());
    }

    private void updateSnapshotDirection(UUID riderId, Direction direction) {
        TripSnapshot existing = registry.asyncSnapshot().trip(riderId);
        if (existing != null) {
            registry.asyncSnapshot().putTrip(riderId, existing.withDirection(direction));
        }
    }

    private boolean canEnterDestination(Player player, MetroStation destination) {
        List<MetroPlatform> platforms = registry.platforms(destination.id());
        if (platforms.isEmpty()) {
            return true;
        }
        boolean checkedAny = false;
        for (MetroPlatform destPlatform : platforms) {
            BlockPos railPos = destPlatform.railPos();
            World world = worldLookup.getWorld(railPos.worldId());
            if (world == null) {
                continue;
            }
            checkedAny = true;
            Location destLoc = new Location(world, railPos.x() + 0.5, railPos.y(), railPos.z() + 0.5);
            if (protectionGateway.canEnter(player, destLoc)) {
                return true;
            }
        }
        return !checkedAny;
    }

    private void notifyCartWaiting(UUID platformId) {
        for (PlatformActivityListener listener : activityListeners) {
            try {
                listener.onCartWaiting(platformId);
            } catch (RuntimeException ex) {
                messages.log(Level.WARNING, ex, "runtime.activity.callback-failed", "onCartWaiting");
            }
        }
    }

    private void notifyCartDeparted(UUID platformId) {
        for (PlatformActivityListener listener : activityListeners) {
            try {
                listener.onCartDeparted(platformId);
            } catch (RuntimeException ex) {
                messages.log(Level.WARNING, ex, "runtime.activity.callback-failed", "onCartDeparted");
            }
        }
    }

    private void notifyCartArrived(UUID platformId) {
        for (PlatformActivityListener listener : activityListeners) {
            try {
                listener.onCartArrived(platformId);
            } catch (RuntimeException ex) {
                messages.log(Level.WARNING, ex, "runtime.activity.callback-failed", "onCartArrived");
            }
        }
    }

    private void notifyCartCleared(UUID platformId) {
        for (PlatformActivityListener listener : activityListeners) {
            try {
                listener.onCartCleared(platformId);
            } catch (RuntimeException ex) {
                messages.log(Level.WARNING, ex, "runtime.activity.callback-failed", "onCartCleared");
            }
        }
    }

    private MetroConfig currentConfig() {
        MetroConfig config = configSupplier.get();
        return config != null ? config : MetroConfig.defaults();
    }

    private boolean isWorldDisabled(World world) {
        return world == null || currentConfig().isWorldDisabled(world.getName());
    }

    private static boolean isCartEntityAlive(Minecart cart) {
        return cart != null && !cart.isDead() && cart.isValid();
    }

    private static void removeCartQuietly(Minecart cart) {
        if (cart != null && !cart.isDead()) {
            cart.remove();
        }
    }

    private static Player findPlayerPassenger(Minecart cart, UUID expectedRiderId) {
        List<Entity> passengers = cart.getPassengers();
        if (passengers == null || passengers.isEmpty()) {
            return null;
        }
        Player fallback = null;
        for (Entity entity : passengers) {
            if (entity instanceof Player) {
                Player player = (Player) entity;
                if (expectedRiderId != null && expectedRiderId.equals(player.getUniqueId())) {
                    return player;
                }
                if (fallback == null) {
                    fallback = player;
                }
            }
        }
        return fallback;
    }

    private static BlockPos toBlockPos(Location location) {
        if (location == null || location.getWorld() == null) {
            return null;
        }
        return new BlockPos(
                location.getWorld().getUID(),
                location.getBlockX(),
                location.getBlockY(),
                location.getBlockZ());
    }

    private static boolean isDisplaced(Location a, Location b) {
        if (a == null || b == null) {
            return false;
        }
        World worldA = a.getWorld();
        World worldB = b.getWorld();
        if (worldA == null || worldB == null || !worldA.getUID().equals(worldB.getUID())) {
            return true;
        }
        double dx = b.getX() - a.getX();
        double dy = b.getY() - a.getY();
        double dz = b.getZ() - a.getZ();
        if (!Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)) {
            return false;
        }
        return dx * dx + dy * dy + dz * dz >= STALL_DISPLACEMENT_SQ;
    }

    private static double vectorLength(Vector velocity) {
        if (velocity == null) {
            return 0.0;
        }
        double x = velocity.getX();
        double y = velocity.getY();
        double z = velocity.getZ();
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return Double.NaN;
        }
        return Math.sqrt(x * x + y * y + z * z);
    }
}
