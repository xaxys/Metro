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
    private static final int BUTTON_WIDTH_WIDE = 200;
    private static final int BUTTON_WIDTH_STD = 150;
    private static final int INPUT_WIDTH = 220;
    private static final int BODY_WIDTH = 300;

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

        List<DialogBody> body = new ArrayList<DialogBody>();
        String subKey = view.manageableOnly()
                ? "ui.dialog.browser-subtitle-manageable"
                : "ui.dialog.browser-subtitle-all";
        body.add(plainBody(messages.format(player, subKey, Integer.valueOf(view.totalLines()))));
        if (view.lines().isEmpty()) {
            String emptyKey = view.manageableOnly()
                    ? "ui.dialog.browser-empty-manageable"
                    : "ui.dialog.browser-empty-all";
            body.add(plainBody(messages.format(player, emptyKey)));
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
                            line.typeLabel(),
                            Integer.valueOf(line.stationCount()),
                            Integer.valueOf(line.platformCount()),
                            Integer.valueOf(line.routerCount())));
            actions.add(customButton(
                    label,
                    tooltip,
                    BUTTON_WIDTH_WIDE,
                    sb.bindNamespacedId(PanelAction.openDetail(line.lineId(), view.manageableOnly(), view.page()))));
        }

        if (view.canToggleFilter()) {
            String filterKey = view.manageableOnly()
                    ? "ui.button.filter-to-all"
                    : "ui.button.filter-to-manageable";
            actions.add(customButton(
                    messages.format(player, filterKey),
                    null,
                    BUTTON_WIDTH_STD,
                    sb.bindNamespacedId(PanelAction.openBrowser(!view.manageableOnly(), 0))));
        }
        if (view.page() > 0) {
            actions.add(customButton(
                    messages.format(player, "ui.button.prev-page"),
                    null,
                    BUTTON_WIDTH_STD,
                    sb.bindNamespacedId(PanelAction.openBrowser(view.manageableOnly(), view.page() - 1))));
        }
        if (view.page() + 1 < view.totalPages()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.next-page"),
                    null,
                    BUTTON_WIDTH_STD,
                    sb.bindNamespacedId(PanelAction.openBrowser(view.manageableOnly(), view.page() + 1))));
        }
        if (actions.isEmpty()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.refresh-browser"),
                    null,
                    BUTTON_WIDTH_STD,
                    sb.bindNamespacedId(PanelAction.openBrowser(view.manageableOnly(), view.page()))));
        }

        ActionButton exitButton = customButton(
                messages.format(player, "ui.button.close"),
                null,
                BUTTON_WIDTH_STD,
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

        List<DialogBody> body = new ArrayList<DialogBody>(3);
        body.add(plainBody(messages.format(
                player,
                "ui.dialog.detail-body-header",
                view.name(),
                view.roleTag(),
                view.modeLabel(),
                Double.valueOf(view.speed()))));
        body.add(plainBody(messages.format(
                player,
                "ui.dialog.detail-body-fare",
                view.effectiveFareText(),
                view.fareSourceLabel(),
                view.typeLabel(),
                view.creatorLabel())));
        body.add(plainBody(messages.format(
                player,
                "ui.dialog.detail-body-counts",
                Integer.valueOf(view.stationCount()),
                Integer.valueOf(view.platformCount()),
                Integer.valueOf(view.routerCount()),
                Integer.valueOf(view.managerCount()))));

        List<DialogInput> inputs = new ArrayList<DialogInput>(4);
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
        if (view.canTogglePublicNow()) {
            inputs.add(new BooleanInput(
                    MetroPanelController.INPUT_PUBLIC,
                    legacy(messages.format(player, "ui.dialog.input-public")),
                    Boolean.valueOf(view.publicLine()),
                    "true",
                    "false"));
        }

        List<ActionButton> actions = new ArrayList<ActionButton>();
        if (!inputs.isEmpty()) {
            actions.add(customButton(
                    messages.format(player, "ui.dialog.apply-settings"),
                    null,
                    BUTTON_WIDTH_STD,
                    sb.bindNamespacedId(PanelAction.applyDetailForm(
                            view.lineId(), view.returnManageableOnly(), view.returnPage(), null))));
        }
        if (view.canUpdate()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.refresh-signs-name"),
                    messages.format(player, "ui.button.refresh-signs-lore"),
                    BUTTON_WIDTH_STD,
                    sb.bindNamespacedId(PanelAction.refreshSigns(
                            view.lineId(), view.returnManageableOnly(), view.returnPage()))));
        }
        actions.add(customButton(
                messages.format(player, "ui.button.stations-name", Integer.valueOf(view.stationCount())),
                messages.format(player, "ui.button.stations-lore"),
                BUTTON_WIDTH_STD,
                sb.bindNamespacedId(PanelAction.openStations(
                        view.lineId(), 0, view.returnManageableOnly(), view.returnPage()))));
        if (view.canTrust()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.managers-name", Integer.valueOf(view.managerCount())),
                    messages.format(player, "ui.button.managers-lore"),
                    BUTTON_WIDTH_STD,
                    sb.bindNamespacedId(PanelAction.openManagers(
                            view.lineId(), 0, view.returnManageableOnly(), view.returnPage()))));
        }
        if (view.canRemove()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.remove-line-name"),
                    messages.format(player, "ui.button.remove-line-lore"),
                    BUTTON_WIDTH_STD,
                    sb.bindNamespacedId(PanelAction.requestRemoveLine(
                            view.lineId(), view.returnManageableOnly(), view.returnPage()))));
        }

        ActionButton exitButton = customButton(
                messages.format(player, "ui.button.back"),
                null,
                BUTTON_WIDTH_STD,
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

        List<DialogBody> body = new ArrayList<DialogBody>();
        if (view.stations().isEmpty()) {
            body.add(plainBody(messages.format(player, "ui.dialog.stations-empty")));
        } else {
            for (PanelViewModel.StationEntry station : view.stations()) {
                List<String> platformSummaries = new ArrayList<String>(station.platforms().size());
                for (PanelViewModel.PlatformEntry p : station.platforms()) {
                    platformSummaries.add(messages.format(
                            player,
                            "ui.button.station-platform-inline",
                            Integer.valueOf(p.tagNumber()),
                            p.boundLabel(),
                            p.directionShort(),
                            p.destinationLabel()));
                }
                String joined = String.join(", ", platformSummaries);
                body.add(plainBody(messages.format(
                        player,
                        "ui.dialog.stations-entry",
                        Integer.valueOf(station.index()),
                        station.name(),
                        joined)));
            }
        }

        List<ActionButton> actions = new ArrayList<ActionButton>();
        if (view.page() > 0) {
            actions.add(customButton(
                    messages.format(player, "ui.button.prev-page"),
                    null,
                    BUTTON_WIDTH_STD,
                    sb.bindNamespacedId(PanelAction.openStations(
                            view.lineId(), view.page() - 1, view.returnManageableOnly(), view.returnPage()))));
        }
        if (view.page() + 1 < view.totalPages()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.next-page"),
                    null,
                    BUTTON_WIDTH_STD,
                    sb.bindNamespacedId(PanelAction.openStations(
                            view.lineId(), view.page() + 1, view.returnManageableOnly(), view.returnPage()))));
        }
        actions.add(customButton(
                messages.format(player, "ui.button.back"),
                null,
                BUTTON_WIDTH_STD,
                sb.bindNamespacedId(PanelAction.openDetail(
                        view.lineId(), view.returnManageableOnly(), view.returnPage()))));

        ActionButton exitButton = customButton(
                messages.format(player, "ui.button.close"),
                null,
                BUTTON_WIDTH_STD,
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

        List<DialogBody> body = new ArrayList<DialogBody>();
        body.add(plainBody(messages.format(
                player, "ui.dialog.managers-header", Integer.valueOf(view.totalManagers()))));
        if (view.managers().isEmpty()) {
            body.add(plainBody(messages.format(player, "ui.dialog.managers-empty")));
        }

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
                BUTTON_WIDTH_STD,
                sb.bindNamespacedId(PanelAction.addManagerText(
                        view.lineId(), view.page(), view.returnManageableOnly(), view.returnPage(), null))));

        for (PanelViewModel.PlayerEntry mgr : view.managers()) {
            actions.add(customButton(
                    messages.format(player, "ui.dialog.remove-manager-button", mgr.displayName()),
                    messages.format(player, "ui.button.manager-item-lore"),
                    BUTTON_WIDTH_STD,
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
                    null,
                    BUTTON_WIDTH_STD,
                    sb.bindNamespacedId(PanelAction.openManagers(
                            view.lineId(), view.page() - 1, view.returnManageableOnly(), view.returnPage()))));
        }
        if (view.page() + 1 < view.totalPages()) {
            actions.add(customButton(
                    messages.format(player, "ui.button.next-page"),
                    null,
                    BUTTON_WIDTH_STD,
                    sb.bindNamespacedId(PanelAction.openManagers(
                            view.lineId(), view.page() + 1, view.returnManageableOnly(), view.returnPage()))));
        }

        ActionButton exitButton = customButton(
                messages.format(player, "ui.button.back"),
                null,
                BUTTON_WIDTH_STD,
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
                BUTTON_WIDTH_STD,
                sb.bindNamespacedId(PanelAction.confirmRemoveLine(
                        view.lineId(), view.returnManageableOnly(), view.returnPage())));
        ActionButton noButton = customButton(
                messages.format(player, "ui.button.confirm-no-name"),
                messages.format(player, "ui.button.confirm-no-lore"),
                BUTTON_WIDTH_STD,
                sb.bindNamespacedId(PanelAction.openDetail(
                        view.lineId(), view.returnManageableOnly(), view.returnPage())));

        DialogBase base = buildBase(title, body, Collections.<DialogInput>emptyList());
        Dialog dialog = new ConfirmationDialog(base, yesButton, noButton);
        showDialog(player, sb.build(), dialog);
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
                        || action.type() == PanelAction.Type.ADD_MANAGER_TEXT)) {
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
