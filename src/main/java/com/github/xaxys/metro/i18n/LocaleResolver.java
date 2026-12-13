package com.github.xaxys.metro.i18n;

import com.github.xaxys.metro.compat.LocaleCompat;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Determines the client locale of a command sender across MC 1.11.2 through 26.x.
 *
 * <p>Players use {@link LocaleCompat#getLocale(Player)} (normalized to lower-case {@code xx_yy});
 * on MC 1.12+, updates reported by the isolated {@code PlayerLocaleChangeListener} are cached via
 * {@link #remember(UUID, String)} because the client usually sends its settings after the join
 * event. Non-players (console, command blocks) have no client locale. The cache is concurrent so
 * asynchronous readers (PlaceholderAPI) may call {@link #localeOf}.</p>
 */
public final class LocaleResolver implements Listener {

    private static final Pattern VALID = Pattern.compile("[a-z]{2,3}(_[a-z0-9]{2,8})?");

    private final LocaleCompat localeCompat;
    private final Map<UUID, String> cache = new ConcurrentHashMap<UUID, String>();
    private volatile boolean useClientLocale = true;

    public LocaleResolver() {
        this(LocaleCompat.createDefault());
    }

    public LocaleResolver(LocaleCompat localeCompat) {
        this.localeCompat = Objects.requireNonNull(localeCompat, "localeCompat");
    }

    /**
     * Normalizes a locale string ({@code "zh_CN"}, {@code "en-US"}, {@code " de "}) to lower-case
     * {@code xx_yy}. Returns null for null, empty or malformed input.
     */
    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String code = raw.trim().replace('-', '_').toLowerCase(Locale.ROOT);
        if (!VALID.matcher(code).matches()) {
            return null;
        }
        return code;
    }

    /** Language part of a normalized code ({@code zh_cn -> zh}). */
    public static String language(String normalized) {
        int sep = normalized.indexOf('_');
        return sep < 0 ? normalized : normalized.substring(0, sep);
    }

    public void setUseClientLocale(boolean useClientLocale) {
        this.useClientLocale = useClientLocale;
    }

    public boolean isUseClientLocale() {
        return useClientLocale;
    }

    /**
     * Client locale of the sender, or null when it has none, client locales are disabled, or the
     * reported value is malformed. Callers fall back to the configured default locale.
     */
    public String localeOf(CommandSender sender) {
        if (!useClientLocale || !(sender instanceof Player)) {
            return null;
        }
        Player player = (Player) sender;
        String cached = cache.get(player.getUniqueId());
        if (cached != null) {
            return cached;
        }
        return normalize(localeCompat.getLocale(player));
    }

    /** Records a locale reported for a player (null or malformed clears the entry). */
    public void remember(UUID playerId, String rawLocale) {
        if (playerId == null) {
            return;
        }
        String code = normalize(rawLocale);
        if (code == null) {
            cache.remove(playerId);
        } else {
            cache.put(playerId, code);
        }
    }

    public void forget(UUID playerId) {
        if (playerId == null) {
            return;
        }
        cache.remove(playerId);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        if (event != null && event.getPlayer() != null) {
            forget(event.getPlayer().getUniqueId());
        }
    }
}
