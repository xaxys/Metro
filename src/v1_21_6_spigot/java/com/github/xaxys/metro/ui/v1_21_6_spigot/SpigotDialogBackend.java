package com.github.xaxys.metro.ui.v1_21_6_spigot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.TextComponent;
import net.md_5.bungee.api.dialog.ConfirmationDialog;
import net.md_5.bungee.api.dialog.Dialog;
import net.md_5.bungee.api.dialog.DialogBase;
import net.md_5.bungee.api.dialog.MultiActionDialog;
import net.md_5.bungee.api.dialog.action.ActionButton;
import net.md_5.bungee.api.dialog.action.CustomClickAction;
import net.md_5.bungee.api.dialog.body.DialogBody;
import net.md_5.bungee.api.dialog.body.PlainMessageBody;
import net.md_5.bungee.api.dialog.input.BooleanInput;
import net.md_5.bungee.api.dialog.input.DialogInput;
import net.md_5.bungee.api.dialog.input.InputOption;
import net.md_5.bungee.api.dialog.input.NumberRangeInput;
import net.md_5.bungee.api.dialog.input.SingleOptionInput;
import net.md_5.bungee.api.dialog.input.TextInput;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCustomClickEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import com.github.xaxys.metro.config.ConfigService;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.model.LineMode;
import com.github.xaxys.metro.ui.MetroGuiBackend;
import com.github.xaxys.metro.ui.MetroPanelController;
import com.github.xaxys.metro.ui.PanelAction;
import com.github.xaxys.metro.ui.PanelActionDispatcher;
import com.github.xaxys.metro.ui.PanelViewModel;
import com.github.xaxys.metro.ui.dialog.DialogSessionStore;

/**
 * Isolated {@link MetroGuiBackend} for Spigot 1.21.6+ native Dialogs
 * ({@code net.md_5.bungee.api.dialog.*} + {@link PlayerCustomClickEvent}).
 *
 * <p>Compiled in the {@code v1_21_6_spigot} source set against Spigot 1.21.6 API into Java 8
 * bytecode, packaged into the main JAR, and loaded reflectively only after runtime capability
 * probing.</p>
 */
public final class SpigotDialogBackend implements MetroGuiBackend {

    private static final int DIALOG_BROWSER_PAGE_SIZE = 12;
    private static final int DIALOG_STATIONS_PAGE_SIZE = 10;
    private static final int DIALOG_MANAGERS_PAGE_SIZE = 10;
    public static final int BUTTON_WIDTH_GRID = 160;
    public static final int BUTTON_WIDTH_EXIT = 160;
    public static final int INPUT_WIDTH = 328;
    public static final int BODY_WIDTH = 340;

    private final MessageService messages;
    private final DialogSessionStore sessions;
    private final AtomicBoolean listenersRegistered = new AtomicBoolean(false);
    private volatile SpigotCustomClickListener registeredListener;
    private volatile PanelActionDispatcher dispatcher;

    public SpigotDialogBackend(MessageService messages) {
        this(messages, new DialogSessionStore());
    }

    SpigotDialogBackend(MessageService messages, DialogSessionStore sessions) {
        this.messages = Objects.requireNonNull(messages, "messages");
        this.sessions = Objects.requireNonNull(sessions, "sessions");
    }

