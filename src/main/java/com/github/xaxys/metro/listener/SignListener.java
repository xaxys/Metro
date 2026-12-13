package com.github.xaxys.metro.listener;

import java.util.Objects;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.SignChangeEvent;

import com.github.xaxys.metro.command.PermissionService;
import com.github.xaxys.metro.compat.SignAccess;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.fare.CreationCostService;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.BlockPos;
import com.github.xaxys.metro.model.Direction;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.MetroPlatform;
import com.github.xaxys.metro.model.MetroRouter;
import com.github.xaxys.metro.runtime.SchedulerAdapter;
import com.github.xaxys.metro.service.MetroService;
import com.github.xaxys.metro.service.OperationReport;
import com.github.xaxys.metro.service.ProtectionGateway;
import com.github.xaxys.metro.service.SignParser;
import com.github.xaxys.metro.service.SignRenderer;
import com.github.xaxys.metro.state.MetroRegistry;

/**
 * Hardened Bukkit {@link SignChangeEvent} listener handling {@code [Metro]} and
 * {@code [Metro:router]} creation while protecting existing Metro signs (including MC 1.20+
 * back-side edits).
 */
public final class SignListener implements Listener {

    /** Permission required to create Metro station/platform or router signs. */
    public static final String PERM_CREATE = "metro.create";

    private final MetroService metroService;
    private final MetroRegistry registry;
    private final SignAccess signAccess;
    private final Supplier<MetroConfig> configSupplier;
    private final MessageService messages;
    private final SchedulerAdapter scheduler;
    private final Predicate<BlockPos> externalSignPositionGuard;
    private final CreationCostService creationCostService;

    public SignListener(
            MetroService metroService,
            MetroRegistry registry,
            SignAccess signAccess,
            Supplier<MetroConfig> configSupplier,
            MessageService messages,
            SchedulerAdapter scheduler) {
        this(metroService, registry, signAccess, configSupplier, messages, scheduler, null, null);
    }

    public SignListener(
            MetroService metroService,
            MetroRegistry registry,
            SignAccess signAccess,
            Supplier<MetroConfig> configSupplier,
            MessageService messages,
            SchedulerAdapter scheduler,
            Predicate<BlockPos> externalSignPositionGuard) {
        this(metroService, registry, signAccess, configSupplier, messages, scheduler, externalSignPositionGuard, null);
    }

