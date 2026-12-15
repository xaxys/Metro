package com.github.xaxys.metro.ui;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.Objects;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import com.github.xaxys.metro.compat.reflect.Reflect;
import com.github.xaxys.metro.compat.reflect.ReflectException;
import com.github.xaxys.metro.compat.reflect.VersionRange;
import com.github.xaxys.metro.compat.reflect.VersionedDispatcher;
import com.github.xaxys.metro.config.GuiConfig;
import com.github.xaxys.metro.i18n.MessageService;
import com.github.xaxys.metro.ui.chest.ChestGuiBackend;
import com.github.xaxys.metro.ui.dialog.PaperDialogBackend;

/**
 * Rendering SPI for the {@code /metro} interactive management panel across MC 1.11.2 through 26.x.
 *
 * <p>Three implementations are supported via {@link VersionedDispatcher}:
 * <ul>
 *   <li>{@code paper-dialog}: Pure reflection / cached {@code MethodHandle} backend driving
 *       Paper 1.21.7+ native Dialogs ({@code io.papermc.paper.dialog.Dialog}).</li>
 *   <li>{@code spigot-dialog}: Isolated {@code v1_21_6_spigot} source-set backend driving
 *       Spigot 1.21.6+ native Dialogs ({@code net.md_5.bungee.api.dialog.Dialog}).</li>
 *   <li>{@code chest-gui}: Universal Chest GUI backend ({@link ChestGuiBackend}) running on every
 *       Bukkit / Spigot / Paper / Folia / Bedrock server from MC 1.11.2 through 26.x.</li>
 * </ul>
 */
public interface MetroGuiBackend {

    String DISPATCHER_NAME = "gui-backend";
    String ID_PAPER_DIALOG = "paper-dialog";
    String ID_SPIGOT_DIALOG = "spigot-dialog";
    String ID_CHEST_GUI = "chest-gui";

    String PAPER_DIALOG_CLASS = "io.papermc.paper.dialog.Dialog";
    String PAPER_CLICK_EVENT_CLASS = "io.papermc.paper.event.player.PlayerCustomClickEvent";
    String SPIGOT_DIALOG_CLASS = "net.md_5.bungee.api.dialog.Dialog";
    String SPIGOT_CLICK_EVENT_CLASS = "org.bukkit.event.player.PlayerCustomClickEvent";
    String SPIGOT_BACKEND_CLASS = "com.github.xaxys.metro.ui.v1_21_6_spigot.SpigotDialogBackend";

    String backendId();

    boolean isDialogBased();

    default int browserPageSize() {
        return 45;
    }

    default int stationsPageSize() {
        return 45;
    }

    default int managersPageSize() {
        return 18;
    }

    /**
     * Registers any Bukkit event listeners required by this backend (idempotent; safe when
     * {@code plugin == null} in headless unit tests).
     */
    void registerListeners(Plugin plugin, PanelActionDispatcher dispatcher);

    /**
     * Unregisters any Bukkit event listeners previously registered by this backend (idempotent).
     */
    default void unregisterListeners() {
    }

    void openLineBrowser(Player player, PanelViewModel.LineBrowserView view, PanelActionDispatcher dispatcher);

    void openLineDetail(Player player, PanelViewModel.LineDetailView view, PanelActionDispatcher dispatcher);

    void openStations(Player player, PanelViewModel.StationsView view, PanelActionDispatcher dispatcher);

    void openManagers(Player player, PanelViewModel.ManagersView view, PanelActionDispatcher dispatcher);

    void openTransferCreator(Player player, PanelViewModel.TransferCreatorView view, PanelActionDispatcher dispatcher);

    void openConfirmRemove(Player player, PanelViewModel.ConfirmRemoveView view, PanelActionDispatcher dispatcher);

    void openSettings(Player player, PanelViewModel.SettingsView view, PanelActionDispatcher dispatcher);

    void close(Player player);

    void closeAll();

