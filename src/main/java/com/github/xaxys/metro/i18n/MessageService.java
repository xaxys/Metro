package com.github.xaxys.metro.i18n;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IllegalFormatException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;

/**
 * Renders player-facing prompt/notification messages and console logs from
 * {@code messages/<locale>.yml}. In-world sign text and entity/item NBT stay fixed in English via
 * {@link WorldFormats} and are intentionally not served by this class.
 *
 * <p>Rendering: the template is looked up along the locale fallback chain
 * ({@link LocaleCatalog#chain}), {@code &} colour codes are translated, then
 * {@link String#format(Locale, String, Object...)} is applied with positional arguments
 * ({@code %1$s}, {@code %2$d}). Arguments are inserted verbatim, so player-supplied names never
 * gain colours. A template that fails to format falls back to the {@code en_us} template and the
 * problem is logged once; a key missing everywhere renders as the key itself. Nothing here throws.</p>
 *
 * <p>Prefix convention: templates never contain the chat prefix. {@link #send} prepends the
 * {@code prefix} entry of the receiver's locale (to the first line only for list entries);
 * {@link #sendRaw} and {@link #sendLines} send without prefix (headers, tables, help pages). An
 * entry whose rendered text is empty is not sent at all, so admins can silence a message with
 * {@code ''}.</p>
 *
 * <p>Thread-safe: state is swapped atomically by {@link #update}; {@code format}/{@code lines}
 * may be called from asynchronous threads. {@code send} must be called on the main thread.</p>
 */
public final class MessageService {

    /** Key of the chat prefix entry. */
    public static final String PREFIX_KEY = "prefix";
    static final String BAD_TEMPLATE_KEY = "log.i18n.bad-template";
    static final String MISSING_KEY_KEY = "log.i18n.missing-key";

    private static final Object[] NO_ARGS = new Object[0];

    private final LocaleResolver resolver;
    private final Logger logger;
    private final Set<String> reported = ConcurrentHashMap.newKeySet();
    private volatile State state;

    public MessageService(LocaleCatalog catalog, String defaultLocale, LocaleResolver resolver, Logger logger) {
        this.resolver = Objects.requireNonNull(resolver, "resolver");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.state = new State(catalog, defaultLocale);
    }

    /** Replaces catalog and default locale (reload). Clears the log-once memory. */
    public void update(LocaleCatalog catalog, String defaultLocale) {
        this.state = new State(catalog, defaultLocale);
        reported.clear();
    }

    public LocaleCatalog catalog() {
        return state.catalog;
    }

    /** Configured default locale (normalized), used for console logs and player fallback. */
    public String defaultLocale() {
        return state.defaultLocale;
    }

    public LocaleResolver resolver() {
        return resolver;
    }

    /** True when the configured default locale has a loaded message file. */
    public boolean isDefaultLocaleLoaded() {
        State current = state;
        return current.catalog.hasLocale(current.defaultLocale);
    }

    /** Requested locale of a sender: its client locale, else the default locale. */
    public String localeOf(CommandSender sender) {
        return localeOf(state, sender);
    }

    /** True when the key exists in any loaded locale. */
    public boolean has(String key) {
        return state.catalog.containsKey(key);
    }

    // ---- formatting ---------------------------------------------------------------------------

    /** Renders a message for the sender's locale (no prefix; list entries joined by newlines). */
    public String format(CommandSender sender, String key, Object... args) {
        State current = state;
        return join(render(current, localeOf(current, sender), key, args));
    }

    public String format(CommandSender sender, LocalizedMessage message) {
        return format(sender, message.key(), message.args());
    }

    /** Renders a message for a locale code such as {@code zh_cn} (no prefix). */
    public String format(String locale, String key, Object... args) {
        return join(render(state, locale, key, args));
    }

    /** Renders a message for a Java locale (no prefix). */
    public String format(Locale locale, String key, Object... args) {
        return format(LocaleCatalog.fromJavaLocale(locale), key, args);
    }

    /** Renders in the default locale (console logs and default-locale fallback). */
    public String formatDefault(String key, Object... args) {
        State current = state;
        return join(render(current, current.defaultLocale, key, args));
    }

    public String formatDefault(LocalizedMessage message) {
        return formatDefault(message.key(), message.args());
    }

