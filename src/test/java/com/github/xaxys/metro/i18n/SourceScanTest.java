package com.github.xaxys.metro.i18n;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Scans every text file under {@code src/} to enforce the repository formatting rules:
 * <ul>
 *   <li>No literal section sign ({@code \u00A7}) anywhere in source or resources.</li>
 *   <li>No forbidden symbols (arrows, bullets, box drawing, geometric shapes, dingbats,
 *       fancy quotes, dashes, ellipsis, emoji) anywhere in source or resources.</li>
 *   <li>Pure ASCII in all files except natural-language locale catalogs
 *       ({@code messages/*.yml} other than {@code en_us.yml}).</li>
 * </ul>
 */
class SourceScanTest {

    private static final Set<String> BINARY_EXTENSIONS = Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(
            ".bin", ".ser", ".db", ".wal", ".dat", ".class", ".jar", ".zip", ".gz",
            ".png", ".jpg", ".jpeg", ".gif", ".ico", ".pdf")));

    private static final Set<Integer> FORBIDDEN_PUNCTUATION = Collections.unmodifiableSet(new HashSet<Integer>(Arrays.asList(
            0x00A7, // section sign
            0x00AB, // left-pointing double angle quotation mark
            0x00B7, // middle dot
            0x00BB, // right-pointing double angle quotation mark
            0x2013, // en dash
            0x2014, // em dash
            0x2015, // horizontal bar
            0x2018, // left single quotation mark
            0x2019, // right single quotation mark
            0x201C, // left double quotation mark
            0x201D, // right double quotation mark
            0x201E, // double low-9 quotation mark
            0x201F, // double high-reversed-9 quotation mark
            0x2022, // bullet
            0x2023, // triangular bullet
            0x2026, // horizontal ellipsis
            0x2039, // single left-pointing angle quotation mark
            0x203A, // single right-pointing angle quotation mark
            0x2043, // hyphen bullet
            0x2219, // bullet operator
            0x25E6  // white bullet
    )));

    private static final Set<Integer> ALLOWED_CJK_PUNCTUATION = Collections.unmodifiableSet(new HashSet<Integer>(Arrays.asList(
            0x3000, // ideographic space
            0x3001, // ideographic comma
            0x3002, // ideographic full stop
            0x300A, // left double angle bracket
            0x300B, // right double angle bracket
            0x300C, // left corner bracket
            0x300D, // right corner bracket
            0x3010, // left black lenticular bracket
            0x3011, // right black lenticular bracket
            0xFF01, // fullwidth exclamation mark
            0xFF08, // fullwidth left parenthesis
            0xFF09, // fullwidth right parenthesis
            0xFF0C, // fullwidth comma
            0xFF1A, // fullwidth colon
            0xFF1B, // fullwidth semicolon
            0xFF1F  // fullwidth question mark
    )));

    @Test
    void sourceTreeObeysAsciiAndSymbolRules() throws IOException {
        Path srcRoot = Paths.get("src");
        assertTrue(Files.isDirectory(srcRoot), "Expected src/ directory at " + srcRoot.toAbsolutePath());

        List<String> violations = new ArrayList<String>();
        try (Stream<Path> paths = Files.walk(srcRoot)) {
            List<Path> files = new ArrayList<Path>();
            paths.filter(Files::isRegularFile).sorted().forEach(files::add);
            for (Path file : files) {
                if (isBinaryFile(file)) {
                    continue;
                }
                String normalized = file.toString().replace('\\', '/');
                boolean allowNaturalLanguage = isLocalizedMessageFile(normalized);
                String content = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
                scanContent(normalized, content, allowNaturalLanguage, violations);
            }
        }
        assertTrue(violations.isEmpty(),
                "Source scan found " + violations.size() + " violation(s):\n" + String.join("\n", violations));
    }

    @Test
    void scannerDetectsSectionSignArrowsBulletsAndNonAscii() {
        List<String> sectionViolations = new ArrayList<String>();
        scanContent("src/main/java/Test.java", "String s = \"\u00A7aHi\";", false, sectionViolations);
        assertFalse(sectionViolations.isEmpty(), "Scanner must reject section sign");

        List<String> arrowInZh = new ArrayList<String>();
        scanContent("src/main/resources/messages/zh_cn.yml", "msg: '\u4E2D\u6587 \u2192 \u7AD9'", true, arrowInZh);
        assertFalse(arrowInZh.isEmpty(), "Scanner must reject arrow symbol even in zh_cn.yml");

        List<String> bulletInZh = new ArrayList<String>();
        scanContent("src/main/resources/messages/zh_cn.yml", "msg: '\u2022 \u7AD9\u70B9'", true, bulletInZh);
        assertFalse(bulletInZh.isEmpty(), "Scanner must reject bullet symbol even in zh_cn.yml");

        List<String> cjkInJava = new ArrayList<String>();
        scanContent("src/main/java/Test.java", "// \u4E2D\u6587", false, cjkInJava);
        assertFalse(cjkInJava.isEmpty(), "Scanner must reject non-ASCII in Java source");

        List<String> cjkInEnUs = new ArrayList<String>();
        scanContent("src/main/resources/messages/en_us.yml", "msg: '\u4E2D\u6587'", false, cjkInEnUs);
        assertFalse(cjkInEnUs.isEmpty(), "Scanner must reject non-ASCII in en_us.yml");

        List<String> validZh = new ArrayList<String>();
        scanContent("src/main/resources/messages/zh_cn.yml",
                "msg: '&a\u4E2D\u6587\uff1a\u6D4B\u8BD5\uFF08->\uFF09\u3002'", true, validZh);
        assertTrue(validZh.isEmpty(), "Scanner must allow normal Chinese text in zh_cn.yml: " + validZh);
    }

    static void scanContent(String label, String content, boolean allowNaturalLanguage, List<String> violations) {
        int line = 1;
        int col = 1;
        for (int i = 0; i < content.length(); ) {
            int cp = content.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '\n') {
                line++;
                col = 1;
                continue;
            }
            if (cp == '\r' || cp == '\t') {
                col++;
                continue;
            }
            if (cp == 0x00A7) {
                violations.add(formatViolation(label, line, col, cp, "forbidden section sign"));
            } else if (isForbiddenSymbol(cp)) {
                violations.add(formatViolation(label, line, col, cp, "forbidden symbol"));
            } else if (cp > 0x7F) {
                if (!allowNaturalLanguage) {
                    violations.add(formatViolation(label, line, col, cp, "non-ASCII character"));
                } else if (!isAllowedNaturalLanguageChar(cp)) {
                    violations.add(formatViolation(label, line, col, cp, "disallowed non-ASCII symbol in locale file"));
                }
            }
            col++;
        }
    }

    private static boolean isLocalizedMessageFile(String normalizedPath) {
        String lower = normalizedPath.toLowerCase(Locale.ROOT);
        int idx = lower.lastIndexOf("/messages/");
        if (idx < 0 || !lower.endsWith(".yml")) {
            return false;
        }
        String fileName = lower.substring(idx + "/messages/".length());
        return !fileName.contains("/") && !"en_us.yml".equals(fileName);
    }

    private static boolean isBinaryFile(Path file) throws IOException {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        for (String ext : BINARY_EXTENSIONS) {
            if (name.endsWith(ext)) {
                return true;
            }
        }
        byte[] bytes = Files.readAllBytes(file);
        int limit = Math.min(bytes.length, 4096);
        for (int i = 0; i < limit; i++) {
            if (bytes[i] == 0) {
                return true;
            }
        }
        return false;
    }

    private static boolean isForbiddenSymbol(int cp) {
        if (FORBIDDEN_PUNCTUATION.contains(cp)) {
            return true;
        }
        if (cp >= 0x2190 && cp <= 0x21FF) { // Arrows
            return true;
        }
        if (cp >= 0x2500 && cp <= 0x27BF) { // Box drawing, block elements, geometric shapes, misc symbols, dingbats
            return true;
        }
        if (cp >= 0x27F0 && cp <= 0x27FF) { // Supplemental Arrows-A
            return true;
        }
        if (cp >= 0x2900 && cp <= 0x297F) { // Supplemental Arrows-B
            return true;
        }
        if (cp >= 0x2B00 && cp <= 0x2BFF) { // Misc Symbols and Arrows
            return true;
        }
        return cp >= 0x1F000; // Emoji and supplementary symbols
    }

    private static boolean isAllowedNaturalLanguageChar(int cp) {
        if (Character.isLetter(cp) || Character.isDigit(cp)) {
            return true;
        }
        int type = Character.getType(cp);
        if (type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK) {
            return true;
        }
        return ALLOWED_CJK_PUNCTUATION.contains(cp);
    }

    private static String formatViolation(String label, int line, int col, int cp, String reason) {
        return String.format(Locale.ROOT, "%1$s:%2$d:%3$d U+%4$04X (%5$s)", label, line, col, cp, reason);
    }
}