    /**
     * Probes whether Spigot 1.21.6+ {@code Player#showDialog(net.md_5.bungee.api.dialog.Dialog)}
     * and {@code org.bukkit.event.player.PlayerCustomClickEvent} are present at runtime.
     */
    static boolean hasSpigotDialogApi() {
        Class<?> dialogClass = Reflect.findClass(SPIGOT_DIALOG_CLASS).orElse(null);
        if (dialogClass == null || !Reflect.hasClass(SPIGOT_CLICK_EVENT_CLASS)) {
            return false;
        }
        return Reflect.findMethod(Player.class, "showDialog", dialogClass).isPresent();
    }

    /**
     * Instantiates {@code SpigotDialogBackend} reflectively so zero {@code net.md_5.bungee.api.dialog}
     * bytecode references leak into non-isolated classes.
     */
    static MetroGuiBackend instantiateSpigotDialog(MessageService messages) {
        Objects.requireNonNull(messages, "messages");
        ClassLoader loader = MetroGuiBackend.class.getClassLoader();
        if (loader == null) {
            loader = Reflect.class.getClassLoader();
        }
        Class<?> cls;
        try {
            cls = Class.forName(SPIGOT_BACKEND_CLASS, true, loader);
        } catch (ClassNotFoundException missing) {
            throw new ReflectException("compat.reflect.class-missing", missing);
        }
        if (!MetroGuiBackend.class.isAssignableFrom(cls)) {
            throw new ReflectException("compat.reflect.class-type", null);
        }
        try {
            Constructor<?> ctor = cls.getConstructor(MessageService.class);
            return MetroGuiBackend.class.cast(ctor.newInstance(messages));
        } catch (NoSuchMethodException | InstantiationException | IllegalAccessException failure) {
            throw new ReflectException("compat.reflect.instantiate", failure);
        } catch (InvocationTargetException thrown) {
            Throwable cause = thrown.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw new ReflectException("compat.reflect.target", cause);
        }
    }

    /**
     * Builds the {@link VersionedDispatcher} for the requested {@link GuiConfig.Mode}, always
     * retaining {@code chestFallback} as the universal fallback backend.
     */
    static VersionedDispatcher<MetroGuiBackend> createDispatcher(
            GuiConfig.Mode mode,
            ChestGuiBackend chestFallback,
            MessageService messages) {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(chestFallback, "chestFallback");
        Objects.requireNonNull(messages, "messages");

        VersionedDispatcher.Builder<MetroGuiBackend> builder = VersionedDispatcher.builder(DISPATCHER_NAME);
        if (mode == GuiConfig.Mode.AUTO || mode == GuiConfig.Mode.DIALOG) {
            VersionedDispatcher.CandidateBuilder<MetroGuiBackend> paper = builder.candidate(ID_PAPER_DIALOG);
            if (mode == GuiConfig.Mode.AUTO) {
                paper.serverVersion(VersionRange.atLeast(1, 21, 7));
            }
            paper.requireClass(PAPER_DIALOG_CLASS)
                    .requireClass(PAPER_CLICK_EVENT_CLASS)
                    .probe(PaperDialogBackend::isSupported)
                    .factory(() -> PaperDialogBackend.tryCreate(messages))
                    .add();

            VersionedDispatcher.CandidateBuilder<MetroGuiBackend> spigot = builder.candidate(ID_SPIGOT_DIALOG);
            if (mode == GuiConfig.Mode.AUTO) {
                spigot.serverVersion(VersionRange.atLeast(1, 21, 6));
            }
            spigot.requireClass(SPIGOT_DIALOG_CLASS)
                    .requireClass(SPIGOT_CLICK_EVENT_CLASS)
                    .probe(MetroGuiBackend::hasSpigotDialogApi)
                    .factory(() -> instantiateSpigotDialog(messages))
                    .add();
        }
        return builder.fallback(ID_CHEST_GUI, () -> chestFallback).build();
    }
}
