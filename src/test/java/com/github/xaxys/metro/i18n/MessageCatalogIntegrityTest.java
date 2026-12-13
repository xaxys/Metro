package com.github.xaxys.metro.i18n;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

class MessageCatalogIntegrityTest {

    // Matches any '%' token so we can validate every format specifier and reject unnumbered ones.
    private static final Pattern FORMAT_TOKEN = Pattern.compile(
            "%((?:(\\d+)\\$)?([-+# 0,(<]*)?(\\d+)?(\\.\\d+)?([tT]?[a-zA-Z%n]))");

    private static final List<String> REQUIRED_PREFIXES = Arrays.asList(
            "prefix",
            "common.",
            "command.",
            "service.",
            "runtime.",
            "storage.",
            "migration.",
            "integration.",
            "fare.",
            "psd.",
            "ui.",
            "log.");

    private static final List<String> FORBIDDEN_WORLD_NBT_KEYS = Arrays.asList(
            "runtime.cart.name",
            "fare.summary-item");

    @Test
    void shippedCatalogsHaveIdenticalKeysAndTypes() {
        Map<String, Map<String, MessageTemplate>> defaults = loadShippedDefaults();
        Map<String, MessageTemplate> en = defaults.get("en_us");
        Map<String, MessageTemplate> zh = defaults.get("zh_cn");
        assertNotNull(en, "en_us.yml must be loaded");
        assertNotNull(zh, "zh_cn.yml must be loaded");
        assertFalse(en.isEmpty(), "en_us.yml must not be empty");

        Set<String> missingInZh = new TreeSet<String>(en.keySet());
        missingInZh.removeAll(zh.keySet());
        Set<String> extraInZh = new TreeSet<String>(zh.keySet());
        extraInZh.removeAll(en.keySet());

        assertEquals(Collections.emptySet(), missingInZh, "Keys missing in zh_cn.yml");
        assertEquals(Collections.emptySet(), extraInZh, "Extra keys in zh_cn.yml not in en_us.yml");

        for (String key : en.keySet()) {
            assertEquals(en.get(key).isList(), zh.get(key).isList(),
                    "Single vs list mismatch for key: " + key);
        }
    }

    @Test
    void requiredSectionSkeletonsExist() {
        Map<String, Map<String, MessageTemplate>> defaults = loadShippedDefaults();
        Set<String> keys = defaults.get("en_us").keySet();
        for (String prefix : REQUIRED_PREFIXES) {
            boolean found = false;
            for (String key : keys) {
                if (key.equals(prefix) || key.startsWith(prefix)) {
                    found = true;
                    break;
                }
            }
            assertTrue(found, "Missing required section prefix in en_us.yml: " + prefix);
        }
    }

    @Test
    void localeCatalogsExcludePersistedWorldAndNbtKeys() {
        Map<String, Map<String, MessageTemplate>> defaults = loadShippedDefaults();
        for (Map.Entry<String, Map<String, MessageTemplate>> localeEntry : defaults.entrySet()) {
            String locale = localeEntry.getKey();
            Set<String> keys = localeEntry.getValue().keySet();
            for (String key : keys) {
                assertFalse(key.startsWith("sign."),
                        "Persisted world sign key must not exist in " + locale + ".yml: " + key);
            }
            for (String forbidden : FORBIDDEN_WORLD_NBT_KEYS) {
                assertFalse(keys.contains(forbidden),
                        "Persisted world/NBT key must not exist in " + locale + ".yml: " + forbidden);
            }
        }
    }

