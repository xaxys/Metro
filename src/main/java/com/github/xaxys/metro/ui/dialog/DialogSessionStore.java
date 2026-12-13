package com.github.xaxys.metro.ui.dialog;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.bukkit.entity.Player;

import com.github.xaxys.metro.ui.PanelAction;

/**
 * Cryptographically-nonced per-player dialog session store shared by Spigot and Paper native
 * dialog backends.
 *
 * <p>Every dialog screen rendered for a player receives a fresh 64-bit random hex nonce from
 * {@link SecureRandom}. Action keys take the strictly Minecraft-valid resource-location form
 * {@code metro:ui/<nonce>/<token>}. Opening a new screen rotates the player's nonce, immediately
 * invalidating all stale dialog buttons; incoming custom-click packets are verified in constant
 * time ({@link MessageDigest#isEqual}) against the player's active nonce before resolving the
 * bound {@link PanelAction}.</p>
 */
public final class DialogSessionStore {

    public static final String NAMESPACE = "metro";
    public static final String KEY_PREFIX = "ui/";
    private static final int NONCE_BYTES = 8; // 16 lowercase hex chars (64-bit entropy)
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private final SecureRandom random;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<UUID, Session>();

    public DialogSessionStore() {
        this(new SecureRandom());
    }

    public DialogSessionStore(SecureRandom random) {
        this.random = Objects.requireNonNull(random, "random");
    }

    /** Starts building a new dialog session for {@code player} with a fresh random nonce. */
    public SessionBuilder beginSession(Player player) {
        Objects.requireNonNull(player, "player");
        return new SessionBuilder(player, generateNonce());
    }

    /** Commits the built session as {@code player}'s sole active dialog session. */
    public void activate(Session session) {
        Objects.requireNonNull(session, "session");
        sessions.put(session.playerId, session);
    }

    /**
     * Validates an incoming custom-click identifier ({@code namespace}, {@code key}) against
     * {@code playerId}'s currently active session nonce without consuming the session.
     */
    public PanelAction resolveAction(UUID playerId, String namespace, String key) {
        SessionMatch match = matchSession(playerId, namespace, key);
        return match == null ? null : match.action;
    }

    /**
     * Atomically validates and consumes an incoming custom-click identifier
     * ({@code namespace}, {@code key}) against {@code playerId}'s currently active session nonce.
     *
     * <p>The active session is atomically removed via {@link Map#remove(Object, Object)} only
     * after both the nonce (compared in constant time via {@link MessageDigest#isEqual}) and action
     * token match. This guarantees one-shot delivery so duplicate or replayed custom-click packets
     * (including clicks whose handler returns early without opening a new dialog) are always
     * rejected, while forged packets cannot invalidate a player's active session.</p>
     *
     * @return the bound {@link PanelAction}, or {@code null} if unknown, forged, stale, or already consumed
     */
    public PanelAction consumeAction(UUID playerId, String namespace, String key) {
        SessionMatch match = matchSession(playerId, namespace, key);
        if (match == null) {
            return null;
        }
        return sessions.remove(playerId, match.session) ? match.action : null;
    }

    private SessionMatch matchSession(UUID playerId, String namespace, String key) {
        if (playerId == null || !NAMESPACE.equals(namespace) || key == null || !key.startsWith(KEY_PREFIX)) {
            return null;
        }
        int slash = key.indexOf('/', KEY_PREFIX.length());
        if (slash <= KEY_PREFIX.length() || slash + 1 >= key.length()) {
            return null;
        }
        String presentedNonce = key.substring(KEY_PREFIX.length(), slash);
        String token = key.substring(slash + 1);
        Session session = sessions.get(playerId);
        if (session == null) {
            return null;
        }
        if (!constantTimeEquals(session.nonce, presentedNonce)) {
            return null;
        }
        PanelAction action = session.actions.get(token);
        return action == null ? null : new SessionMatch(session, action);
    }

    private static final class SessionMatch {
        final Session session;
        final PanelAction action;

        SessionMatch(Session session, PanelAction action) {
            this.session = session;
            this.action = action;
        }
    }

    /** Clears {@code playerId}'s active session (on close or quit). */
    public Session clear(UUID playerId) {
        return playerId == null ? null : sessions.remove(playerId);
    }

    /** Drains and returns all active sessions (on plugin disable / reload). */
    public List<Session> drainAll() {
        List<Session> snapshot = new ArrayList<Session>(sessions.values());
        sessions.clear();
        return snapshot;
    }

    public boolean hasSession(UUID playerId) {
        return playerId != null && sessions.containsKey(playerId);
    }

    /** Exposes the active nonce for unit tests verifying nonce rotation and rejection. */
    public String activeNonce(UUID playerId) {
        Session session = playerId == null ? null : sessions.get(playerId);
        return session == null ? null : session.nonce;
    }

    private String generateNonce() {
        byte[] bytes = new byte[NONCE_BYTES];
        random.nextBytes(bytes);
        char[] out = new char[NONCE_BYTES * 2];
        for (int i = 0; i < NONCE_BYTES; i++) {
            int b = bytes[i] & 0xFF;
            out[i * 2] = HEX[b >>> 4];
            out[i * 2 + 1] = HEX[b & 0x0F];
        }
        return new String(out);
    }

    private static boolean constantTimeEquals(String expected, String actual) {
        if (expected == null || actual == null) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }

    /** Immutable active dialog session for one player. */
    public static final class Session {
        private final UUID playerId;
        private final Player player;
        private final String nonce;
        private final Map<String, PanelAction> actions;

        private Session(UUID playerId, Player player, String nonce, Map<String, PanelAction> actions) {
            this.playerId = playerId;
            this.player = player;
            this.nonce = nonce;
            this.actions = Collections.unmodifiableMap(new LinkedHashMap<String, PanelAction>(actions));
        }

        public UUID playerId() {
            return playerId;
        }

        public Player player() {
            return player;
        }

        public String nonce() {
            return nonce;
        }
    }

    /** Per-screen builder that binds semantic actions to nonced resource-location keys. */
    public static final class SessionBuilder {
        private final Player player;
        private final String nonce;
        private final Map<String, PanelAction> actions = new LinkedHashMap<String, PanelAction>();
        private int counter;

        private SessionBuilder(Player player, String nonce) {
            this.player = player;
            this.nonce = nonce;
        }

        public String nonce() {
            return nonce;
        }

        /**
         * Registers {@code action} and returns the key path portion ({@code ui/<nonce>/b<n>}).
         */
        public String bindKeyValue(PanelAction action) {
            Objects.requireNonNull(action, "action");
            String token = "b" + (counter++);
            actions.put(token, action);
            return String.format(Locale.ROOT, "%1$s%2$s/%3$s", KEY_PREFIX, nonce, token);
        }

        /**
         * Registers {@code action} and returns the full namespaced ID ({@code metro:ui/<nonce>/b<n>}).
         */
        public String bindNamespacedId(PanelAction action) {
            return String.format(Locale.ROOT, "%1$s:%2$s", NAMESPACE, bindKeyValue(action));
        }

        public Session build() {
            return new Session(player.getUniqueId(), player, nonce, actions);
        }
    }
}
