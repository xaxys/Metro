package com.github.xaxys.metro.i18n;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Immutable set of loaded locales (lower-case {@code xx_yy} codes) and their message templates.
 * Thread-safe: may be read from any thread; a reload builds a new instance.
 */
public final class LocaleCatalog {

    /** The built-in last-resort locale. */
    public static final String FALLBACK_LOCALE = "en_us";
    private static final int MAX_CHAIN_CACHE_ENTRIES = 256;

    private final Map<String, Map<String, MessageTemplate>> locales;
    private final Map<String, Map<String, MessageTemplate>> jarDefaults;
    private final List<String> sortedLocales;
    private final Set<String> loadedLanguages;
    private final Map<String, List<String>> chainCache = new ConcurrentHashMap<String, List<String>>();

    private LocaleCatalog(
            Map<String, Map<String, MessageTemplate>> locales,
            Map<String, Map<String, MessageTemplate>> jarDefaults) {
        this.locales = locales;
        this.jarDefaults = jarDefaults;
        this.sortedLocales = Collections.unmodifiableList(new ArrayList<String>(new TreeSet<String>(locales.keySet())));
        Set<String> langs = new HashSet<String>();
        for (String code : sortedLocales) {
            langs.add(LocaleResolver.language(code));
        }
        this.loadedLanguages = Collections.unmodifiableSet(langs);
    }

    /**
     * Creates a catalog from locale code to (key to template). Codes are normalized; entries with
     * an invalid code are ignored.
     */
    public static LocaleCatalog of(Map<String, Map<String, MessageTemplate>> source) {
        return of(source, Collections.<String, Map<String, MessageTemplate>>emptyMap());
    }

    /**
     * Creates a catalog with optional built-in jar defaults used as a safe fallback if an
     * admin-customized or older-version template on disk fails to format.
     */
    public static LocaleCatalog of(
            Map<String, Map<String, MessageTemplate>> source,
            Map<String, Map<String, MessageTemplate>> jarDefaults) {
        return new LocaleCatalog(copyNormalized(source), copyNormalized(jarDefaults));
    }