    @Test
    void placeholdersArePositionalConsistentAndFormattableInBothLocales() {
        Map<String, Map<String, MessageTemplate>> defaults = loadShippedDefaults();
        Map<String, MessageTemplate> en = defaults.get("en_us");
        Map<String, MessageTemplate> zh = defaults.get("zh_cn");

        List<String> loggedWarnings = new ArrayList<String>();
        Logger logger = capturingLogger("metro-integrity-test", loggedWarnings);
        LocaleCatalog catalog = LocaleCatalog.of(defaults);
        MessageService messages = new MessageService(catalog, "en_us", new LocaleResolver(), logger);

        for (String key : new TreeSet<String>(en.keySet())) {
            Map<Integer, Character> enPlaceholders = extractPlaceholders("en_us", key, en.get(key));
            Map<Integer, Character> zhPlaceholders = extractPlaceholders("zh_cn", key, zh.get(key));
            assertEquals(enPlaceholders, zhPlaceholders,
                    "Placeholder mismatch between en_us and zh_cn for key: " + key);

            Object[] sampleArgs = buildSampleArgs(enPlaceholders);
            String renderedEn = messages.format("en_us", key, sampleArgs);
            String renderedZh = messages.format("zh_cn", key, sampleArgs);
            assertNotNull(renderedEn, "Null render in en_us for key: " + key);
            assertNotNull(renderedZh, "Null render in zh_cn for key: " + key);
        }
        assertEquals(Collections.emptyList(), loggedWarnings,
                "Unexpected warnings while formatting all shipped templates");
    }

    private static Map<String, Map<String, MessageTemplate>> loadShippedDefaults() {
        CatalogLoader loader = new CatalogLoader(new File("unused"), MessageCatalogIntegrityTest::openResource);
        List<LocalizedMessage> issues = new ArrayList<LocalizedMessage>();
        Map<String, Map<String, MessageTemplate>> defaults = loader.loadJarDefaults(issues);
        assertEquals(Collections.emptyList(), issues, "Unexpected issues loading shipped message files");
        return defaults;
    }

    private static InputStream openResource(String path) {
        return MessageCatalogIntegrityTest.class.getClassLoader().getResourceAsStream(path);
    }

    private static Map<Integer, Character> extractPlaceholders(String locale, String key, MessageTemplate template) {
        Map<Integer, Character> map = new TreeMap<Integer, Character>();
        for (String line : template.lines()) {
            int pos = 0;
            while (pos < line.length()) {
                int pct = line.indexOf('%', pos);
                if (pct < 0) {
                    break;
                }
                Matcher matcher = FORMAT_TOKEN.matcher(line);
                assertTrue(matcher.find(pct) && matcher.start() == pct,
                        "Unescaped or malformed '%' in " + locale + " key " + key + ": " + line);
                String conversion = matcher.group(6);
                pos = matcher.end();
                if ("%".equals(conversion) || "n".equals(conversion)) {
                    continue;
                }
                String indexGroup = matcher.group(2);
                assertNotNull(indexGroup,
                        "Non-positional placeholder in " + locale + " key " + key + ": " + matcher.group(0));
                int index = Integer.parseInt(indexGroup);
                char type = normalizeConversion(conversion);
                Character existing = map.get(index);
                if (existing != null) {
                    assertEquals(existing.charValue(), type,
                            "Conflicting conversion types for arg " + index + " in " + locale + " key " + key);
                } else {
                    map.put(index, type);
                }
            }
        }
        return map;
    }

    private static char normalizeConversion(String conversion) {
        char c = Character.toLowerCase(conversion.charAt(0));
        if (c == 'd' || c == 'o' || c == 'x') {
            return 'd';
        }
        if (c == 'f' || c == 'e' || c == 'g' || c == 'a') {
            return 'f';
        }
        return c;
    }

    private static Object[] buildSampleArgs(Map<Integer, Character> placeholders) {
        if (placeholders.isEmpty()) {
            return new Object[0];
        }
        int maxIndex = Collections.max(placeholders.keySet());
        Object[] args = new Object[maxIndex];
        for (int i = 1; i <= maxIndex; i++) {
            Character type = placeholders.get(i);
            if (type == null || type.charValue() == 's') {
                args[i - 1] = "sample" + i;
            } else if (type.charValue() == 'd') {
                args[i - 1] = Integer.valueOf(i);
            } else if (type.charValue() == 'f') {
                args[i - 1] = Double.valueOf(i * 0.5);
            } else if (type.charValue() == 'b') {
                args[i - 1] = Boolean.TRUE;
            } else {
                args[i - 1] = "sample" + i;
            }
        }
        return args;
    }

    static Logger capturingLogger(String name, List<String> sink) {
        Logger logger = Logger.getLogger(name);
        logger.setUseParentHandlers(false);
        for (Handler existing : logger.getHandlers()) {
            logger.removeHandler(existing);
        }
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                sink.add(record.getLevel().getName() + ":" + record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return logger;
    }
}