    /**
     * Renders a message for the sender's locale with the chat prefix prepended. Returns {@code ""}
     * unchanged when the entry is silenced ({@code ""}).
     */
    public String formatPrefixed(CommandSender sender, String key, Object... args) {
        State current = state;
        String locale = localeOf(current, sender);
        String body = join(render(current, locale, key, args));
        if (body.isEmpty()) {
            return "";
        }
        String prefix = prefixForLocale(current, locale);
        if (prefix.isEmpty()) {
            return body;
        }
        return String.format(Locale.ROOT, "%1$s%2$s", prefix, body);
    }

    /** Renders an entry as lines (list entries per element; single entries split on newlines). */
    public List<String> lines(CommandSender sender, String key, Object... args) {
        State current = state;
        return lines(current, localeOf(current, sender), key, args);
    }

    public List<String> lines(Locale locale, String key, Object... args) {
        return lines(state, LocaleCatalog.fromJavaLocale(locale), key, args);
    }

    public List<String> lines(String locale, String key, Object... args) {
        return lines(state, locale, key, args);
    }

    /** Renders an entry as lines in the default locale. */
    public List<String> linesDefault(String key, Object... args) {
        State current = state;
        return lines(current, current.defaultLocale, key, args);
    }

    /** Chat prefix of the sender's locale (colour-translated, empty when absent). */
    public String prefix(CommandSender sender) {
        State current = state;
        return prefixForLocale(current, localeOf(current, sender));
    }

    // ---- sending ------------------------------------------------------------------------------

    /** Sends a prefixed message. */
    public void send(CommandSender sender, String key, Object... args) {
        deliver(sender, key, args, true);
    }

    public void send(CommandSender sender, LocalizedMessage message) {
        deliver(sender, message.key(), message.args(), true);
    }

    /** Sends without prefix. */
    public void sendRaw(CommandSender sender, String key, Object... args) {
        deliver(sender, key, args, false);
    }

    public void sendRaw(CommandSender sender, LocalizedMessage message) {
        deliver(sender, message.key(), message.args(), false);
    }

    /** Sends every line of an entry without prefix (help pages, info tables). */
    public void sendLines(CommandSender sender, String key, Object... args) {
        deliver(sender, key, args, false);
    }

    private void deliver(CommandSender sender, String key, Object[] args, boolean withPrefix) {
        Objects.requireNonNull(sender, "sender");
        State current = state;
        String locale = localeOf(current, sender);
        List<String> renderedLines = lines(current, locale, key, args);
        if (renderedLines.isEmpty() || (renderedLines.size() == 1 && renderedLines.get(0).isEmpty())) {
            return;
        }
        String prefix = withPrefix ? prefixForLocale(current, locale) : "";
        boolean first = true;
        for (String line : renderedLines) {
            if (first && withPrefix && !prefix.isEmpty()) {
                sender.sendMessage(String.format(Locale.ROOT, "%1$s%2$s", prefix, line));
            } else {
                sender.sendMessage(line);
            }
            first = false;
        }
    }

    // ---- logging ------------------------------------------------------------------------------

    /** Logs a message in the default locale with colour codes stripped. */
    public void log(Level level, String key, Object... args) {
        log(level, null, key, args);
    }

    public void log(Level level, LocalizedMessage message) {
        log(level, null, message.key(), message.args());
    }

    /** Logs a message in the default locale with a stack trace. */
    public void log(Level level, Throwable error, String key, Object... args) {
        if (!logger.isLoggable(level)) {
            return;
        }
        String text = ChatColor.stripColor(formatDefault(key, args));
        if (error == null) {
            logger.log(level, text);
        } else {
            logger.log(level, text, error);
        }
    }

    public void log(Level level, Throwable error, LocalizedMessage message) {
        log(level, error, message.key(), message.args());
    }

    // ---- core ---------------------------------------------------------------------------------

    private String localeOf(State current, CommandSender sender) {
        String client = sender == null ? null : resolver.localeOf(sender);
        return client != null ? client : current.defaultLocale;
    }

    private List<String> lines(State current, String locale, String key, Object[] args) {
        List<String> out = new ArrayList<String>();
        for (String line : render(current, locale, key, args)) {
            Collections.addAll(out, line.split("\n", -1));
        }
        return out;
    }

    private String prefixForLocale(State current, String locale) {
        for (String candidate : current.catalog.chain(locale, current.defaultLocale)) {
            MessageTemplate template = current.catalog.get(candidate, PREFIX_KEY);
            if (template != null) {
                return join(renderTemplate(current, candidate, PREFIX_KEY, template, NO_ARGS));
            }
        }
        return "";
    }