    public SignListener(
            MetroService metroService,
            MetroRegistry registry,
            SignAccess signAccess,
            Supplier<MetroConfig> configSupplier,
            MessageService messages,
            SchedulerAdapter scheduler,
            Predicate<BlockPos> externalSignPositionGuard,
            CreationCostService creationCostService) {
        this.metroService = Objects.requireNonNull(metroService, "metroService");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.signAccess = Objects.requireNonNull(signAccess, "signAccess");
        this.configSupplier = Objects.requireNonNull(configSupplier, "configSupplier");
        this.messages = Objects.requireNonNull(messages, "messages");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.externalSignPositionGuard = externalSignPositionGuard != null
                ? externalSignPositionGuard
                : pos -> false;
        this.creationCostService = creationCostService;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSignChange(SignChangeEvent event) {
        Block block = event.getBlock();
        if (block == null) {
            return;
        }
        World world = block.getWorld();
        if (world == null || currentConfig().isWorldDisabled(world.getName())) {
            return;
        }

        final BlockPos signPos = new BlockPos(world.getUID(), block.getX(), block.getY(), block.getZ());
        Player player = event.getPlayer();

        // Protect any already-registered Metro or PSD sign from front or back edits.
        if (registry.isMetroSignPosition(signPos) || externalSignPositionGuard.test(signPos)) {
            event.setCancelled(true);
            messages.send(player, "runtime.sign.edit-protected");
            return;
        }

        // Only FRONT side edits may create Metro signs on MC 1.20+.
        if (signAccess.getEditedSide(event) != SignAccess.Side.FRONT) {
            return;
        }

        String[] lines = event.getLines();
        SignParser.Kind kind = SignParser.detectKind(lines);
        if (kind == SignParser.Kind.NONE) {
            return;
        }

        PermissionService permissions = metroService.permissionService();
        if (!permissions.canCreate(player)) {
            event.setCancelled(true);
            messages.send(player, "common.no-permission");
            return;
        }

        if (!metroService.protectionGateway().allows(player, ProtectionGateway.Action.CREATE, block.getLocation())) {
            event.setCancelled(true);
            messages.send(player, "integration.protection.denied-create");
            return;
        }

        final SignRenderer renderer = metroService.signRenderer();
        if (!renderer.isAllowedSignBlock(block)) {
            event.setCancelled(true);
            messages.send(player, "service.sign.unsupported-type");
            return;
        }

        if (kind == SignParser.Kind.PLATFORM) {
            handlePlatformSign(event, player, block, signPos, lines, renderer, permissions);
        } else {
            handleRouterSign(event, player, block, signPos, lines, renderer, permissions);
        }
    }

    private void handlePlatformSign(
            SignChangeEvent event,
            Player player,
            Block block,
            final BlockPos signPos,
            String[] lines,
            final SignRenderer renderer,
            PermissionService permissions) {
        SignParser.ParseResult<SignParser.ParsedPlatformSign> parsed = SignParser.parsePlatformSign(lines);
        if (!parsed.isSuccess()) {
            applyLines(event, renderer.renderErrorLines());
            messages.send(player, parsed.error());
            return;
        }

        SignParser.ParsedPlatformSign data = parsed.value();
        MetroLine existingLine = registry.lineByName(data.lineName());
        if (existingLine != null && !permissions.canEditLine(player, existingLine)) {
            event.setCancelled(true);
            messages.send(player, "service.line.not-owner", existingLine.name());
            return;
        }

        CreationCostService.ChargeDecision charge = CreationCostService.ChargeDecision.allow();
        if (creationCostService != null) {
            CreationCostService.Kind creationKind = null;
            if (existingLine == null) {
                creationKind = CreationCostService.Kind.LINE;
            } else if (registry.stationByName(existingLine.id(), data.stationName()) == null) {
                creationKind = CreationCostService.Kind.STATION;
            }
            if (creationKind != null) {
                charge = creationCostService.checkAndCharge(player, creationKind, existingLine);
                if (!charge.allowed()) {
                    event.setCancelled(true);
                    messages.send(player, charge.denialMessage());
                    return;
                }
            }
        }

        Direction signFacing = renderer.resolveSignFacing(block);
        OperationReport report;
        try {
            report = metroService.createOrAttachPlatform(
                    player,
                    signPos,
                    signFacing,
                    data.lineName(),
                    data.index(),
                    data.launchDirection(),
                    data.bound(),
                    data.stationName());
        } catch (RuntimeException e) {
            charge.refundOnce();
            throw e;
        }
        if (!report.success()) {
            charge.refundOnce();
            applyLines(event, renderer.renderErrorLines());
            return;
        }

        MetroPlatform created = registry.platformAtSign(signPos);
        if (created != null) {
            String[] rendered = renderer.renderPlatformLines(created);
            if (rendered != null) {
                applyLines(event, rendered);
            }
            scheduleWax(renderer, signPos);
        }
    }

    private void handleRouterSign(
            SignChangeEvent event,
            Player player,
            Block block,
            final BlockPos signPos,
            String[] lines,
            final SignRenderer renderer,
            PermissionService permissions) {
        SignParser.ParseResult<SignParser.ParsedRouterSign> parsed = SignParser.parseRouterSign(lines);
        if (!parsed.isSuccess()) {
            applyLines(event, renderer.renderErrorLines());
            messages.send(player, parsed.error());
            return;
        }

        SignParser.ParsedRouterSign data = parsed.value();
        MetroLine existingLine = registry.lineByName(data.lineName());
        if (existingLine != null && !permissions.canEditLine(player, existingLine)) {
            event.setCancelled(true);
            messages.send(player, "service.line.not-owner", existingLine.name());
            return;
        }

        CreationCostService.ChargeDecision charge = CreationCostService.ChargeDecision.allow();
        if (creationCostService != null && existingLine != null) {
            charge = creationCostService.checkAndCharge(player, CreationCostService.Kind.ROUTER, existingLine);
            if (!charge.allowed()) {
                event.setCancelled(true);
                messages.send(player, charge.denialMessage());
                return;
            }
        }

        Direction facing = renderer.resolveCardinalFacing(block);
        OperationReport report;
        try {
            report = metroService.createRouter(
                    player,
                    signPos,
                    facing,
                    data.lineName(),
                    data.rule0(),
                    data.rule1());
        } catch (RuntimeException e) {
            charge.refundOnce();
            throw e;
        }
        if (!report.success()) {
            charge.refundOnce();
            applyLines(event, renderer.renderErrorLines());
            return;
        }

        MetroRouter created = registry.routerAtSign(signPos);
        if (created != null) {
            String[] rendered = renderer.renderRouterLines(created);
            if (rendered != null) {
                applyLines(event, rendered);
            }
            scheduleWax(renderer, signPos);
        }
    }

    private void scheduleWax(final SignRenderer renderer, final BlockPos signPos) {
        if (!signAccess.supportsWaxing() || !currentConfig().sign().waxSigns()) {
            return;
        }
        if (scheduler.isEnabled()) {
            scheduler.runLater(1L, new Runnable() {
                @Override
                public void run() {
                    renderer.ensureWaxed(signPos);
                }
            });
        }
    }

    private static void applyLines(SignChangeEvent event, String[] lines) {
        if (lines == null) {
            return;
        }
        for (int i = 0; i < SignAccess.LINE_COUNT; i++) {
            String line = i < lines.length && lines[i] != null ? lines[i] : "";
            event.setLine(i, line);
        }
    }

    private MetroConfig currentConfig() {
        MetroConfig config = configSupplier.get();
        return config != null ? config : MetroConfig.defaults();
    }
}