    @Override
    public String backendId() {
        return ID_SPIGOT_DIALOG;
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
            SpigotCustomClickListener listener = new SpigotCustomClickListener(this);
            try {
                plugin.getServer().getPluginManager().registerEvents(listener, plugin);
                this.registeredListener = listener;
            } catch (Throwable failure) {
                listenersRegistered.set(false);
                throw failure;
            }
        }
    }

    @Override
    public void unregisterListeners() {
        SpigotCustomClickListener listener = this.registeredListener;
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

        List<DialogBody> body = new ArrayList<DialogBody>(1);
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

        List<ActionButton> actions = new ArrayList<ActionButton>();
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
                    sb.bindNamespacedId(PanelAction.openDetail(line.lineId(), view.manageableOnly(), view.page()))));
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
                    sb.bindNamespacedId(PanelAction.openBrowser(!view.manageableOnly(), 0))));
        }
        if (view.canEditSettings()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.settings-name"),
                    messages.format(player, "ui.button.settings-lore"),
                    BUTTON_WIDTH_GRID,
                    sb.bindNamespacedId(PanelAction.openSettings(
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
                    sb.bindNamespacedId(PanelAction.openBrowser(view.manageableOnly(), view.page() - 1))));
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
                    sb.bindNamespacedId(PanelAction.openBrowser(view.manageableOnly(), view.page() + 1))));
        }
        if (actions.isEmpty()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.refresh-browser"),
                    null,
                    BUTTON_WIDTH_GRID,
                    sb.bindNamespacedId(PanelAction.openBrowser(view.manageableOnly(), view.page()))));
        }

        ActionButton exitButton = customButton(
                messages.format(player, "ui.button.close"),
                null,
                BUTTON_WIDTH_EXIT,
                sb.bindNamespacedId(PanelAction.close()));

        DialogBase base = buildBase(title, body, Collections.<DialogInput>emptyList());
        Dialog dialog = new MultiActionDialog(base, actions, Integer.valueOf(2), exitButton);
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

        List<DialogBody> body = Collections.<DialogBody>singletonList(plainBody(messages.format(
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

        List<DialogInput> inputs = new ArrayList<DialogInput>(3);
        if (view.canMode()) {
            List<InputOption> options = new ArrayList<InputOption>(3);
            for (LineMode m : new LineMode[] {LineMode.NORMAL, LineMode.LOOP, LineMode.ONEWAY}) {
                String label = messages.format(player, "common.mode." + m.key());
                options.add(new InputOption(m.key(), legacy(label), Boolean.valueOf(m == view.mode())));
            }
            inputs.add(new SingleOptionInput(
                    MetroPanelController.INPUT_MODE,
                    Integer.valueOf(INPUT_WIDTH),
                    legacy(messages.format(player, "ui.dialog.input-mode")),
                    Boolean.TRUE,
                    options));
        }
        if (view.canSpeed() && view.maxSpeed() > view.minSpeed() + 0.001) {
            float start = (float) view.minSpeed();
            float end = (float) view.maxSpeed();
            float initial = (float) Math.max(start, Math.min(end, view.speed()));
            inputs.add(new NumberRangeInput(
                    MetroPanelController.INPUT_SPEED,
                    Integer.valueOf(INPUT_WIDTH),
                    legacy(messages.format(player, "ui.dialog.input-speed")),
                    "options.generic_value",
                    start,
                    end,
                    Float.valueOf(0.1f),
                    Float.valueOf(initial)));
        }
        if (view.canFare()) {
            String initialFare = view.fareOverrideText() != null ? view.fareOverrideText() : "";
            inputs.add(new TextInput(
                    MetroPanelController.INPUT_FARE,
                    Integer.valueOf(INPUT_WIDTH),
                    legacy(messages.format(player, "ui.dialog.input-fare")),
                    Boolean.TRUE,
                    initialFare,
                    Integer.valueOf(32)));
        }

        List<ActionButton> actions = new ArrayList<ActionButton>();
        if (!inputs.isEmpty()) {
            actions.add(customButton(
                    messages.format(player, "ui.dialog.apply-settings"),
                    null,
                    BUTTON_WIDTH_GRID,
                    sb.bindNamespacedId(PanelAction.applyDetailForm(
                            view.lineId(), view.returnManageableOnly(), view.returnPage(), null))));
        }
        if (view.canUpdate()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.refresh-signs-name"),
                    messages.format(player, "ui.button.refresh-signs-lore"),
                    BUTTON_WIDTH_GRID,
                    sb.bindNamespacedId(PanelAction.refreshSigns(
                            view.lineId(), view.returnManageableOnly(), view.returnPage()))));
        }
        actions.add(customButton(
                messages.format(player, "ui.button.stations-name", Integer.valueOf(view.stationCount())),
                messages.format(player, "ui.button.stations-lore"),
                BUTTON_WIDTH_GRID,
                sb.bindNamespacedId(PanelAction.openStations(
                        view.lineId(), 0, view.returnManageableOnly(), view.returnPage()))));
        if (view.canTrust()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.managers-name", Integer.valueOf(view.managerCount())),
                    messages.format(player, "ui.button.managers-lore"),
                    BUTTON_WIDTH_GRID,
                    sb.bindNamespacedId(PanelAction.openManagers(
                            view.lineId(), 0, view.returnManageableOnly(), view.returnPage()))));
        }
        if (view.canTransferCreator()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.transfer-creator-name"),
                    messages.format(player, "ui.button.transfer-creator-lore"),
                    BUTTON_WIDTH_GRID,
                    sb.bindNamespacedId(PanelAction.openTransferCreator(
                            view.lineId(), view.returnManageableOnly(), view.returnPage()))));
        }
        if (view.canRemove()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.remove-line-name"),
                    messages.format(player, "ui.button.remove-line-lore"),
                    BUTTON_WIDTH_GRID,
                    sb.bindNamespacedId(PanelAction.requestRemoveLine(
                            view.lineId(), view.returnManageableOnly(), view.returnPage()))));
        }

        ActionButton exitButton = customButton(
                messages.format(player, "ui.button.back"),
                null,
                BUTTON_WIDTH_EXIT,
                sb.bindNamespacedId(PanelAction.openBrowser(view.returnManageableOnly(), view.returnPage())));

        DialogBase base = buildBase(title, body, inputs);
        Dialog dialog = new MultiActionDialog(base, actions, Integer.valueOf(2), exitButton);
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

        List<DialogBody> body = new ArrayList<DialogBody>(1);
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

        List<ActionButton> actions = new ArrayList<ActionButton>();
        if (view.page() > 0) {
            actions.add(customButton(
                    messages.format(player, "ui.button.prev-page"),
                    messages.format(
                            player,
                            "ui.button.page-lore",
                            Integer.valueOf(view.page()),
                            Integer.valueOf(view.totalPages())),
                    BUTTON_WIDTH_GRID,
                    sb.bindNamespacedId(PanelAction.openStations(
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
                    sb.bindNamespacedId(PanelAction.openStations(
                            view.lineId(), view.page() + 1, view.returnManageableOnly(), view.returnPage()))));
        }
        actions.add(customButton(
                messages.format(player, "ui.button.back"),
                null,
                BUTTON_WIDTH_GRID,
                sb.bindNamespacedId(PanelAction.openDetail(
                        view.lineId(), view.returnManageableOnly(), view.returnPage()))));

        ActionButton exitButton = customButton(
                messages.format(player, "ui.button.close"),
                null,
                BUTTON_WIDTH_EXIT,
                sb.bindNamespacedId(PanelAction.close()));

        DialogBase base = buildBase(title, body, Collections.<DialogInput>emptyList());
        Dialog dialog = new MultiActionDialog(base, actions, Integer.valueOf(2), exitButton);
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
        List<DialogBody> body = Collections.<DialogBody>singletonList(plainBody(String.join("\n", headerLines)));

        List<DialogInput> inputs = Collections.<DialogInput>singletonList(new TextInput(
                MetroPanelController.INPUT_MANAGER,
                Integer.valueOf(INPUT_WIDTH),
                legacy(messages.format(player, "ui.dialog.input-manager")),
                Boolean.TRUE,
                "",
                Integer.valueOf(36)));

        List<ActionButton> actions = new ArrayList<ActionButton>();
        actions.add(customButton(
                messages.format(player, "ui.dialog.add-manager"),
                null,
                BUTTON_WIDTH_GRID,
                sb.bindNamespacedId(PanelAction.addManagerText(
                        view.lineId(), view.page(), view.returnManageableOnly(), view.returnPage(), null))));

        for (PanelViewModel.PlayerEntry mgr : view.managers()) {
            actions.add(customButton(
                    messages.format(player, "ui.dialog.remove-manager-button", mgr.displayName()),
                    messages.format(player, "ui.button.manager-item-lore"),
                    BUTTON_WIDTH_GRID,
                    sb.bindNamespacedId(PanelAction.removeManager(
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
                    sb.bindNamespacedId(PanelAction.openManagers(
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
                    sb.bindNamespacedId(PanelAction.openManagers(
                            view.lineId(), view.page() + 1, view.returnManageableOnly(), view.returnPage()))));
        }

        ActionButton exitButton = customButton(
                messages.format(player, "ui.button.back"),
                null,
                BUTTON_WIDTH_EXIT,
                sb.bindNamespacedId(PanelAction.openDetail(
                        view.lineId(), view.returnManageableOnly(), view.returnPage())));

        DialogBase base = buildBase(title, body, inputs);
        Dialog dialog = new MultiActionDialog(base, actions, Integer.valueOf(2), exitButton);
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
        List<DialogBody> body = Collections.<DialogBody>singletonList(plainBody(messages.format(
                player,
                "ui.dialog.transfer-creator-body",
                view.creatorLabel(),
                Integer.valueOf(view.managerCount()))));

        String inputLabelKey = view.canTransferToServerNow()
                ? "ui.dialog.input-new-creator-admin"
                : "ui.dialog.input-new-creator";
        List<DialogInput> inputs = Collections.<DialogInput>singletonList(new TextInput(
                MetroPanelController.INPUT_NEW_CREATOR,
                Integer.valueOf(INPUT_WIDTH),
                legacy(messages.format(player, inputLabelKey)),
                Boolean.TRUE,
                "",
                Integer.valueOf(36)));

        List<ActionButton> actions = new ArrayList<ActionButton>();
        actions.add(customButton(
                messages.format(player, "ui.dialog.transfer-creator-submit"),
                messages.format(player, "ui.button.transfer-creator-lore"),
                BUTTON_WIDTH_GRID,
                sb.bindNamespacedId(PanelAction.transferCreatorText(
                        view.lineId(), view.returnManageableOnly(), view.returnPage(), null))));

        if (view.canTransferToServerNow()) {
            actions.add(customButton(
                    messages.format(player, "ui.dialog.transfer-creator-server"),
                    messages.format(player, "ui.button.transfer-creator-server-lore"),
                    BUTTON_WIDTH_GRID,
                    sb.bindNamespacedId(PanelAction.transferCreatorServer(
                            view.lineId(), view.returnManageableOnly(), view.returnPage()))));
        }

        int quickLimit = Math.min(view.candidates().size(), view.canTransferToServerNow() ? 6 : 7);
        for (int i = 0; i < quickLimit; i++) {
            PanelViewModel.PlayerEntry candidate = view.candidates().get(i);
            actions.add(customButton(
                    messages.format(player, "ui.dialog.transfer-creator-pick", candidate.displayName()),
                    messages.format(player, "ui.button.transfer-creator-pick-lore", candidate.displayName()),
                    BUTTON_WIDTH_GRID,
                    sb.bindNamespacedId(PanelAction.transferCreatorUuid(
                            view.lineId(),
                            candidate.uuid(),
                            candidate.displayName(),
                            view.returnManageableOnly(),
                            view.returnPage()))));
        }

        ActionButton exitButton = customButton(
                messages.format(player, "ui.button.back"),
                null,
                BUTTON_WIDTH_EXIT,
                sb.bindNamespacedId(PanelAction.openDetail(
                        view.lineId(), view.returnManageableOnly(), view.returnPage())));

        DialogBase base = buildBase(title, body, inputs);
        Dialog dialog = new MultiActionDialog(base, actions, Integer.valueOf(2), exitButton);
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
        List<DialogBody> body = Collections.<DialogBody>singletonList(plainBody(messages.format(
                player,
                "ui.dialog.confirm-remove-body",
                view.lineName(),
                Integer.valueOf(view.stationCount()),
                Integer.valueOf(view.platformCount()),
                Integer.valueOf(view.routerCount()))));

        ActionButton yesButton = customButton(
                messages.format(player, "ui.button.confirm-yes-name"),
                messages.format(player, "ui.button.confirm-yes-lore", view.lineName()),
                BUTTON_WIDTH_GRID,
                sb.bindNamespacedId(PanelAction.confirmRemoveLine(
                        view.lineId(), view.returnManageableOnly(), view.returnPage())));
        ActionButton noButton = customButton(
                messages.format(player, "ui.button.confirm-no-name"),
                messages.format(player, "ui.button.confirm-no-lore"),
                BUTTON_WIDTH_GRID,
                sb.bindNamespacedId(PanelAction.openDetail(
                        view.lineId(), view.returnManageableOnly(), view.returnPage())));

        DialogBase base = buildBase(title, body, Collections.<DialogInput>emptyList());
        Dialog dialog = new ConfirmationDialog(base, yesButton, noButton);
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
        String title = messages.format(player, settingsTitleKey(tab));

        List<String> bodyLines = new ArrayList<String>(2);
        if (tab == PanelViewModel.SettingsTab.FARE) {
            bodyLines.add(messages.format(
                    player,
                    "ui.settings.dialog-fare-status",
                    messages.format(player, view.vaultStatusKey()),
                    messages.format(player, view.activePaymentStatusKey())));
        }
        bodyLines.add(messages.format(player, "ui.settings.dialog-hint"));
        List<DialogBody> body = Collections.<DialogBody>singletonList(plainBody(String.join("\n", bodyLines)));

        List<String> tabKeys = MetroPanelController.settingKeysForTab(tab);
        List<DialogInput> inputs = new ArrayList<DialogInput>(tabKeys.size());
        for (String configKey : tabKeys) {
            ConfigService.SettingDef def = ConfigService.findSettingDef(configKey);
            if (def == null) {
                continue;
            }
            String inputKey = MetroPanelController.settingInputKey(configKey);
            String label = messages.format(player, "ui.settings.label." + inputKey);
            String currentVal = ConfigService.formatCurrentValue(view.config(), configKey);
            if (def.type() == ConfigService.ValueType.BOOLEAN) {
                inputs.add(new BooleanInput(
                        inputKey,
                        legacy(label),
                        Boolean.valueOf("true".equalsIgnoreCase(currentVal)),
                        "true",
                        "false"));
            } else if (def.type() == ConfigService.ValueType.ENUM) {
                List<InputOption> options = new ArrayList<InputOption>(def.allowedValues().size());
                for (String opt : def.allowedValues()) {
                    String optKey = "ui.settings.opt." + inputKey + "_" + opt.replace('-', '_');
                    String optLabel = messages.format(player, optKey);
                    options.add(new InputOption(opt, legacy(optLabel), Boolean.valueOf(opt.equalsIgnoreCase(currentVal))));
                }
                inputs.add(new SingleOptionInput(
                        inputKey,
                        Integer.valueOf(INPUT_WIDTH),
                        legacy(label),
                        Boolean.TRUE,
                        options));
            } else {
                inputs.add(new TextInput(
                        inputKey,
                        Integer.valueOf(INPUT_WIDTH),
                        legacy(label),
                        Boolean.TRUE,
                        currentVal,
                        Integer.valueOf(48)));
            }
        }

        List<ActionButton> actions = new ArrayList<ActionButton>(4);
        actions.add(customButton(
                messages.format(player, "ui.settings.save"),
                messages.format(player, "ui.settings.save-lore"),
                BUTTON_WIDTH_GRID,
                sb.bindNamespacedId(PanelAction.applySettingsForm(
                        tab, view.returnManageableOnly(), view.returnPage(), null))));
        actions.add(settingsTabButton(player, sb, view, PanelViewModel.SettingsTab.FARE, "ui.settings.tab-fare"));
        actions.add(settingsTabButton(player, sb, view, PanelViewModel.SettingsTab.CART, "ui.settings.tab-cart"));
        actions.add(settingsTabButton(player, sb, view, PanelViewModel.SettingsTab.PSD, "ui.settings.tab-psd"));

        ActionButton exitButton = customButton(
                messages.format(player, "ui.button.back"),
                null,
                BUTTON_WIDTH_EXIT,
                sb.bindNamespacedId(PanelAction.openBrowser(view.returnManageableOnly(), view.returnPage())));

        DialogBase base = buildBase(title, body, inputs);
        Dialog dialog = new MultiActionDialog(base, actions, Integer.valueOf(2), exitButton);
        showDialog(player, sb.build(), dialog);
    }

    private ActionButton settingsTabButton(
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
                sb.bindNamespacedId(PanelAction.openSettings(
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
        if (removed != null) {
            try {
                player.clearDialog();
            } catch (Throwable ignored) {
                // Ignore disconnect / clear errors
            }
        }
    }

    @Override
    public void closeAll() {
        List<DialogSessionStore.Session> all = sessions.drainAll();
        for (DialogSessionStore.Session session : all) {
            Player player = session.player();
            if (player != null) {
                try {
                    player.clearDialog();
                } catch (Throwable ignored) {
                    // Ignore disconnect / clear errors during disable
                }
            }
        }
    }

    private void showDialog(Player player, DialogSessionStore.Session session, Dialog dialog) {
        sessions.activate(session);
        try {
            player.showDialog(dialog);
        } catch (Throwable failure) {
            sessions.clear(player.getUniqueId());
            throw failure;
        }
    }

    private void handleCustomClick(PlayerCustomClickEvent event) {
        if (event == null) {
            return;
        }
        Player player = event.getPlayer();
        NamespacedKey id = event.getId();
        if (player == null || id == null) {
            return;
        }
        PanelAction action = sessions.consumeAction(player.getUniqueId(), id.getNamespace(), id.getKey());
        if (action == null) {
            return;
        }
        JsonElement data = event.getData();
        if (data != null && data.isJsonObject()
                && (action.type() == PanelAction.Type.APPLY_DETAIL_FORM
                        || action.type() == PanelAction.Type.ADD_MANAGER_TEXT
                        || action.type() == PanelAction.Type.TRANSFER_CREATOR_TEXT
                        || action.type() == PanelAction.Type.APPLY_SETTINGS_FORM)) {
            action = action.withFormValues(extractJsonFormValues(data.getAsJsonObject()));
        }
        PanelActionDispatcher currentDispatcher = this.dispatcher;
        if (currentDispatcher != null) {
            currentDispatcher.dispatch(player, action);
        }
    }

    private void handleQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (player != null) {
            sessions.clear(player.getUniqueId());
        }
    }

    private static Map<String, Object> extractJsonFormValues(JsonObject obj) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
            JsonElement val = entry.getValue();
            if (val == null || val.isJsonNull() || !val.isJsonPrimitive()) {
                continue;
            }
            JsonPrimitive prim = val.getAsJsonPrimitive();
            if (prim.isBoolean()) {
                out.put(entry.getKey(), Boolean.valueOf(prim.getAsBoolean()));
            } else if (prim.isNumber()) {
                out.put(entry.getKey(), Double.valueOf(prim.getAsDouble()));
            } else if (prim.isString()) {
                out.put(entry.getKey(), prim.getAsString());
            }
        }
        return out;
    }

    private static DialogBase buildBase(String title, List<DialogBody> body, List<DialogInput> inputs) {
        return new DialogBase(
                legacy(title),
                null,
                inputs == null || inputs.isEmpty() ? null : inputs,
                body == null || body.isEmpty() ? null : body,
                Boolean.TRUE,
                Boolean.FALSE,
                DialogBase.AfterAction.CLOSE);
    }

    private static DialogBody plainBody(String text) {
        return new PlainMessageBody(legacy(text), Integer.valueOf(BODY_WIDTH));
    }

    private static ActionButton customButton(String label, String tooltip, int width, String namespacedId) {
        return new ActionButton(
                legacy(label),
                tooltip == null || tooltip.isEmpty() ? null : legacy(tooltip),
                Integer.valueOf(width),
                new CustomClickAction(namespacedId));
    }

    private static BaseComponent legacy(String text) {
        return TextComponent.fromLegacy(text == null ? "" : text);
    }

    /**
     * Public static final listener class for Paper ASM fast-path event dispatch.
     */
    public static final class SpigotCustomClickListener implements Listener {

        private final SpigotDialogBackend backend;

        SpigotCustomClickListener(SpigotDialogBackend backend) {
            this.backend = backend;
        }

        @EventHandler(priority = EventPriority.NORMAL)
        public void onCustomClick(PlayerCustomClickEvent event) {
            backend.handleCustomClick(event);
        }

        @EventHandler(priority = EventPriority.MONITOR)
        public void onPlayerQuit(PlayerQuitEvent event) {
            backend.handleQuit(event);
        }
    }
}
