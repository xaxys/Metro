package com.github.xaxys.metro.command;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.bukkit.command.CommandSender;

import com.github.xaxys.metro.compat.CompatReport;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.service.MetroService;
import com.github.xaxys.metro.service.WorldLookup;
import com.github.xaxys.metro.state.MetroRegistry;

/**
 * Immutable dependency bundle shared by {@link MetroCommand}, subcommand handlers, and
 * {@link Completions}, keeping command execution decoupled from {@code MetroPlugin} for unit tests.
 */
public final class CommandContext {

    /**
     * Callback invoked by {@code /metro reload}.
     */
    @FunctionalInterface
    public interface ReloadAction {
        void reload(CommandSender actor);
    }

    private final MetroRegistry registry;
    private final MetroService metroService;
    private final MessageService messages;
    private final PermissionService permissions;
    private final WorldLookup worlds;
    private final Supplier<MetroConfig> configSupplier;
    private final Supplier<CompatReport> compatReportSupplier;
    private final Supplier<String> storageBackendSupplier;
    private final Supplier<Map<String, String>> storageDiagnosticsSupplier;
    private final ReloadAction reloadAction;
    private final BooleanSupplier debugStateSupplier;
    private final Consumer<Boolean> debugStateSetter;
    private final Consumer<UUID> postLineRefreshAction;

    public CommandContext(
            MetroRegistry registry,
            MetroService metroService,
            MessageService messages,
            PermissionService permissions,
            WorldLookup worlds,
            Supplier<MetroConfig> configSupplier,
            Supplier<CompatReport> compatReportSupplier,
            Supplier<String> storageBackendSupplier,
            Supplier<Map<String, String>> storageDiagnosticsSupplier,
            ReloadAction reloadAction,
            BooleanSupplier debugStateSupplier,
            Consumer<Boolean> debugStateSetter) {
        this(
                registry,
                metroService,
                messages,
                permissions,
                worlds,
                configSupplier,
                compatReportSupplier,
                storageBackendSupplier,
                storageDiagnosticsSupplier,
                reloadAction,
                debugStateSupplier,
                debugStateSetter,
                null);
    }

    public CommandContext(
            MetroRegistry registry,
            MetroService metroService,
            MessageService messages,
            PermissionService permissions,
            WorldLookup worlds,
            Supplier<MetroConfig> configSupplier,
            Supplier<CompatReport> compatReportSupplier,
            Supplier<String> storageBackendSupplier,
            Supplier<Map<String, String>> storageDiagnosticsSupplier,
            ReloadAction reloadAction,
            BooleanSupplier debugStateSupplier,
            Consumer<Boolean> debugStateSetter,
            Consumer<UUID> postLineRefreshAction) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.metroService = Objects.requireNonNull(metroService, "metroService");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.permissions = Objects.requireNonNull(permissions, "permissions");
        this.worlds = Objects.requireNonNull(worlds, "worlds");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.compatReportSupplier = Objects.requireNonNull(compatReportSupplier, "compatReportSupplier");
        this.storageBackendSupplier = Objects.requireNonNull(storageBackendSupplier, "storageBackendSupplier");
        this.storageDiagnosticsSupplier = Objects.requireNonNull(
                storageDiagnosticsSupplier, "storageDiagnosticsSupplier");
        this.reloadAction = Objects.requireNonNull(reloadAction, "reloadAction");
        this.debugStateSupplier = Objects.requireNonNull(debugStateSupplier, "debugStateSupplier");
        this.debugStateSetter = Objects.requireNonNull(debugStateSetter, "debugStateSetter");
        this.postLineRefreshAction = postLineRefreshAction;
    }

    public MetroRegistry registry() {
        return registry;
    }

    public MetroService metroService() {
        return metroService;
    }

    public MessageService messages() {
        return messages;
    }

    public PermissionService permissions() {
        return permissions;
    }

    public WorldLookup worlds() {
        return worlds;
    }

    public MetroConfig config() {
        return configSupplier.get();
    }

    public CompatReport compatReport() {
        CompatReport report = compatReportSupplier.get();
        return report != null ? report : CompatReport.builder().build();
    }

    public String storageBackend() {
        String name = storageBackendSupplier.get();
        return name == null ? "unknown" : name;
    }

    public Map<String, String> storageDiagnostics() {
        Map<String, String> map = storageDiagnosticsSupplier.get();
        return map != null ? map : Collections.<String, String>emptyMap();
    }

    public void reload(CommandSender actor) {
        reloadAction.reload(actor);
    }

    public boolean isDebugEnabled() {
        return debugStateSupplier.getAsBoolean();
    }

    public void setDebugEnabled(boolean enabled) {
        debugStateSetter.accept(Boolean.valueOf(enabled));
    }

    /** Notifies optional sign subsystems (e.g. {@code [Metro:gate]}) after {@code /metro mode} or {@code /metro update}. */
    public void notifyLineRefreshed(UUID lineIdOrNullForAll) {
        if (postLineRefreshAction != null) {
            postLineRefreshAction.accept(lineIdOrNullForAll);
        }
    }
}
