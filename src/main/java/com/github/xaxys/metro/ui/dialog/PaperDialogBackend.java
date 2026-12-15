package com.github.xaxys.metro.ui.dialog;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;

import com.github.xaxys.metro.compat.reflect.Reflect;
import com.github.xaxys.metro.compat.reflect.ReflectException;
import com.github.xaxys.metro.config.ConfigService;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.ui.MetroGuiBackend;
import com.github.xaxys.metro.ui.MetroPanelController;
import com.github.xaxys.metro.ui.PanelAction;
import com.github.xaxys.metro.ui.PanelActionDispatcher;
import com.github.xaxys.metro.ui.PanelViewModel;

/**
 * Pure-reflection / cached-{@link MethodHandle} {@link MetroGuiBackend} driving Paper 1.21.7 - 26.x
 * native Dialogs ({@code io.papermc.paper.dialog.Dialog} +
 * {@code io.papermc.paper.event.player.PlayerCustomClickEvent}).
 *
 * <p>Compiles strictly to Java 8 bytecode with zero compile-time dependency on Java 21
 * {@code paper-api}, keeping MC 1.11.2 - 26.x single-JAR linkage completely clean.</p>
 */
public final class PaperDialogBackend implements MetroGuiBackend {

    private static final int DIALOG_BROWSER_PAGE_SIZE = 12;
    private static final int DIALOG_STATIONS_PAGE_SIZE = 10;
    private static final int DIALOG_MANAGERS_PAGE_SIZE = 10;
    public static final int BUTTON_WIDTH_GRID = 160;
    public static final int BUTTON_WIDTH_EXIT = 160;
    public static final int INPUT_WIDTH = 328;
    public static final int BODY_WIDTH = 340;

    private final MessageService messages;
    private final PaperHandles handles;
    private final DialogSessionStore sessions;
    private final AtomicBoolean listenersRegistered = new AtomicBoolean(false);
    private volatile QuitListener registeredListener;
    private volatile PanelActionDispatcher dispatcher;

    private PaperDialogBackend(MessageService messages, PaperHandles handles, DialogSessionStore sessions) {
        this.messages = Objects.requireNonNull(messages, "messages");
        this.handles = Objects.requireNonNull(handles, "handles");
        this.sessions = Objects.requireNonNull(sessions, "sessions");
    }

    /**
     * Probes whether Paper 1.21.7+ Dialog API classes and methods are present and resolvable.
     */
    public static boolean isSupported() {
        return PaperHandles.tryResolve() != null;
    }

    /**
     * Creates a {@link PaperDialogBackend} if Paper Dialog API handles resolve cleanly, or returns
     * {@code null} so {@link com.github.xaxys.metro.compat.reflect.VersionedDispatcher} moves to
     * the next candidate.
     */
    public static PaperDialogBackend tryCreate(MessageService messages) {
        PaperHandles resolved = PaperHandles.tryResolve();
        if (resolved == null) {
            return null;
        }
        return new PaperDialogBackend(messages, resolved, new DialogSessionStore());
    }

    @Override
    public String backendId() {
        return ID_PAPER_DIALOG;
    }

    @Override
    public boolean isDialogBased() {
        return true;
    }

    @Override
    public int browserPageSize() {
        return DIALOG_BROWSER_PAGE_SIZE;
    }

    @Override
    public int stationsPageSize() {
        return DIALOG_STATIONS_PAGE_SIZE;
    }

    @Override
    public int managersPageSize() {
        return DIALOG_MANAGERS_PAGE_SIZE;
    }

    @Override
    public void registerListeners(Plugin plugin, PanelActionDispatcher actionDispatcher) {
        this.dispatcher = Objects.requireNonNull(actionDispatcher, "actionDispatcher");
        if (plugin != null && listenersRegistered.compareAndSet(false, true)) {
            QuitListener quitListener = new QuitListener(sessions);
            try {
                plugin.getServer().getPluginManager().registerEvents(quitListener, plugin);
                plugin.getServer().getPluginManager().registerEvent(
                        handles.customClickEventClass,
                        quitListener,
                        EventPriority.NORMAL,
                        new EventExecutor() {
                            @Override
                            public void execute(Listener listener, Event event) {
                                handleCustomClickEvent(event);
                            }
                        },
                        plugin,
                        false);
                this.registeredListener = quitListener;
            } catch (Throwable failure) {
                try {
                    HandlerList.unregisterAll(quitListener);
                } catch (Throwable ignored) {
                    // Best-effort cleanup
                }
                listenersRegistered.set(false);
                throw failure;
            }
        }
    }

    @Override
    public void unregisterListeners() {
        QuitListener listener = this.registeredListener;
        this.registeredListener = null;
        if (listener != null) {
            try {
                HandlerList.unregisterAll(listener);
            } catch (Throwable ignored) {
                // Ignore unregister failures during shutdown/fallback
            }
        }
        listenersRegistered.set(false);
    }

    @Override
    public void openLineBrowser(
            Player player,
            PanelViewModel.LineBrowserView view,
            PanelActionDispatcher actionDispatcher) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(view, "view");
        this.dispatcher = Objects.requireNonNull(actionDispatcher, "actionDispatcher");

        DialogSessionStore.SessionBuilder sb = sessions.beginSession(player);
        String titleKey = view.manageableOnly() ? "ui.title.browser-manageable" : "ui.title.browser-all";
        String title = messages.format(
                player, titleKey, Integer.valueOf(view.page() + 1), Integer.valueOf(view.totalPages()));

        List<Object> body = new ArrayList<Object>(1);
        String subKey = view.manageableOnly()
                ? "ui.dialog.browser-subtitle-manageable"
                : "ui.dialog.browser-subtitle-all";
        String subtitle = messages.format(player, subKey, Integer.valueOf(view.totalLines()));
        if (view.lines().isEmpty()) {
            String emptyKey = view.manageableOnly()
                    ? "ui.dialog.browser-empty-manageable"
                    : "ui.dialog.browser-empty-all";
            body.add(plainBody(subtitle + "\n" + messages.format(player, emptyKey)));
        } else {
            body.add(plainBody(subtitle));
        }

        List<Object> actions = new ArrayList<Object>();
        for (PanelViewModel.LineSummary line : view.lines()) {
            String label = messages.format(
                    player,
                    "ui.dialog.browser-line-button",
                    line.name(),
                    line.roleTag(),
                    Integer.valueOf(line.stationCount()));
            String tooltip = String.join(
                    "\n",
                    messages.lines(
                            player,
                            "ui.button.line-item-lore",
                            line.modeLabel(),
                            Double.valueOf(line.speed()),
                            line.effectiveFareText(),
                            line.fareSourceLabel(),
                            Integer.valueOf(line.stationCount()),
                            Integer.valueOf(line.platformCount()),
                            Integer.valueOf(line.routerCount())));
            actions.add(customButton(
                    label,
                    tooltip,
                    BUTTON_WIDTH_GRID,
                    sb.bindKeyValue(PanelAction.openDetail(line.lineId(), view.manageableOnly(), view.page()))));
        }

