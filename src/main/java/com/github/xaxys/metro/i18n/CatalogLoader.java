package com.github.xaxys.metro.i18n;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Loads the message catalog.
 *
 * <ol>
 *   <li>Every shipped locale file is copied from the jar to {@code plugins/Metro/messages/} if it
 *   is absent there (existing admin files are never overwritten).</li>
 *   <li>Every {@code *.yml} in that folder is read as UTF-8; the file name is the locale code.</li>
 *   <li>Keys missing in a file are merged in memory from the jar file of the same locale.</li>
 *   <li>A shipped locale whose file is missing or unreadable uses the jar copy.</li>
 * </ol>
 * Problems are reported as {@link LocalizedMessage}s for the caller to log.
 */
public final class CatalogLoader {

    /** Locales shipped inside the jar under {@code messages/}. */
    public static final List<String> SHIPPED_LOCALES = Collections.unmodifiableList(Arrays.asList("en_us", "zh_cn"));

    private static final String RESOURCE_DIR = "messages/";
    private static final String EXTENSION = ".yml";
    private static final char UTF8_BOM = '\uFEFF';

    private final File directory;
    private final Function<String, InputStream> resources;

    /**
     * @param directory the {@code plugins/Metro/messages} folder
     * @param resources opens a jar resource by path (for example {@code plugin::getResource});
     *                  returns null when absent
     */
    public CatalogLoader(File directory, Function<String, InputStream> resources) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.resources = Objects.requireNonNull(resources, "resources");
    }

    public LocaleCatalog load(List<LocalizedMessage> issues) {
        Objects.requireNonNull(issues, "issues");
        Map<String, Map<String, MessageTemplate>> jarDefaults = loadJarDefaults(issues);
        copyMissingFiles(issues);
        Map<String, Map<String, MessageTemplate>> result = new LinkedHashMap<String, Map<String, MessageTemplate>>();
        for (File file : listLocaleFiles()) {
            String code = localeOf(file);
            if (code == null) {
                issues.add(LocalizedMessage.of("log.i18n.bad-file-name", file.getName()));
                continue;
            }
            Map<String, MessageTemplate> templates;
            try {
                templates = parse(readUtf8(file));
            } catch (IOException | InvalidConfigurationException ex) {
                issues.add(LocalizedMessage.of("log.i18n.file-invalid", file.getName(), describe(ex)));
                continue;
            }
            Map<String, MessageTemplate> defaults = jarDefaults.get(code);
            if (defaults != null) {
                int merged = mergeMissing(templates, defaults);
                if (merged > 0) {
                    issues.add(LocalizedMessage.of("log.i18n.merged-defaults", file.getName(), merged));
                }
            }
            result.put(code, templates);
        }
        for (Map.Entry<String, Map<String, MessageTemplate>> entry : jarDefaults.entrySet()) {
            if (!result.containsKey(entry.getKey())) {
                result.put(entry.getKey(), new LinkedHashMap<String, MessageTemplate>(entry.getValue()));
            }
        }
        return LocaleCatalog.of(result, jarDefaults);
    }

    /** Loads only the jar copies (used by tests and as a last resort). */
    public Map<String, Map<String, MessageTemplate>> loadJarDefaults(List<LocalizedMessage> issues) {
        Map<String, Map<String, MessageTemplate>> defaults = new LinkedHashMap<String, Map<String, MessageTemplate>>();
        for (String code : SHIPPED_LOCALES) {
            String path = RESOURCE_DIR + code + EXTENSION;
            try (InputStream in = resources.apply(path)) {
                if (in == null) {
                    issues.add(LocalizedMessage.of("log.i18n.resource-missing", path));
                    continue;
                }
                defaults.put(code, parse(new String(readAll(in), StandardCharsets.UTF_8)));
            } catch (IOException | InvalidConfigurationException ex) {
                issues.add(LocalizedMessage.of("log.i18n.file-invalid", path, describe(ex)));
            }
        }
        return defaults;
    }

    /** Parses YAML text into flattened {@code a.b.c} keys; lists become list templates. */
    public static Map<String, MessageTemplate> parse(String yamlText) throws InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(stripBom(yamlText));
        Map<String, MessageTemplate> templates = new LinkedHashMap<String, MessageTemplate>();
        for (String key : yaml.getKeys(true)) {
            Object value = yaml.get(key);
            if (value == null || value instanceof ConfigurationSection) {
                continue;
            }
            if (value instanceof List) {
                List<String> lines = new ArrayList<String>();
                for (Object element : (List<?>) value) {
                    lines.add(String.valueOf(element));
                }
                templates.put(key, MessageTemplate.list(lines));
            } else {
                templates.put(key, MessageTemplate.single(String.valueOf(value)));
            }
        }
        return templates;
    }

    private static String stripBom(String text) {
        if (text != null && !text.isEmpty() && text.charAt(0) == UTF8_BOM) {
            return text.substring(1);
        }
        return text;
    }

    private static int mergeMissing(Map<String, MessageTemplate> target, Map<String, MessageTemplate> defaults) {
        int merged = 0;
        for (Map.Entry<String, MessageTemplate> entry : defaults.entrySet()) {
            if (!target.containsKey(entry.getKey())) {
                target.put(entry.getKey(), entry.getValue());
                merged++;
            }
        }
        return merged;
    }

    private void copyMissingFiles(List<LocalizedMessage> issues) {
        if (!directory.isDirectory() && !directory.mkdirs()) {
            issues.add(LocalizedMessage.of("log.i18n.copy-failed", directory.getPath(), "mkdirs"));
            return;
        }
        for (String code : SHIPPED_LOCALES) {
            File target = new File(directory, code + EXTENSION);
            if (target.exists()) {
                continue;
            }
            String path = RESOURCE_DIR + code + EXTENSION;
            try (InputStream in = resources.apply(path)) {
                if (in == null) {
                    continue;
                }
                Files.copy(in, target.toPath());
            } catch (IOException ex) {
                issues.add(LocalizedMessage.of("log.i18n.copy-failed", target.getPath(), describe(ex)));
            }
        }
    }

    private List<File> listLocaleFiles() {
        File[] files = directory.listFiles();
        if (files == null) {
            return Collections.emptyList();
        }
        List<File> result = new ArrayList<File>();
        for (File file : files) {
            if (file.isFile() && file.getName().toLowerCase(Locale.ROOT).endsWith(EXTENSION)) {
                result.add(file);
            }
        }
        Collections.sort(result);
        return result;
    }

    private static String localeOf(File file) {
        String name = file.getName();
        return LocaleResolver.normalize(name.substring(0, name.length() - EXTENSION.length()));
    }

    private static String readUtf8(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static String describe(Exception ex) {
        String message = ex.getMessage();
        if (message == null) {
            return ex.getClass().getSimpleName();
        }
        int newline = message.indexOf('\n');
        return newline < 0 ? message : message.substring(0, newline);
    }
}
