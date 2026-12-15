package com.github.xaxys.metro.config;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Comment-preserving, atomic updater for {@code config.yml}.
 *
 * <p>Unlike {@link YamlConfiguration#save(File)}, this updater edits only the targeted scalar
 * entries in-place (or inserts missing keys neatly inside their parent section), leaving all
 * admin comments, section banners, and formatting untouched. Before moving the temporary file into
 * place, the resulting YAML text is validated with {@link YamlConfiguration#loadFromString}.</p>
 */
public final class YamlConfigUpdater {

    private YamlConfigUpdater() {
    }

    /**
     * Ensures {@code config.yml} exists inside {@code dataFolder}, applies {@code updates}
     * (dotted config path -> YAML scalar literal), validates the resulting YAML, and writes it
     * atomically.
     */
    public static void updateFile(
            File dataFolder,
            Function<String, InputStream> resources,
            Map<String, String> updates) throws IOException {
        Objects.requireNonNull(dataFolder, "dataFolder");
        Objects.requireNonNull(updates, "updates");
        if (updates.isEmpty()) {
            return;
        }
        File configFile = new File(dataFolder, ConfigLoader.CONFIG_FILE_NAME);
        if (!configFile.isFile()) {
            if (!dataFolder.exists() && !dataFolder.mkdirs()) {
                throw new IOException("Could not create plugin data directory: " + dataFolder);
            }
            if (resources != null) {
                try (InputStream in = resources.apply(ConfigLoader.CONFIG_FILE_NAME)) {
                    if (in != null) {
                        Files.copy(in, configFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
        }
        String original = configFile.isFile()
                ? new String(Files.readAllBytes(configFile.toPath()), StandardCharsets.UTF_8)
                : "";
        String updated = updateText(original, updates);

        YamlConfiguration verifier = new YamlConfiguration();
        try {
            verifier.loadFromString(updated);
        } catch (InvalidConfigurationException ex) {
            throw new IOException("Generated config.yml failed YAML validation: " + ex.getMessage(), ex);
        }

        Path target = configFile.toPath();
        Path tmp = new File(dataFolder, ConfigLoader.CONFIG_FILE_NAME + ".tmp").toPath();
        Files.write(tmp, updated.getBytes(StandardCharsets.UTF_8));
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicUnsupported) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * Applies {@code updates} (dotted path -> YAML scalar literal) to raw YAML text while
     * preserving existing comments, blank lines, and line endings.
     */
    public static String updateText(String yamlText, Map<String, String> updates) {
        Objects.requireNonNull(updates, "updates");
        String source = yamlText == null ? "" : yamlText;
        String lineSep = source.contains("\r\n") ? "\r\n" : "\n";
        boolean trailingNewline = source.isEmpty() || source.endsWith("\n");

        List<String> lines = splitLines(source);
        for (Map.Entry<String, String> entry : updates.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isEmpty() || entry.getValue() == null) {
                continue;
            }
            applySingleUpdate(lines, entry.getKey(), entry.getValue());
        }

        StringBuilder out = new StringBuilder(source.length() + 128);
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                out.append(lineSep);
            }
            out.append(lines.get(i));
        }
        if (trailingNewline && !lines.isEmpty()) {
            out.append(lineSep);
        }
        return out.toString();
    }

    private static void applySingleUpdate(List<String> lines, String dottedPath, String yamlValue) {
        String[] segments = dottedPath.split("\\.");
        List<Frame> stack = new ArrayList<Frame>();
        int bestPrefixDepth = 0;
        int bestParentLine = -1;
        int bestParentIndent = -2;
        int bestChildIndent = -1;
        int bestInsertAfter = -1;

        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            int indent = countLeadingSpaces(line);
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            if (trimmed.startsWith("-")) {
                updateAncestorsLastLine(stack, indent, i);
                continue;
            }
            int colon = findKeyColon(trimmed);
            if (colon <= 0) {
                continue;
            }
            String rawKey = trimmed.substring(0, colon).trim();
            String key = unquoteKey(rawKey);
            if (key.isEmpty()) {
                continue;
            }

            while (!stack.isEmpty() && stack.get(stack.size() - 1).indent >= indent) {
                stack.remove(stack.size() - 1);
            }
            if (!stack.isEmpty()) {
                Frame parent = stack.get(stack.size() - 1);
                if (parent.childIndent < 0) {
                    parent.childIndent = indent;
                }
                for (Frame ancestor : stack) {
                    ancestor.lastContentLine = i;
                }
            }

            Frame current = new Frame(indent, key, i);
            stack.add(current);

            if (matchesSegments(stack, segments, segments.length)) {
                String indentStr = spaces(indent);
                String trailingComment = extractTrailingComment(trimmed.substring(colon + 1));
                lines.set(i, indentStr + rawKey + ": " + yamlValue + trailingComment);
                return;
            }

            int depth = stack.size();
            if (depth < segments.length && matchesSegments(stack, segments, depth)) {
                if (depth > bestPrefixDepth) {
                    bestPrefixDepth = depth;
                    bestParentLine = i;
                    bestParentIndent = indent;
                    bestChildIndent = -1;
                    bestInsertAfter = i;
                }
            }

            if (bestPrefixDepth > 0 && stack.size() >= bestPrefixDepth
                    && matchesSegments(stack, segments, bestPrefixDepth)) {
                Frame matched = stack.get(bestPrefixDepth - 1);
                bestParentLine = matched.headerLine;
                bestInsertAfter = matched.lastContentLine;
                if (matched.childIndent >= 0) {
                    bestChildIndent = matched.childIndent;
                }
            }
        }

        // Key did not exist yet: insert cleanly inside deepest existing parent section, or append.
        int insertIndex;
        int nextIndent;
        if (bestPrefixDepth > 0 && bestInsertAfter >= 0) {
            if (bestParentLine >= 0 && bestParentLine < lines.size()) {
                String parentLine = lines.get(bestParentLine);
                String parentTrimmed = parentLine.trim();
                int pColon = findKeyColon(parentTrimmed);
                if (pColon > 0) {
                    String afterColon = parentTrimmed.substring(pColon + 1).trim();
                    if ("{}".equals(afterColon) || afterColon.startsWith("{} ")) {
                        String trailingComment = extractTrailingComment(parentTrimmed.substring(pColon + 1));
                        lines.set(
                                bestParentLine,
                                spaces(bestParentIndent) + parentTrimmed.substring(0, pColon + 1) + trailingComment);
                    }
                }
            }
            insertIndex = bestInsertAfter + 1;
            nextIndent = bestChildIndent >= 0 ? bestChildIndent : bestParentIndent + 2;
        } else {
            insertIndex = lines.size();
            nextIndent = 0;
            if (!lines.isEmpty() && !lines.get(lines.size() - 1).trim().isEmpty()) {
                lines.add("");
                insertIndex = lines.size();
            }
        }

        List<String> toInsert = new ArrayList<String>(segments.length - bestPrefixDepth);
        int curIndent = nextIndent;
        for (int s = bestPrefixDepth; s < segments.length; s++) {
            String seg = segments[s];
            if (s == segments.length - 1) {
                toInsert.add(spaces(curIndent) + seg + ": " + yamlValue);
            } else {
                toInsert.add(spaces(curIndent) + seg + ":");
                curIndent += 2;
            }
        }
        lines.addAll(insertIndex, toInsert);
    }

    private static void updateAncestorsLastLine(List<Frame> stack, int indent, int lineIndex) {
        for (int i = stack.size() - 1; i >= 0; i--) {
            Frame f = stack.get(i);
            if (f.indent <= indent) {
                f.lastContentLine = lineIndex;
            }
        }
    }

    private static boolean matchesSegments(List<Frame> stack, String[] segments, int depth) {
        if (stack.size() < depth) {
            return false;
        }
        for (int i = 0; i < depth; i++) {
            if (!stack.get(i).key.equals(segments[i])) {
                return false;
            }
        }
        return true;
    }

    private static int findKeyColon(String trimmed) {
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
            } else if (c == '"' && !inSingle) {
                inDouble = !inDouble;
            } else if (c == ':' && !inSingle && !inDouble) {
                if (i + 1 == trimmed.length() || Character.isWhitespace(trimmed.charAt(i + 1))) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static String unquoteKey(String raw) {
        if (raw.length() >= 2) {
            char first = raw.charAt(0);
            char last = raw.charAt(raw.length() - 1);
            if ((first == '\'' && last == '\'') || (first == '"' && last == '"')) {
                return raw.substring(1, raw.length() - 1);
            }
        }
        return raw;
    }

    private static List<String> splitLines(String text) {
        List<String> result = new ArrayList<String>();
        if (text.isEmpty()) {
            return result;
        }
        int start = 0;
        int len = text.length();
        while (start < len) {
            int nl = text.indexOf('\n', start);
            if (nl < 0) {
                result.add(stripTrailingCr(text.substring(start)));
                break;
            }
            result.add(stripTrailingCr(text.substring(start, nl)));
            start = nl + 1;
        }
        return result;
    }

    private static String stripTrailingCr(String line) {
        return (!line.isEmpty() && line.charAt(line.length() - 1) == '\r')
                ? line.substring(0, line.length() - 1)
                : line;
    }

    private static int countLeadingSpaces(String line) {
        int i = 0;
        while (i < line.length() && line.charAt(i) == ' ') {
            i++;
        }
        return i;
    }

    private static String spaces(int count) {
        StringBuilder sb = new StringBuilder(Math.max(0, count));
        for (int i = 0; i < count; i++) {
            sb.append(' ');
        }
        return sb.toString();
    }

    private static String extractTrailingComment(String afterColon) {
        if (afterColon == null || afterColon.isEmpty()) {
            return "";
        }
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < afterColon.length(); i++) {
            char c = afterColon.charAt(i);
            if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
            } else if (c == '"' && !inSingle) {
                inDouble = !inDouble;
            } else if (c == '#' && !inSingle && !inDouble && i > 0 && Character.isWhitespace(afterColon.charAt(i - 1))) {
                return " " + afterColon.substring(i);
            }
        }
        return "";
    }

    private static final class Frame {
        final int indent;
        final String key;
        final int headerLine;
        int childIndent = -1;
        int lastContentLine;

        Frame(int indent, String key, int headerLine) {
            this.indent = indent;
            this.key = key;
            this.headerLine = headerLine;
            this.lastContentLine = headerLine;
        }
    }
}