        if (view.canToggleFilter()) {
            String filterKey = view.manageableOnly()
                    ? "ui.button.filter-to-all"
                    : "ui.button.filter-to-manageable";
            String filterLoreKey = view.manageableOnly()
                    ? "ui.button.filter-to-all-lore"
                    : "ui.button.filter-to-manageable-lore";
            actions.add(customButton(
                    messages.format(player, filterKey),
                    messages.format(player, filterLoreKey),
                    BUTTON_WIDTH_GRID,
                    sb.bindKeyValue(PanelAction.openBrowser(!view.manageableOnly(), 0))));
        }
        if (view.canEditSettings()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.settings-name"),
                    messages.format(player, "ui.button.settings-lore"),
                    BUTTON_WIDTH_GRID,
                    sb.bindKeyValue(PanelAction.openSettings(
                            PanelViewModel.SettingsTab.FARE, view.manageableOnly(), view.page()))));
        }
        if (view.page() > 0) {
            actions.add(customButton(
                    messages.format(player, "ui.button.prev-page"),
                    messages.format(
                            player,
                            "ui.button.page-lore",
                            Integer.valueOf(view.page()),
                            Integer.valueOf(view.totalPages())),
                    BUTTON_WIDTH_GRID,
                    sb.bindKeyValue(PanelAction.openBrowser(view.manageableOnly(), view.page() - 1))));
        }
        if (view.page() + 1 < view.totalPages()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.next-page"),
                    messages.format(
                            player,
                            "ui.button.page-lore",
                            Integer.valueOf(view.page() + 2),
                            Integer.valueOf(view.totalPages())),
                    BUTTON_WIDTH_GRID,
                    sb.bindKeyValue(PanelAction.openBrowser(view.manageableOnly(), view.page() + 1))));
        }
        if (actions.isEmpty()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.refresh-browser"),
                    null,
                    BUTTON_WIDTH_GRID,
                    sb.bindKeyValue(PanelAction.openBrowser(view.manageableOnly(), view.page()))));
        }

        Object exitButton = customButton(
                messages.format(player, "ui.button.close"),
                null,
                BUTTON_WIDTH_EXIT,
                sb.bindKeyValue(PanelAction.close()));

        Object dialog = createMultiActionDialog(
                title, body, Collections.emptyList(), actions, exitButton, 2);
        showDialog(player, sb.build(), dialog);
    }

    @Override
    public void openLineDetail(
            Player player,
            PanelViewModel.LineDetailView view,
            PanelActionDispatcher actionDispatcher) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(view, "view");
        this.dispatcher = Objects.requireNonNull(actionDispatcher, "actionDispatcher");

        DialogSessionStore.SessionBuilder sb = sessions.beginSession(player);
        String title = messages.format(player, "ui.title.detail", view.name());

        List<Object> body = Collections.singletonList(plainBody(messages.format(
                player,
                "ui.dialog.detail-body",
                view.name(),
                view.roleTag(),
                view.modeLabel(),
                Double.valueOf(view.speed()),
                view.effectiveFareText(),
                view.fareSourceLabel(),
                view.creatorLabel(),
                Integer.valueOf(view.stationCount()),
                Integer.valueOf(view.platformCount()),
                Integer.valueOf(view.routerCount()),
                Integer.valueOf(view.managerCount()))));

        List<Object> inputs = new ArrayList<Object>(3);
        if (view.canMode()) {
            List<Object> modeEntries = new ArrayList<Object>(3);
            for (LineMode m : new LineMode[] {LineMode.NORMAL, LineMode.LOOP, LineMode.ONEWAY}) {
                String label = messages.format(player, "common.mode." + m.key());
                modeEntries.add(singleOptionEntry(m.key(), label, m == view.mode()));
            }
            inputs.add(singleOptionInput(
                    MetroPanelController.INPUT_MODE,
                    messages.format(player, "ui.dialog.input-mode"),
                    modeEntries));
        }
        if (view.canSpeed() && view.maxSpeed() > view.minSpeed() + 0.001) {
            float start = (float) view.minSpeed();
            float end = (float) view.maxSpeed();
            float initial = (float) Math.max(start, Math.min(end, view.speed()));
            inputs.add(numberRangeInput(
                    MetroPanelController.INPUT_SPEED,
                    messages.format(player, "ui.dialog.input-speed"),
                    start,
                    end,
                    initial,
                    0.1f));
        }
        if (view.canFare()) {
            String initialFare = view.fareOverrideText() != null ? view.fareOverrideText() : "";
            inputs.add(textInput(
                    MetroPanelController.INPUT_FARE,
                    messages.format(player, "ui.dialog.input-fare"),
                    initialFare,
                    32));
        }

        List<Object> actions = new ArrayList<Object>();
        if (!inputs.isEmpty()) {
            actions.add(customButton(
                    messages.format(player, "ui.dialog.apply-settings"),
                    null,
                    BUTTON_WIDTH_GRID,
                    sb.bindKeyValue(PanelAction.applyDetailForm(
                            view.lineId(), view.returnManageableOnly(), view.returnPage(), null))));
        }
        if (view.canUpdate()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.refresh-signs-name"),
                    messages.format(player, "ui.button.refresh-signs-lore"),
                    BUTTON_WIDTH_GRID,
                    sb.bindKeyValue(PanelAction.refreshSigns(
                            view.lineId(), view.returnManageableOnly(), view.returnPage()))));
        }
        actions.add(customButton(
                messages.format(player, "ui.button.stations-name", Integer.valueOf(view.stationCount())),
                messages.format(player, "ui.button.stations-lore"),
                BUTTON_WIDTH_GRID,
                sb.bindKeyValue(PanelAction.openStations(
                        view.lineId(), 0, view.returnManageableOnly(), view.returnPage()))));
        if (view.canTrust()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.managers-name", Integer.valueOf(view.managerCount())),
                    messages.format(player, "ui.button.managers-lore"),
                    BUTTON_WIDTH_GRID,
                    sb.bindKeyValue(PanelAction.openManagers(
                            view.lineId(), 0, view.returnManageableOnly(), view.returnPage()))));
        }
        if (view.canTransferCreator()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.transfer-creator-name"),
                    messages.format(player, "ui.button.transfer-creator-lore"),
                    BUTTON_WIDTH_GRID,
                    sb.bindKeyValue(PanelAction.openTransferCreator(
                            view.lineId(), view.returnManageableOnly(), view.returnPage()))));
        }
        if (view.canRemove()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.remove-line-name"),
                    messages.format(player, "ui.button.remove-line-lore"),
                    BUTTON_WIDTH_GRID,
                    sb.bindKeyValue(PanelAction.requestRemoveLine(
                            view.lineId(), view.returnManageableOnly(), view.returnPage()))));
        }

        Object exitButton = customButton(
                messages.format(player, "ui.button.back"),
                null,
                BUTTON_WIDTH_EXIT,
                sb.bindKeyValue(PanelAction.openBrowser(view.returnManageableOnly(), view.returnPage())));

        Object dialog = createMultiActionDialog(title, body, inputs, actions, exitButton, 2);
        showDialog(player, sb.build(), dialog);
    }

    @Override
    public void openStations(
            Player player,
            PanelViewModel.StationsView view,
            PanelActionDispatcher actionDispatcher) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(view, "view");
        this.dispatcher = Objects.requireNonNull(actionDispatcher, "actionDispatcher");

        DialogSessionStore.SessionBuilder sb = sessions.beginSession(player);
        String title = messages.format(player, "ui.title.stations", view.lineName());

        List<Object> body = new ArrayList<Object>(1);
        if (view.stations().isEmpty()) {
            body.add(plainBody(messages.format(player, "ui.dialog.stations-empty")));
        } else {
            List<String> lines = new ArrayList<String>(view.stations().size() + 1);
            if (view.totalPages() > 1) {
                lines.add(messages.format(
                        player,
                        "ui.button.page-lore",
                        Integer.valueOf(view.page() + 1),
                        Integer.valueOf(view.totalPages())));
            }
            for (PanelViewModel.StationEntry station : view.stations()) {
                List<PanelViewModel.PlatformEntry> platforms = station.platforms();
                if (platforms.isEmpty()) {
                    lines.add(messages.format(
                            player,
                            "ui.button.station-item-name",
                            Integer.valueOf(station.index()),
                            station.name()));
                } else if (platforms.size() == 1) {
                    PanelViewModel.PlatformEntry p = platforms.get(0);
                    String summary = messages.format(
                            player,
                            "ui.button.station-platform-inline",
                            Integer.valueOf(p.tagNumber()),
                            p.boundLabel(),
                            p.directionShort(),
                            p.destinationLabel());
                    lines.add(messages.format(
                            player,
                            "ui.dialog.stations-entry",
                            Integer.valueOf(station.index()),
                            station.name(),
                            summary));
                } else {
                    lines.add(messages.format(
                            player,
                            "ui.button.station-item-name",
                            Integer.valueOf(station.index()),
                            station.name()));
                    for (PanelViewModel.PlatformEntry p : platforms) {
                        lines.add(messages.format(
                                player,
                                "ui.button.station-platform-inline",
                                Integer.valueOf(p.tagNumber()),
                                p.boundLabel(),
                                p.directionShort(),
                                p.destinationLabel()));
                    }
                }
            }
            body.add(plainBody(String.join("\n", lines)));
        }

        List<Object> actions = new ArrayList<Object>();
        if (view.page() > 0) {
            actions.add(customButton(
                    messages.format(player, "ui.button.prev-page"),
                    messages.format(
                            player,
                            "ui.button.page-lore",
                            Integer.valueOf(view.page()),
                            Integer.valueOf(view.totalPages())),
                    BUTTON_WIDTH_GRID,
                    sb.bindKeyValue(PanelAction.openStations(
                            view.lineId(), view.page() - 1, view.returnManageableOnly(), view.returnPage()))));
        }
        if (view.page() + 1 < view.totalPages()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.next-page"),
                    messages.format(
                            player,
                            "ui.button.page-lore",
                            Integer.valueOf(view.page() + 2),
                            Integer.valueOf(view.totalPages())),
                    BUTTON_WIDTH_GRID,
                    sb.bindKeyValue(PanelAction.openStations(
                            view.lineId(), view.page() + 1, view.returnManageableOnly(), view.returnPage()))));
        }
        actions.add(customButton(
                messages.format(player, "ui.button.back"),
                null,
                BUTTON_WIDTH_GRID,
                sb.bindKeyValue(PanelAction.openDetail(
                        view.lineId(), view.returnManageableOnly(), view.returnPage()))));

        Object exitButton = customButton(
                messages.format(player, "ui.button.close"),
                null,
                BUTTON_WIDTH_EXIT,
                sb.bindKeyValue(PanelAction.close()));

        Object dialog = createMultiActionDialog(title, body, Collections.emptyList(), actions, exitButton, 2);
        showDialog(player, sb.build(), dialog);
    }

    @Override
    public void openManagers(
            Player player,
            PanelViewModel.ManagersView view,
            PanelActionDispatcher actionDispatcher) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(view, "view");
        this.dispatcher = Objects.requireNonNull(actionDispatcher, "actionDispatcher");

        DialogSessionStore.SessionBuilder sb = sessions.beginSession(player);
        String title = messages.format(player, "ui.title.managers", view.lineName());

        List<String> headerLines = new ArrayList<String>(2);
        headerLines.add(messages.format(
                player, "ui.dialog.managers-header", Integer.valueOf(view.totalManagers())));
        if (view.totalPages() > 1) {
            headerLines.add(messages.format(
                    player,
                    "ui.button.page-lore",
                    Integer.valueOf(view.page() + 1),
                    Integer.valueOf(view.totalPages())));
        }
        if (view.managers().isEmpty()) {
            headerLines.add(messages.format(player, "ui.dialog.managers-empty"));
        }
        List<Object> body = Collections.singletonList(plainBody(String.join("\n", headerLines)));

        List<Object> inputs = Collections.singletonList(textInput(
                MetroPanelController.INPUT_MANAGER,
                messages.format(player, "ui.dialog.input-manager"),
                "",
                36));

        List<Object> actions = new ArrayList<Object>();
        actions.add(customButton(
                messages.format(player, "ui.dialog.add-manager"),
                null,
                BUTTON_WIDTH_GRID,
                sb.bindKeyValue(PanelAction.addManagerText(
                        view.lineId(), view.page(), view.returnManageableOnly(), view.returnPage(), null))));

        for (PanelViewModel.PlayerEntry mgr : view.managers()) {
            actions.add(customButton(
                    messages.format(player, "ui.dialog.remove-manager-button", mgr.displayName()),
                    messages.format(player, "ui.button.manager-item-lore"),
                    BUTTON_WIDTH_GRID,
                    sb.bindKeyValue(PanelAction.removeManager(
                            view.lineId(),
                            mgr.uuid(),
                            mgr.displayName(),
                            view.page(),
                            view.returnManageableOnly(),
                            view.returnPage()))));
        }
        if (view.page() > 0) {
            actions.add(customButton(
                    messages.format(player, "ui.button.prev-page"),
                    messages.format(
                            player,
                            "ui.button.page-lore",
                            Integer.valueOf(view.page()),
                            Integer.valueOf(view.totalPages())),
                    BUTTON_WIDTH_GRID,
                    sb.bindKeyValue(PanelAction.openManagers(
                            view.lineId(), view.page() - 1, view.returnManageableOnly(), view.returnPage()))));
        }
        if (view.page() + 1 < view.totalPages()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.next-page"),
                    messages.format(
                            player,
                            "ui.button.page-lore",
                            Integer.valueOf(view.page() + 2),
                            Integer.valueOf(view.totalPages())),
                    BUTTON_WIDTH_GRID,
                    sb.bindKeyValue(PanelAction.openManagers(
                            view.lineId(), view.page() + 1, view.returnManageableOnly(), view.returnPage()))));
        }

        Object exitButton = customButton(
                messages.format(player, "ui.button.back"),
                null,
                BUTTON_WIDTH_EXIT,
                sb.bindKeyValue(PanelAction.openDetail(
                        view.lineId(), view.returnManageableOnly(), view.returnPage())));

        Object dialog = createMultiActionDialog(title, body, inputs, actions, exitButton, 2);
        showDialog(player, sb.build(), dialog);
    }

    @Override
    public void openTransferCreator(
            Player player,
            PanelViewModel.TransferCreatorView view,
            PanelActionDispatcher actionDispatcher) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(view, "view");
        this.dispatcher = Objects.requireNonNull(actionDispatcher, "actionDispatcher");

        DialogSessionStore.SessionBuilder sb = sessions.beginSession(player);
        String title = messages.format(player, "ui.title.transfer-creator", view.lineName());
        List<Object> body = Collections.singletonList(plainBody(messages.format(
                player,
                "ui.dialog.transfer-creator-body",
                view.creatorLabel(),
                Integer.valueOf(view.managerCount()))));

        String inputLabelKey = view.canTransferToServerNow()
                ? "ui.dialog.input-new-creator-admin"
                : "ui.dialog.input-new-creator";
        List<Object> inputs = Collections.singletonList(textInput(
                MetroPanelController.INPUT_NEW_CREATOR,
                messages.format(player, inputLabelKey),
                "",
                36));

        List<Object> actions = new ArrayList<Object>();
        actions.add(customButton(
                messages.format(player, "ui.dialog.transfer-creator-submit"),
                messages.format(player, "ui.button.transfer-creator-lore"),
                BUTTON_WIDTH_GRID,
                sb.bindKeyValue(PanelAction.transferCreatorText(
                        view.lineId(), view.returnManageableOnly(), view.returnPage(), null))));

        if (view.canTransferToServerNow()) {
            actions.add(customButton(
                    messages.format(player, "ui.dialog.transfer-creator-server"),
                    messages.format(player, "ui.button.transfer-creator-server-lore"),
                    BUTTON_WIDTH_GRID,
                    sb.bindKeyValue(PanelAction.transferCreatorServer(
                            view.lineId(), view.returnManageableOnly(), view.returnPage()))));
        }

        int quickLimit = Math.min(view.candidates().size(), view.canTransferToServerNow() ? 6 : 7);
        for (int i = 0; i < quickLimit; i++) {
            PanelViewModel.PlayerEntry candidate = view.candidates().get(i);
            actions.add(customButton(
                    messages.format(player, "ui.dialog.transfer-creator-pick", candidate.displayName()),
                    messages.format(player, "ui.button.transfer-creator-pick-lore", candidate.displayName()),
                    BUTTON_WIDTH_GRID,
                    sb.bindKeyValue(PanelAction.transferCreatorUuid(
                            view.lineId(),
                            candidate.uuid(),
                            candidate.displayName(),
                            view.returnManageableOnly(),
                            view.returnPage()))));
        }

        Object exitButton = customButton(
                messages.format(player, "ui.button.back"),
                null,
                BUTTON_WIDTH_EXIT,
                sb.bindKeyValue(PanelAction.openDetail(
                        view.lineId(), view.returnManageableOnly(), view.returnPage())));

        Object dialog = createMultiActionDialog(title, body, inputs, actions, exitButton, 2);
        showDialog(player, sb.build(), dialog);
    }

    @Override
    public void openConfirmRemove(
            Player player,
            PanelViewModel.ConfirmRemoveView view,
            PanelActionDispatcher actionDispatcher) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(view, "view");
        this.dispatcher = Objects.requireNonNull(actionDispatcher, "actionDispatcher");

        DialogSessionStore.SessionBuilder sb = sessions.beginSession(player);
        String title = messages.format(player, "ui.title.confirm-remove");
        List<Object> body = Collections.singletonList(plainBody(messages.format(
                player,
                "ui.dialog.confirm-remove-body",
                view.lineName(),
                Integer.valueOf(view.stationCount()),
                Integer.valueOf(view.platformCount()),
                Integer.valueOf(view.routerCount()))));

        Object yesBtn = customButton(
                messages.format(player, "ui.button.confirm-yes-name"),
                messages.format(player, "ui.button.confirm-yes-lore", view.lineName()),
                BUTTON_WIDTH_GRID,
                sb.bindKeyValue(PanelAction.confirmRemoveLine(
                        view.lineId(), view.returnManageableOnly(), view.returnPage())));
        Object noBtn = customButton(
                messages.format(player, "ui.button.confirm-no-name"),
                messages.format(player, "ui.button.confirm-no-lore"),
                BUTTON_WIDTH_GRID,
                sb.bindKeyValue(PanelAction.openDetail(
                        view.lineId(), view.returnManageableOnly(), view.returnPage())));

        Object dialog = createConfirmationDialog(title, body, yesBtn, noBtn);
        showDialog(player, sb.build(), dialog);
    }

    @Override
    public void openSettings(
            Player player,
            PanelViewModel.SettingsView view,
            PanelActionDispatcher actionDispatcher) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(view, "view");
        this.dispatcher = Objects.requireNonNull(actionDispatcher, "actionDispatcher");

        DialogSessionStore.SessionBuilder sb = sessions.beginSession(player);
        PanelViewModel.SettingsTab tab = view.activeTab();
        String titleKey = settingsTitleKey(tab);
        String title = messages.format(player, titleKey);

        List<String> bodyLines = new ArrayList<String>(2);
        if (tab == PanelViewModel.SettingsTab.FARE) {
            bodyLines.add(messages.format(
                    player,
                    "ui.settings.dialog-fare-status",
                    messages.format(player, view.vaultStatusKey()),
                    messages.format(player, view.activePaymentStatusKey())));
        }
        bodyLines.add(messages.format(player, "ui.settings.dialog-hint"));
        List<Object> body = Collections.singletonList(plainBody(String.join("\n", bodyLines)));

        List<String> tabKeys = MetroPanelController.settingKeysForTab(tab);
        List<Object> inputs = new ArrayList<Object>(tabKeys.size());
        for (String configKey : tabKeys) {
            ConfigService.SettingDef def = ConfigService.findSettingDef(configKey);
            if (def == null) {
                continue;
            }
            String inputKey = MetroPanelController.settingInputKey(configKey);
            String label = messages.format(player, "ui.settings.label." + inputKey);
            String currentVal = ConfigService.formatCurrentValue(view.config(), configKey);
            if (def.type() == ConfigService.ValueType.BOOLEAN) {
                inputs.add(boolInput(inputKey, label, "true".equalsIgnoreCase(currentVal)));
            } else if (def.type() == ConfigService.ValueType.ENUM) {
                List<Object> entries = new ArrayList<Object>(def.allowedValues().size());
                for (String opt : def.allowedValues()) {
                    String optKey = "ui.settings.opt." + inputKey + "_" + opt.replace('-', '_');
                    String optLabel = messages.format(player, optKey);
                    entries.add(singleOptionEntry(opt, optLabel, opt.equalsIgnoreCase(currentVal)));
                }
                inputs.add(singleOptionInput(inputKey, label, entries));
            } else {
                inputs.add(textInput(inputKey, label, currentVal, 48));
            }
        }

        List<Object> actions = new ArrayList<Object>(4);
        actions.add(customButton(
                messages.format(player, "ui.settings.save"),
                messages.format(player, "ui.settings.save-lore"),
                BUTTON_WIDTH_GRID,
                sb.bindKeyValue(PanelAction.applySettingsForm(
                        tab, view.returnManageableOnly(), view.returnPage(), null))));
        actions.add(settingsTabButton(player, sb, view, PanelViewModel.SettingsTab.FARE, "ui.settings.tab-fare"));
        actions.add(settingsTabButton(player, sb, view, PanelViewModel.SettingsTab.CART, "ui.settings.tab-cart"));
        actions.add(settingsTabButton(player, sb, view, PanelViewModel.SettingsTab.PSD, "ui.settings.tab-psd"));

        Object exitButton = customButton(
                messages.format(player, "ui.button.back"),
                null,
                BUTTON_WIDTH_EXIT,
                sb.bindKeyValue(PanelAction.openBrowser(view.returnManageableOnly(), view.returnPage())));

        Object dialog = createMultiActionDialog(title, body, inputs, actions, exitButton, 2);
        showDialog(player, sb.build(), dialog);
    }

    private Object settingsTabButton(
            Player player,
            DialogSessionStore.SessionBuilder sb,
            PanelViewModel.SettingsView view,
            PanelViewModel.SettingsTab targetTab,
            String labelKey) {
        String baseLabel = messages.format(player, labelKey);
        String label = view.activeTab() == targetTab
                ? messages.format(player, "ui.settings.tab-active-format", baseLabel)
                : baseLabel;
        return customButton(
                label,
                null,
                BUTTON_WIDTH_GRID,
                sb.bindKeyValue(PanelAction.openSettings(
                        targetTab, view.returnManageableOnly(), view.returnPage())));
    }

    private static String settingsTitleKey(PanelViewModel.SettingsTab tab) {
        if (tab == PanelViewModel.SettingsTab.CART) {
            return "ui.title.settings-cart";
        }
        if (tab == PanelViewModel.SettingsTab.PSD) {
            return "ui.title.settings-psd";
        }
        return "ui.title.settings-fare";
    }

    @Override
    public void close(Player player) {
        if (player == null) {
            return;
        }
        DialogSessionStore.Session removed = sessions.clear(player.getUniqueId());
        if (removed != null && handles.playerCloseDialog != null) {
            try {
                handles.playerCloseDialog.invoke(player);
            } catch (Throwable ignored) {
                // Ignore disconnect / close failures
            }
        }
    }

    @Override
    public void closeAll() {
        List<DialogSessionStore.Session> all = sessions.drainAll();
        if (handles.playerCloseDialog == null) {
            return;
        }
        for (DialogSessionStore.Session session : all) {
            Player player = session.player();
            if (player != null) {
                try {
                    handles.playerCloseDialog.invoke(player);
                } catch (Throwable ignored) {
                    // Ignore disconnect / close failures on disable
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Event handling & reflective builders
    // -------------------------------------------------------------------------

    private void handleCustomClickEvent(Event event) {
        if (event == null || !handles.customClickEventClass.isInstance(event)) {
            return;
        }
        try {
            Object connection = handles.eventGetCommonConnection.invoke(event);
            if (connection == null || !handles.playerGameConnectionClass.isInstance(connection)) {
                return;
            }
            Player player = (Player) handles.gameConnGetPlayer.invoke(connection);
            if (player == null) {
                return;
            }
            Object key = handles.eventGetIdentifier.invoke(event);
            if (key == null) {
                return;
            }
            String namespace = (String) handles.keyNamespace.invoke(key);
            String value = (String) handles.keyValue.invoke(key);
            PanelAction action = sessions.consumeAction(player.getUniqueId(), namespace, value);
            if (action == null) {
                return;
            }

            Object responseView = handles.eventGetResponseView.invoke(event);
            if (responseView != null && (action.type() == PanelAction.Type.APPLY_DETAIL_FORM
                    || action.type() == PanelAction.Type.ADD_MANAGER_TEXT
                    || action.type() == PanelAction.Type.TRANSFER_CREATOR_TEXT
                    || action.type() == PanelAction.Type.APPLY_SETTINGS_FORM)) {
                action = action.withFormValues(extractFormValues(responseView, action));
            }

            PanelActionDispatcher currentDispatcher = this.dispatcher;
            if (currentDispatcher != null) {
                currentDispatcher.dispatch(player, action);
            }
        } catch (Throwable ignored) {
            // Never crash Paper event bus on unexpected payload shape
        }
    }

    private Map<String, Object> extractFormValues(Object responseView, PanelAction action) throws Throwable {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        PanelAction.Type type = action.type();
        if (type == PanelAction.Type.ADD_MANAGER_TEXT) {
            String mgr = (String) handles.responseGetText.invoke(responseView, MetroPanelController.INPUT_MANAGER);
            if (mgr != null) {
                out.put(MetroPanelController.INPUT_MANAGER, mgr);
            }
            return out;
        }
        if (type == PanelAction.Type.TRANSFER_CREATOR_TEXT) {
            String target = (String) handles.responseGetText.invoke(
                    responseView, MetroPanelController.INPUT_NEW_CREATOR);
            if (target != null) {
                out.put(MetroPanelController.INPUT_NEW_CREATOR, target);
            }
            return out;
        }
        if (type == PanelAction.Type.APPLY_SETTINGS_FORM) {
            for (String configKey : MetroPanelController.settingKeysForTab(action.settingsTab())) {
                ConfigService.SettingDef def = ConfigService.findSettingDef(configKey);
                if (def == null) {
                    continue;
                }
                String inputKey = MetroPanelController.settingInputKey(configKey);
                if (def.type() == ConfigService.ValueType.BOOLEAN) {
                    Boolean boolVal = (Boolean) handles.responseGetBoolean.invoke(responseView, inputKey);
                    if (boolVal != null) {
                        out.put(inputKey, boolVal);
                    } else {
                        String textVal = (String) handles.responseGetText.invoke(responseView, inputKey);
                        if (textVal != null) {
                            out.put(inputKey, textVal);
                        }
                    }
                } else {
                    String textVal = (String) handles.responseGetText.invoke(responseView, inputKey);
                    if (textVal != null) {
                        out.put(inputKey, textVal);
                    }
                }
            }
            return out;
        }
        String mode = (String) handles.responseGetText.invoke(responseView, MetroPanelController.INPUT_MODE);
        if (mode != null) {
            out.put(MetroPanelController.INPUT_MODE, mode);
        }
        Float speed = (Float) handles.responseGetFloat.invoke(responseView, MetroPanelController.INPUT_SPEED);
        if (speed != null) {
            out.put(MetroPanelController.INPUT_SPEED, Double.valueOf(speed.doubleValue()));
        }
        String fare = (String) handles.responseGetText.invoke(responseView, MetroPanelController.INPUT_FARE);
        if (fare != null) {
            out.put(MetroPanelController.INPUT_FARE, fare);
        }
        return out;
    }

    private void showDialog(Player player, DialogSessionStore.Session session, Object dialog) {
        sessions.activate(session);
        try {
            handles.playerShowDialog.invoke(player, dialog);
        } catch (Error error) {
            sessions.clear(player.getUniqueId());
            throw error;
        } catch (Throwable failure) {
            sessions.clear(player.getUniqueId());
            throw new ReflectException("ui.paper.show-dialog", failure);
        }
    }

    private Object createMultiActionDialog(
            String title,
            List<Object> body,
            List<Object> inputs,
            List<Object> actions,
            Object exitButton,
            int columns) {
        try {
            final Object dialogBase = handles.dialogBaseCreate.invoke(
                    toComponent(title),
                    null,
                    Boolean.TRUE,
                    Boolean.FALSE,
                    handles.afterActionClose,
                    body,
                    inputs);
            final Object dialogType = handles.dialogTypeMultiAction.invoke(actions, exitButton, Integer.valueOf(columns));
            return createDialog(dialogBase, dialogType);
        } catch (Error error) {
            throw error;
        } catch (Throwable failure) {
            throw new ReflectException("ui.paper.build-dialog", failure);
        }
    }

    private Object createConfirmationDialog(String title, List<Object> body, Object yesButton, Object noButton) {
        try {
            final Object dialogBase = handles.dialogBaseCreate.invoke(
                    toComponent(title),
                    null,
                    Boolean.TRUE,
                    Boolean.FALSE,
                    handles.afterActionClose,
                    body,
                    Collections.emptyList());
            final Object dialogType = handles.dialogTypeConfirmation.invoke(yesButton, noButton);
            return createDialog(dialogBase, dialogType);
        } catch (Error error) {
            throw error;
        } catch (Throwable failure) {
            throw new ReflectException("ui.paper.build-dialog", failure);
        }
    }

    private Object createDialog(final Object dialogBase, final Object dialogType) throws Throwable {
        Consumer<Object> consumer = new Consumer<Object>() {
            @Override
            public void accept(Object factory) {
                try {
                    Object builder = handles.registryFactoryEmpty.invoke(factory);
                    handles.entryBuilderBase.invoke(builder, dialogBase);
                    handles.entryBuilderType.invoke(builder, dialogType);
                } catch (Error error) {
                    throw error;
                } catch (Throwable failure) {
                    throw new ReflectException("ui.paper.dialog-builder", failure);
                }
            }
        };
        return handles.dialogCreate.invoke(consumer);
    }

    private Object toComponent(String legacyText) {
        String safe = legacyText == null ? "" : legacyText;
        try {
            if (handles.legacySerializerDeserialize != null && handles.legacySerializerInstance != null) {
                return handles.legacySerializerDeserialize.invoke(handles.legacySerializerInstance, safe);
            }
            return handles.componentText.invoke(ChatColor.stripColor(safe));
        } catch (Error error) {
            throw error;
        } catch (Throwable failure) {
            throw new ReflectException("ui.paper.component", failure);
        }
    }

    private Object plainBody(String legacyText) {
        try {
            Object component = toComponent(legacyText);
            if (handles.dialogBodyPlainMessageWithWidth != null) {
                return handles.dialogBodyPlainMessageWithWidth.invoke(component, Integer.valueOf(BODY_WIDTH));
            }
            return handles.dialogBodyPlainMessage.invoke(component);
        } catch (Error error) {
            throw error;
        } catch (Throwable failure) {
            throw new ReflectException("ui.paper.body", failure);
        }
    }

    private Object customButton(String label, String tooltip, int width, String keyValue) {
        try {
            Object key = handles.keyCreate.invoke(DialogSessionStore.NAMESPACE, keyValue);
            Object action = handles.dialogActionCustomClick.invoke(key, null);
            Object tooltipComp = (tooltip == null || tooltip.isEmpty()) ? null : toComponent(tooltip);
            return handles.actionButtonCreate.invoke(toComponent(label), tooltipComp, Integer.valueOf(width), action);
        } catch (Error error) {
            throw error;
        } catch (Throwable failure) {
            throw new ReflectException("ui.paper.button", failure);
        }
    }

    private Object singleOptionEntry(String id, String display, boolean initial) {
        try {
            return handles.singleOptionEntryCreate.invoke(id, toComponent(display), Boolean.valueOf(initial));
        } catch (Error error) {
            throw error;
        } catch (Throwable failure) {
            throw new ReflectException("ui.paper.input-option", failure);
        }
    }

    private Object singleOptionInput(String key, String label, List<Object> entries) {
        try {
            return handles.inputSingleOption.invoke(
                    key, Integer.valueOf(INPUT_WIDTH), entries, toComponent(label), Boolean.TRUE);
        } catch (Error error) {
            throw error;
        } catch (Throwable failure) {
            throw new ReflectException("ui.paper.input-single-option", failure);
        }
    }

    private Object numberRangeInput(String key, String label, float start, float end, float initial, float step) {
        try {
            return handles.inputNumberRange.invoke(
                    key,
                    Integer.valueOf(INPUT_WIDTH),
                    toComponent(label),
                    "options.generic_value",
                    Float.valueOf(start),
                    Float.valueOf(end),
                    Float.valueOf(initial),
                    Float.valueOf(step));
        } catch (Error error) {
            throw error;
        } catch (Throwable failure) {
            throw new ReflectException("ui.paper.input-number-range", failure);
        }
    }

    private Object textInput(String key, String label, String initial, int maxLength) {
        try {
            return handles.inputText.invoke(
                    key,
                    Integer.valueOf(INPUT_WIDTH),
                    toComponent(label),
                    Boolean.TRUE,
                    initial == null ? "" : initial,
                    Integer.valueOf(maxLength),
                    null);
        } catch (Error error) {
            throw error;
        } catch (Throwable failure) {
            throw new ReflectException("ui.paper.input-text", failure);
        }
    }

    private Object boolInput(String key, String label, boolean initial) {
        try {
            return handles.inputBool.invoke(key, toComponent(label), Boolean.valueOf(initial), "true", "false");
        } catch (Error error) {
            throw error;
        } catch (Throwable failure) {
            throw new ReflectException("ui.paper.input-bool", failure);
        }
    }

    /** Public static final listener for Paper ASM fast-path. */
    public static final class QuitListener implements Listener {
        private final DialogSessionStore sessions;

        private QuitListener(DialogSessionStore sessions) {
            this.sessions = sessions;
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onPlayerQuit(PlayerQuitEvent event) {
            Player player = event.getPlayer();
            if (player != null) {
                sessions.clear(player.getUniqueId());
            }
        }
    }

    /** Cached MethodHandle table resolved once when Paper 1.21.7+ Dialog API is detected. */
    private static final class PaperHandles {
        final Class<? extends Event> customClickEventClass;
        final Class<?> playerGameConnectionClass;
        final Object afterActionClose;
        final Object legacySerializerInstance;
        final MethodHandle legacySerializerDeserialize;
        final MethodHandle componentText;
        final MethodHandle keyCreate;
        final MethodHandle keyNamespace;
        final MethodHandle keyValue;
        final MethodHandle dialogCreate;
        final MethodHandle registryFactoryEmpty;
        final MethodHandle entryBuilderBase;
        final MethodHandle entryBuilderType;
        final MethodHandle dialogBaseCreate;
        final MethodHandle dialogBodyPlainMessage;
        final MethodHandle dialogBodyPlainMessageWithWidth;
        final MethodHandle actionButtonCreate;
        final MethodHandle dialogActionCustomClick;
        final MethodHandle dialogTypeMultiAction;
        final MethodHandle dialogTypeConfirmation;
        final MethodHandle singleOptionEntryCreate;
        final MethodHandle inputSingleOption;
        final MethodHandle inputNumberRange;
        final MethodHandle inputText;
        final MethodHandle inputBool;
        final MethodHandle playerShowDialog;
        final MethodHandle playerCloseDialog;
        final MethodHandle eventGetCommonConnection;
        final MethodHandle eventGetIdentifier;
        final MethodHandle eventGetResponseView;
        final MethodHandle gameConnGetPlayer;
        final MethodHandle responseGetText;
        final MethodHandle responseGetFloat;
        final MethodHandle responseGetBoolean;

        private PaperHandles(
                Class<? extends Event> customClickEventClass,
                Class<?> playerGameConnectionClass,
                Object afterActionClose,
                Object legacySerializerInstance,
                MethodHandle legacySerializerDeserialize,
                MethodHandle componentText,
                MethodHandle keyCreate,
                MethodHandle keyNamespace,
                MethodHandle keyValue,
                MethodHandle dialogCreate,
                MethodHandle registryFactoryEmpty,
                MethodHandle entryBuilderBase,
                MethodHandle entryBuilderType,
                MethodHandle dialogBaseCreate,
                MethodHandle dialogBodyPlainMessage,
                MethodHandle dialogBodyPlainMessageWithWidth,
                MethodHandle actionButtonCreate,
                MethodHandle dialogActionCustomClick,
                MethodHandle dialogTypeMultiAction,
                MethodHandle dialogTypeConfirmation,
                MethodHandle singleOptionEntryCreate,
                MethodHandle inputSingleOption,
                MethodHandle inputNumberRange,
                MethodHandle inputText,
                MethodHandle inputBool,
                MethodHandle playerShowDialog,
                MethodHandle playerCloseDialog,
                MethodHandle eventGetCommonConnection,
                MethodHandle eventGetIdentifier,
                MethodHandle eventGetResponseView,
                MethodHandle gameConnGetPlayer,
                MethodHandle responseGetText,
                MethodHandle responseGetFloat,
                MethodHandle responseGetBoolean) {
            this.customClickEventClass = customClickEventClass;
            this.playerGameConnectionClass = playerGameConnectionClass;
            this.afterActionClose = afterActionClose;
            this.legacySerializerInstance = legacySerializerInstance;
            this.legacySerializerDeserialize = legacySerializerDeserialize;
            this.componentText = componentText;
            this.keyCreate = keyCreate;
            this.keyNamespace = keyNamespace;
            this.keyValue = keyValue;
            this.dialogCreate = dialogCreate;
            this.registryFactoryEmpty = registryFactoryEmpty;
            this.entryBuilderBase = entryBuilderBase;
            this.entryBuilderType = entryBuilderType;
            this.dialogBaseCreate = dialogBaseCreate;
            this.dialogBodyPlainMessage = dialogBodyPlainMessage;
            this.dialogBodyPlainMessageWithWidth = dialogBodyPlainMessageWithWidth;
            this.actionButtonCreate = actionButtonCreate;
            this.dialogActionCustomClick = dialogActionCustomClick;
            this.dialogTypeMultiAction = dialogTypeMultiAction;
            this.dialogTypeConfirmation = dialogTypeConfirmation;
            this.singleOptionEntryCreate = singleOptionEntryCreate;
            this.inputSingleOption = inputSingleOption;
            this.inputNumberRange = inputNumberRange;
            this.inputText = inputText;
            this.inputBool = inputBool;
            this.playerShowDialog = playerShowDialog;
            this.playerCloseDialog = playerCloseDialog;
            this.eventGetCommonConnection = eventGetCommonConnection;
            this.eventGetIdentifier = eventGetIdentifier;
            this.eventGetResponseView = eventGetResponseView;
            this.gameConnGetPlayer = gameConnGetPlayer;
            this.responseGetText = responseGetText;
            this.responseGetFloat = responseGetFloat;
            this.responseGetBoolean = responseGetBoolean;
        }

        @SuppressWarnings({"unchecked", "rawtypes"})
        static PaperHandles tryResolve() {
            try {
                Class<?> dialogCls = findRequired(PAPER_DIALOG_CLASS);
                Class<?> eventRaw = findRequired(PAPER_CLICK_EVENT_CLASS);
                if (!Event.class.isAssignableFrom(eventRaw)) {
                    return null;
                }
                Class<? extends Event> eventCls = eventRaw.asSubclass(Event.class);

                Class<?> componentCls = findRequired("net.kyori.adventure.text.Component");
                Class<?> keyCls = findRequired("net.kyori.adventure.key.Key");
                Class<?> binaryTagCls = findRequired("net.kyori.adventure.nbt.api.BinaryTagHolder");
                Class<?> dialogLikeCls = findRequired("net.kyori.adventure.dialog.DialogLike");
                Class<?> factoryCls = findRequired("io.papermc.paper.registry.RegistryBuilderFactory");
                Class<?> entryBuilderCls = findRequired("io.papermc.paper.registry.data.dialog.DialogRegistryEntry$Builder");
                Class<?> dialogBaseCls = findRequired("io.papermc.paper.registry.data.dialog.DialogBase");
                Class<?> afterActionCls = findRequired("io.papermc.paper.registry.data.dialog.DialogBase$DialogAfterAction");
                Class<?> dialogBodyCls = findRequired("io.papermc.paper.registry.data.dialog.body.DialogBody");
                Class<?> actionButtonCls = findRequired("io.papermc.paper.registry.data.dialog.ActionButton");
                Class<?> dialogActionCls = findRequired("io.papermc.paper.registry.data.dialog.action.DialogAction");
                Class<?> dialogTypeCls = findRequired("io.papermc.paper.registry.data.dialog.type.DialogType");
                Class<?> dialogInputCls = findRequired("io.papermc.paper.registry.data.dialog.input.DialogInput");
                Class<?> optionEntryCls = findRequired("io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput$OptionEntry");
                Class<?> multilineCls = findRequired("io.papermc.paper.registry.data.dialog.input.TextDialogInput$MultilineOptions");
                Class<?> gameConnCls = findRequired("io.papermc.paper.connection.PlayerGameConnection");
                Class<?> responseViewCls = findRequired("io.papermc.paper.dialog.DialogResponseView");

                if (!afterActionCls.isEnum()) {
                    return null;
                }
                Object afterActionClose = Enum.valueOf((Class<? extends Enum>) afterActionCls, "CLOSE");

                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                MethodHandle componentText = unreflect(lookup, componentCls, "text", String.class);
                MethodHandle keyCreate = unreflect(lookup, keyCls, "key", String.class, String.class);
                MethodHandle keyNamespace = unreflect(lookup, keyCls, "namespace");
                MethodHandle keyValue = unreflect(lookup, keyCls, "value");
                MethodHandle dialogCreate = unreflect(lookup, dialogCls, "create", Consumer.class);
                MethodHandle registryFactoryEmpty = unreflect(lookup, factoryCls, "empty");
                MethodHandle entryBuilderBase = unreflect(lookup, entryBuilderCls, "base", dialogBaseCls);
                MethodHandle entryBuilderType = unreflect(lookup, entryBuilderCls, "type", dialogTypeCls);
                MethodHandle dialogBaseCreate = unreflect(
                        lookup,
                        dialogBaseCls,
                        "create",
                        componentCls,
                        componentCls,
                        boolean.class,
                        boolean.class,
                        afterActionCls,
                        List.class,
                        List.class);
                MethodHandle dialogBodyPlainWithWidth = tryUnreflect(
                        lookup, dialogBodyCls, "plainMessage", componentCls, int.class);
                MethodHandle dialogBodyPlain = dialogBodyPlainWithWidth != null
                        ? tryUnreflect(lookup, dialogBodyCls, "plainMessage", componentCls)
                        : unreflect(lookup, dialogBodyCls, "plainMessage", componentCls);
                MethodHandle actionButtonCreate = unreflect(
                        lookup, actionButtonCls, "create", componentCls, componentCls, int.class, dialogActionCls);
                MethodHandle customClick = unreflect(lookup, dialogActionCls, "customClick", keyCls, binaryTagCls);
                MethodHandle multiAction = unreflect(
                        lookup, dialogTypeCls, "multiAction", List.class, actionButtonCls, int.class);
                MethodHandle confirmation = unreflect(
                        lookup, dialogTypeCls, "confirmation", actionButtonCls, actionButtonCls);
                MethodHandle optionEntryCreate = unreflect(
                        lookup, optionEntryCls, "create", String.class, componentCls, boolean.class);
                MethodHandle inputSingleOption = unreflect(
                        lookup, dialogInputCls, "singleOption", String.class, int.class, List.class, componentCls, boolean.class);
                MethodHandle inputNumberRange = unreflect(
                        lookup,
                        dialogInputCls,
                        "numberRange",
                        String.class,
                        int.class,
                        componentCls,
                        String.class,
                        float.class,
                        float.class,
                        Float.class,
                        Float.class);
                MethodHandle inputText = unreflect(
                        lookup,
                        dialogInputCls,
                        "text",
                        String.class,
                        int.class,
                        componentCls,
                        boolean.class,
                        String.class,
                        int.class,
                        multilineCls);
                MethodHandle inputBool = unreflect(
                        lookup, dialogInputCls, "bool", String.class, componentCls, boolean.class, String.class, String.class);
                MethodHandle playerShowDialog = unreflect(lookup, Player.class, "showDialog", dialogLikeCls);
                MethodHandle playerCloseDialog = tryUnreflect(lookup, Player.class, "closeDialog");
                MethodHandle eventGetCommonConn = unreflect(lookup, eventCls, "getCommonConnection");
                MethodHandle eventGetId = unreflect(lookup, eventCls, "getIdentifier");
                MethodHandle eventGetView = unreflect(lookup, eventCls, "getDialogResponseView");
                MethodHandle gameConnGetPlayer = unreflect(lookup, gameConnCls, "getPlayer");
                MethodHandle responseGetText = unreflect(lookup, responseViewCls, "getText", String.class);
                MethodHandle responseGetFloat = unreflect(lookup, responseViewCls, "getFloat", String.class);
                MethodHandle responseGetBoolean = unreflect(lookup, responseViewCls, "getBoolean", String.class);

                Object legacySerializer = null;
                MethodHandle legacyDeserialize = null;
                Optional<Class<?>> legacyCls = Reflect.findClass(
                        "net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer");
                if (legacyCls.isPresent()) {
                    MethodHandle factory = tryUnreflect(lookup, legacyCls.get(), "legacySection");
                    MethodHandle deser = tryUnreflect(lookup, legacyCls.get(), "deserialize", String.class);
                    if (factory != null && deser != null) {
                        legacySerializer = factory.invoke();
                        legacyDeserialize = deser;
                    }
                }

                return new PaperHandles(
                        eventCls,
                        gameConnCls,
                        afterActionClose,
                        legacySerializer,
                        legacyDeserialize,
                        componentText,
                        keyCreate,
                        keyNamespace,
                        keyValue,
                        dialogCreate,
                        registryFactoryEmpty,
                        entryBuilderBase,
                        entryBuilderType,
                        dialogBaseCreate,
                        dialogBodyPlain,
                        dialogBodyPlainWithWidth,
                        actionButtonCreate,
                        customClick,
                        multiAction,
                        confirmation,
                        optionEntryCreate,
                        inputSingleOption,
                        inputNumberRange,
                        inputText,
                        inputBool,
                        playerShowDialog,
                        playerCloseDialog,
                        eventGetCommonConn,
                        eventGetId,
                        eventGetView,
                        gameConnGetPlayer,
                        responseGetText,
                        responseGetFloat,
                        responseGetBoolean);
            } catch (Throwable unavailable) {
                return null;
            }
        }

        private static Class<?> findRequired(String name) {
            return Reflect.findClass(name).orElseThrow(IllegalStateException::new);
        }

        private static MethodHandle unreflect(MethodHandles.Lookup lookup, Class<?> owner, String name, Class<?>... params)
                throws IllegalAccessException {
            Method method = Reflect.findMethod(owner, name, params).orElseThrow(IllegalStateException::new);
            return lookup.unreflect(method).asFixedArity();
        }

        private static MethodHandle tryUnreflect(MethodHandles.Lookup lookup, Class<?> owner, String name, Class<?>... params) {
            Optional<Method> method = Reflect.findMethod(owner, name, params);
            if (!method.isPresent()) {
                return null;
            }
            try {
                return lookup.unreflect(method.get()).asFixedArity();
            } catch (IllegalAccessException | LinkageError ignored) {
                return null;
            }
        }
    }
}
