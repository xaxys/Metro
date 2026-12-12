package com.github.xaxys.metro.integration.worldedit;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.state.RegistrySnapshot;
import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.event.extent.EditSessionEvent;
import com.sk89q.worldedit.extension.platform.Actor;
import com.sk89q.worldedit.util.eventbus.EventBus;
import com.sk89q.worldedit.util.eventbus.Subscribe;
import com.sk89q.worldedit.world.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Isolated WorldEdit EventBus bridge loaded reflectively by {@link WorldEditHook} only after
 * confirming WorldEdit or FastAsyncWorldEdit is enabled.
 */
public final class WorldEditEventBridge implements WorldEditHook.Registration {

    private static final String DESTROY_PERMISSION = "metro.destroy";

    private final EventBus eventBus;
    private final EditSessionSubscriber subscriber;
    private boolean registered;

    WorldEditEventBridge(
            Plugin plugin,
            RegistrySnapshot snapshot,
            MessageService messages,
            MainThreadScheduler scheduler,
            BooleanSupplier protectModeSupplier,
            Supplier<Consumer<Set<BlockPos>>> callbackSupplier) {
        WorldEdit worldEdit = WorldEdit.getInstance();
        if (worldEdit == null) {
            throw new IllegalStateException("integration.worldedit.no-instance");
        }
        this.eventBus = Objects.requireNonNull(worldEdit.getEventBus(), "eventBus");
        this.subscriber = new EditSessionSubscriber(
                plugin, snapshot, messages, scheduler, protectModeSupplier, callbackSupplier);
    }

    @Override
    public void register() {
        if (!registered) {
            eventBus.register(subscriber);
            registered = true;
        }
    }

    @Override
    public void unregister() {
        if (registered) {
            registered = false;
            eventBus.unregister(subscriber);
        }
    }

    /**
     * Public subscriber class so WorldEdit's {@link EventBus} can invoke {@link #onEditSession}
     * without reflective access issues.
     */
    public static final class EditSessionSubscriber {

        private final Plugin plugin;
        private final RegistrySnapshot snapshot;
        private final MessageService messages;
        private final MainThreadScheduler scheduler;
        private final BooleanSupplier protectModeSupplier;
        private final Supplier<Consumer<Set<BlockPos>>> callbackSupplier;

        private EditSessionSubscriber(
                Plugin plugin,
                RegistrySnapshot snapshot,
                MessageService messages,
                MainThreadScheduler scheduler,
                BooleanSupplier protectModeSupplier,
                Supplier<Consumer<Set<BlockPos>>> callbackSupplier) {
            this.plugin = plugin;
            this.snapshot = snapshot;
            this.messages = messages;
            this.scheduler = scheduler;
            this.protectModeSupplier = protectModeSupplier;
            this.callbackSupplier = callbackSupplier;
        }

        @Subscribe
        public void onEditSession(EditSessionEvent event) {
            if (event == null || event.getStage() != EditSession.Stage.BEFORE_CHANGE || event.getExtent() == null) {
                return;
            }
            World weWorld = event.getWorld();
            if (weWorld == null) {
                return;
            }
            UUID worldId = resolveWorldId(weWorld);
            if (worldId == null) {
                return;
            }
            Actor actor = event.getActor();
            boolean actorCanDestroy = actor != null && actor.hasPermission(DESTROY_PERMISSION);
            Runnable notifyProtected = buildProtectedNotifier(actor);
            Consumer<Set<BlockPos>> callback = callbackSupplier.get();
            WorldEditSessionTracker tracker = new WorldEditSessionTracker(
                    worldId,
                    protectModeSupplier.getAsBoolean(),
                    actorCanDestroy,
                    snapshot,
                    scheduler,
                    callback,
                    notifyProtected);
            event.setExtent(new MetroWorldEditExtent(event.getExtent(), tracker));
        }

        private UUID resolveWorldId(World weWorld) {
            try {
                org.bukkit.World bukkitWorld = BukkitAdapter.adapt(weWorld);
                if (bukkitWorld != null) {
                    return bukkitWorld.getUID();
                }
            } catch (Throwable ignored) {
                // Fall back to name lookup for FAWE / custom WorldEdit worlds.
            }
            String name = weWorld.getName();
            if (name == null || name.isEmpty()) {
                return null;
            }
            org.bukkit.World bukkitWorld = plugin.getServer().getWorld(name);
            return bukkitWorld == null ? null : bukkitWorld.getUID();
        }

        private Runnable buildProtectedNotifier(Actor actor) {
            if (actor == null || !actor.isPlayer()) {
                return null;
            }
            final UUID actorUuid = actor.getUniqueId();
            if (actorUuid == null) {
                return null;
            }
            return new Runnable() {
                @Override
                public void run() {
                    scheduler.runOnMainThread(new Runnable() {
                        @Override
                        public void run() {
                            Player player = plugin.getServer().getPlayer(actorUuid);
                            if (player != null && player.isOnline()) {
                                messages.send(player, "integration.worldedit.protected");
                            }
                        }
                    });
                }
            };
        }
    }
}
