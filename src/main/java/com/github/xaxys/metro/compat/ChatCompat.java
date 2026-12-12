package com.github.xaxys.metro.compat;

import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.VersionedDispatcher;
import java.util.Objects;
import java.util.Optional;
import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;

/**
 * Version-portable player HUD output (action bar and 5-arg title) across MC 1.13 through 26.x.
 */
public final class ChatCompat {

    private static final String CHAT_MESSAGE_TYPE_CLASS = "net.md_5.bungee.api.ChatMessageType";
    private static final String TEXT_COMPONENT_CLASS = "net.md_5.bungee.api.chat.TextComponent";

    private final SelectionContext selectionContext;
    private final VersionedDispatcher<ActionBarSender> actionBarDispatcher;

    public ChatCompat(SelectionContext selectionContext) {
        this(selectionContext, createActionBarDispatcher());
    }

    ChatCompat(SelectionContext selectionContext, VersionedDispatcher<ActionBarSender> actionBarDispatcher) {
        this.selectionContext = Objects.requireNonNull(selectionContext, "selectionContext");
        this.actionBarDispatcher = Objects.requireNonNull(actionBarDispatcher, "actionBarDispatcher");
        this.actionBarDispatcher.resolve(this.selectionContext);
    }

    /**
     * Builds the dispatcher for action-bar delivery: Spigot's BungeeCord chat API when present,
     * falling back to plain chat if absent or unlinked.
     *
     * @return a new dispatcher
     */
    public static VersionedDispatcher<ActionBarSender> createActionBarDispatcher() {
        return VersionedDispatcher.<ActionBarSender>builder("action-bar")
                .candidate("spigot-actionbar")
                .requireClass(CHAT_MESSAGE_TYPE_CLASS)
                .requireClass(TEXT_COMPONENT_CLASS)
                .factory(SpigotActionBarSender::new)
                .add()
                .fallback("chat-fallback", ChatFallbackSender::new)
                .build();
    }

    /**
     * Sends an action bar message via {@code player.spigot().sendMessage(ChatMessageType.ACTION_BAR, ...)}.
     * Falls back automatically if a {@link LinkageError} occurs.
     *
     * @param player recipient player
     * @param message formatted text
     */
    public void sendActionBar(Player player, String message) {
        if (player == null || message == null) {
            return;
        }
        Optional<ActionBarSender> sender = actionBarDispatcher.resolve(selectionContext);
        if (!sender.isPresent()) {
            return;
        }
        ActionBarSender active = sender.get();
        try {
            active.send(player, message);
        } catch (LinkageError error) {
            Optional<ActionBarSender> fallback = actionBarDispatcher.fallbackOnLinkageError(
                    active, selectionContext, error);
            if (fallback.isPresent()) {
                fallback.get().send(player, message);
            }
        }
    }

    /**
     * Sends a title using the 5-argument {@link Player#sendTitle(String, String, int, int, int)}
     * present on MC 1.13 through 26.x.
     *
     * @param player recipient player
     * @param title title text, null treated as empty
     * @param subtitle subtitle text, null treated as empty
     * @param fadeInTicks fade-in ticks
     * @param stayTicks stay ticks
     * @param fadeOutTicks fade-out ticks
     */
    public void sendTitle(Player player, String title, String subtitle, int fadeInTicks, int stayTicks,
            int fadeOutTicks) {
        if (player == null) {
            return;
        }
        player.sendTitle(title == null ? "" : title, subtitle == null ? "" : subtitle,
                fadeInTicks, stayTicks, fadeOutTicks);
    }

    /**
     * Clears any active title for the player.
     *
     * @param player recipient player
     */
    public void resetTitle(Player player) {
        if (player == null) {
            return;
        }
        player.resetTitle();
    }

    /**
     * Translates {@code &}-prefixed legacy color codes using Bukkit's {@link ChatColor}.
     *
     * @param text raw template text
     * @return translated text, never null
     */
    public static String translateColorCodes(String text) {
        if (text == null) {
            return "";
        }
        return ChatColor.translateAlternateColorCodes('&', text);
    }

    /** @return the underlying action-bar dispatcher for diagnostics */
    public VersionedDispatcher<ActionBarSender> actionBarDispatcher() {
        return actionBarDispatcher;
    }

    /** Strategy for delivering action-bar text. */
    @FunctionalInterface
    public interface ActionBarSender {
        void send(Player player, String message);
    }

    private static final class SpigotActionBarSender implements ActionBarSender {
        @Override
        public void send(Player player, String message) {
            player.spigot().sendMessage(ChatMessageType.ACTION_BAR, TextComponent.fromLegacyText(message));
        }
    }

    private static final class ChatFallbackSender implements ActionBarSender {
        @Override
        public void send(Player player, String message) {
            player.sendMessage(message);
        }
    }
}