    private List<String> render(State current, String requestedLocale, String key, Object[] rawArgs) {
        Objects.requireNonNull(key, "key");
        Object[] args = rawArgs == null ? NO_ARGS : rawArgs;
        List<String> chain = current.catalog.chain(requestedLocale, current.defaultLocale);
        for (String locale : chain) {
            MessageTemplate template = current.catalog.get(locale, key);
            if (template != null) {
                return renderTemplate(current, locale, key, template, args);
            }
        }
        reportOnce(current, "missing|" + key, MISSING_KEY_KEY, key);
        return Collections.singletonList(key);
    }

    private List<String> renderTemplate(State current, String locale, String key, MessageTemplate template, Object[] args) {
        try {
            return formatAllLines(locale, template, args);
        } catch (IllegalFormatException ex) {
            reportOnce(current, "bad|" + locale + "|" + key, BAD_TEMPLATE_KEY,
                    key, locale, ex.getClass().getSimpleName());
        }
        MessageTemplate sameLocaleJar = current.catalog.jarDefault(locale, key);
        if (sameLocaleJar != null && sameLocaleJar != template) {
            try {
                return formatAllLines(locale, sameLocaleJar, args);
            } catch (IllegalFormatException ignored) {
                // Continue to fallback locale below.
            }
        }
        if (!LocaleCatalog.FALLBACK_LOCALE.equals(locale)) {
            MessageTemplate fallback = current.catalog.get(LocaleCatalog.FALLBACK_LOCALE, key);
            if (fallback != null) {
                try {
                    return formatAllLines(LocaleCatalog.FALLBACK_LOCALE, fallback, args);
                } catch (IllegalFormatException ex) {
                    reportOnce(current, "bad|" + LocaleCatalog.FALLBACK_LOCALE + "|" + key, BAD_TEMPLATE_KEY,
                            key, LocaleCatalog.FALLBACK_LOCALE, ex.getClass().getSimpleName());
                }
            }
            MessageTemplate fallbackJar = current.catalog.jarDefault(LocaleCatalog.FALLBACK_LOCALE, key);
            if (fallbackJar != null && fallbackJar != fallback) {
                try {
                    return formatAllLines(LocaleCatalog.FALLBACK_LOCALE, fallbackJar, args);
                } catch (IllegalFormatException ignored) {
                    // Fall through to raw template.
                }
            }
        }
        List<String> rawFallback = new ArrayList<String>(template.lines().size());
        for (String line : template.lines()) {
            rawFallback.add(colorize(line));
        }
        return rawFallback;
    }

    private static List<String> formatAllLines(String locale, MessageTemplate template, Object[] args) {
        Locale javaLocale = LocaleCatalog.toJavaLocale(locale);
        List<String> source = template.lines();
        List<String> out = new ArrayList<String>(source.size());
        for (String raw : source) {
            out.add(String.format(javaLocale, colorize(raw), args));
        }
        return out;
    }

    /**
     * Logs a problem about the catalog itself, once per reload. The report is rendered with a
     * guard: if its own template is broken the bare key is logged instead (no recursion).
     */
    private void reportOnce(State current, String memoryKey, String messageKey, Object... args) {
        if (!reported.add(memoryKey)) {
            return;
        }
        String text = null;
        for (String locale : current.catalog.chain(current.defaultLocale, current.defaultLocale)) {
            MessageTemplate template = current.catalog.get(locale, messageKey);
            if (template == null) {
                continue;
            }
            try {
                text = String.format(LocaleCatalog.toJavaLocale(locale), template.text(), args);
                break;
            } catch (IllegalFormatException ignored) {
                text = null;
            }
        }
        if (text == null) {
            text = String.format(Locale.ROOT, "%1$s %2$s", messageKey, Arrays.toString(args));
        }
        logger.warning(ChatColor.stripColor(colorize(text)));
    }

    private static String colorize(String text) {
        return ChatColor.translateAlternateColorCodes('&', text);
    }

    private static String join(List<String> lines) {
        if (lines.size() == 1) {
            return lines.get(0);
        }
        return String.join("\n", lines);
    }

    private static final class State {
        private final LocaleCatalog catalog;
        private final String defaultLocale;

        private State(LocaleCatalog catalog, String defaultLocale) {
            this.catalog = Objects.requireNonNull(catalog, "catalog");
            String normalized = LocaleResolver.normalize(defaultLocale);
            this.defaultLocale = normalized == null ? LocaleCatalog.FALLBACK_LOCALE : normalized;
        }
    }
}