    private static Map<String, Map<String, MessageTemplate>> copyNormalized(
            Map<String, Map<String, MessageTemplate>> source) {
        if (source == null || source.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, Map<String, MessageTemplate>> copy = new LinkedHashMap<String, Map<String, MessageTemplate>>();
        for (Map.Entry<String, Map<String, MessageTemplate>> entry : source.entrySet()) {
            String code = LocaleResolver.normalize(entry.getKey());
            if (code == null) {
                continue;
            }
            Map<String, MessageTemplate> templates = new LinkedHashMap<String, MessageTemplate>(entry.getValue());
            copy.put(code, Collections.unmodifiableMap(templates));
        }
        return Collections.unmodifiableMap(copy);
    }

    /** Loaded locale codes in sorted order. */
    public Set<String> locales() {
        return Collections.unmodifiableSet(new LinkedHashSet<String>(sortedLocales));
    }

    public boolean hasLocale(String code) {
        String normalized = LocaleResolver.normalize(code);
        return normalized != null && locales.containsKey(normalized);
    }

    /** All keys of one locale (empty when the locale is not loaded). */
    public Set<String> keys(String code) {
        String normalized = LocaleResolver.normalize(code);
        if (normalized == null) {
            return Collections.emptySet();
        }
        Map<String, MessageTemplate> templates = locales.get(normalized);
        if (templates == null) {
            return Collections.emptySet();
        }
        return templates.keySet();
    }

    /** Template of exactly this locale, or null. No fallback. */
    public MessageTemplate get(String code, String key) {
        String normalized = LocaleResolver.normalize(code);
        if (normalized == null) {
            return null;
        }
        Map<String, MessageTemplate> templates = locales.get(normalized);
        if (templates == null) {
            return null;
        }
        return templates.get(key);
    }

    /** Built-in jar default template of exactly this locale, or null when unavailable. */
    public MessageTemplate jarDefault(String code, String key) {
        String normalized = LocaleResolver.normalize(code);
        if (normalized == null) {
            return null;
        }
        Map<String, MessageTemplate> templates = jarDefaults.get(normalized);
        if (templates == null) {
            return null;
        }
        return templates.get(key);
    }

    /** True when any loaded locale defines the key. */
    public boolean containsKey(String key) {
        for (Map<String, MessageTemplate> templates : locales.values()) {
            if (templates.containsKey(key)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Ordered, de-duplicated list of loaded locales to try for a requested locale:
     * {@code xx_yy -> xx -> same-language variant -> default -> default language -> en_us}.
     * Only loaded locales appear in the result.
     */
    public List<String> chain(String requested, String defaultLocale) {
        String req = effectiveLocaleKey(LocaleResolver.normalize(requested));
        String def = effectiveLocaleKey(LocaleResolver.normalize(defaultLocale));
        String cacheKey = (req == null ? "" : req) + "|" + (def == null ? "" : def);
        List<String> cached = chainCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        LinkedHashSet<String> order = new LinkedHashSet<String>();
        addLanguageCandidates(order, req, def);
        addLanguageCandidates(order, def, null);
        addIfLoaded(order, FALLBACK_LOCALE);
        List<String> result = Collections.unmodifiableList(new ArrayList<String>(order));
        if (chainCache.size() < MAX_CHAIN_CACHE_ENTRIES) {
            chainCache.put(cacheKey, result);
        }
        return result;
    }

    /** Package-private for tests verifying cache bounds. */
    int chainCacheSize() {
        return chainCache.size();
    }

    /**
     * Collapses unknown client locale codes to either their matching loaded language or null so
     * arbitrary client-supplied locale strings cannot grow {@link #chainCache} without bound.
     */
    private String effectiveLocaleKey(String normalized) {
        if (normalized == null) {
            return null;
        }
        if (locales.containsKey(normalized)) {
            return normalized;
        }
        String language = LocaleResolver.language(normalized);
        if (loadedLanguages.contains(language)) {
            return language;
        }
        return null;
    }

    private void addLanguageCandidates(Set<String> order, String code, String preferredVariant) {
        if (code == null) {
            return;
        }
        addIfLoaded(order, code);
        String language = LocaleResolver.language(code);
        addIfLoaded(order, language);
        if (preferredVariant != null && language.equals(LocaleResolver.language(preferredVariant))) {
            addIfLoaded(order, preferredVariant);
        }
        addIfLoaded(order, language + "_" + language);
        if ("en".equals(language)) {
            addIfLoaded(order, "en_us");
        } else if ("zh".equals(language)) {
            addIfLoaded(order, "zh_cn");
        }
        for (String loaded : sortedLocales) {
            if (language.equals(LocaleResolver.language(loaded))) {
                order.add(loaded);
                break;
            }
        }
    }

    private void addIfLoaded(Set<String> order, String code) {
        if (locales.containsKey(code)) {
            order.add(code);
        }
    }

    /** Converts a normalized code to a {@link Locale} for {@link String#format(Locale, String, Object...)}. */
    public static Locale toJavaLocale(String code) {
        String normalized = LocaleResolver.normalize(code);
        if (normalized == null) {
            return Locale.ROOT;
        }
        int sep = normalized.indexOf('_');
        if (sep < 0) {
            return new Locale(normalized);
        }
        return new Locale(normalized.substring(0, sep), normalized.substring(sep + 1).toUpperCase(Locale.ROOT));
    }

    /** Converts a Java {@link Locale} into a normalized {@code xx_yy} or {@code xx} code. */
    public static String fromJavaLocale(Locale locale) {
        if (locale == null) {
            return null;
        }
        String language = locale.getLanguage();
        if (language == null || language.isEmpty()) {
            return null;
        }
        String country = locale.getCountry();
        if (country == null || country.isEmpty()) {
            return LocaleResolver.normalize(language);
        }
        return LocaleResolver.normalize(language + "_" + country);
    }
}
