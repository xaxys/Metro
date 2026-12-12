package com.github.xaxys.metro.command;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Shell-like argument tokenizer for Metro commands (spec 5).
 *
 * <p>Reconstructs quoted multi-word station names (such as {@code "Central Street"}) after Bukkit
 * splits command input on spaces, preserves {@code #<index>} selectors verbatim, and parses the
 * plain trailing word {@code verbose} (no {@code --verbose}, no {@code force}).
 */
public final class ArgReader {

    public static final String VERBOSE_WORD = "verbose";

    private ArgReader() {
    }

    /**
     * Strictly tokenizes Bukkit {@code onCommand} arguments, supporting double quotes
     * ({@code "..."}) and single quotes ({@code '...'}) with {@code \"} / {@code \'} / {@code \\}
     * escapes inside quotes. Unclosed quotes return a typed failure ({@code command.error.unclosed-quote}).
     */
    public static ParseResult parse(String[] rawArgs) {
        if (rawArgs == null || rawArgs.length == 0) {
            return ParseResult.success(Collections.<String>emptyList());
        }
        String joined = joinWithSpaces(rawArgs);
        List<String> tokens = new ArrayList<String>();
        StringBuilder current = new StringBuilder();
        boolean inToken = false;
        char quote = 0;

        for (int i = 0; i < joined.length(); i++) {
            char c = joined.charAt(i);
            if (quote != 0) {
                if (c == '\\' && i + 1 < joined.length()) {
                    char next = joined.charAt(i + 1);
                    if (next == quote || next == '\\') {
                        current.append(next);
                        i++;
                        continue;
                    }
                }
                if (c == quote) {
                    quote = 0;
                    continue;
                }
                current.append(c);
            } else if (c == '"' || c == '\'') {
                quote = c;
                inToken = true;
            } else if (Character.isWhitespace(c)) {
                if (inToken) {
                    tokens.add(current.toString());
                    current.setLength(0);
                    inToken = false;
                }
            } else {
                current.append(c);
                inToken = true;
            }
        }
        if (quote != 0) {
            return ParseResult.unclosedQuote();
        }
        if (inToken) {
            tokens.add(current.toString());
        }
        return ParseResult.success(tokens);
    }

    /**
     * Lenient tokenizer for Bukkit {@code onTabComplete} input where the trailing argument may be
     * empty or an incomplete quoted string (for example {@code ["remove", "station", "Red", "\"Central", "St"]}).
     *
     * <p>Produces:
     * <ul>
     *     <li>{@link TabParse#completedTokens()}: logical tokens strictly before the active token.</li>
     *     <li>{@link TabParse#activeLogicalPrefix()}: unquoted prefix typed so far for the active token.</li>
     *     <li>{@link TabParse#activeQuoteChar()}: {@code '"'}, {@code '\''}, or {@code 0} if unquoted.</li>
     *     <li>{@link TabParse#activeQuotedPrefixBeforeLastRaw()}: exact raw substring of the active
     *     quoted token BEFORE {@code rawArgs[rawArgs.length - 1]} (including trailing space), so
     *     {@link Completions} returns ONLY the replacement suffix for Bukkit's last raw token!</li>
     *     <li>{@link TabParse#lastRawToken()}: {@code rawArgs[rawArgs.length - 1]}.</li>
     * </ul>
     */
    public static TabParse parseForTabComplete(String[] rawArgs) {
        if (rawArgs == null || rawArgs.length == 0) {
            return new TabParse(Collections.<String>emptyList(), "", (char) 0, "", "");
        }
        String lastRaw = rawArgs[rawArgs.length - 1] == null ? "" : rawArgs[rawArgs.length - 1];
        List<String> completed = new ArrayList<String>();
        StringBuilder currentLogical = new StringBuilder();
        StringBuilder currentRaw = new StringBuilder();
        boolean inToken = false;
        char quote = 0;

        // Walk all rawArgs EXCEPT the last one first, tracking quote state across spaces
        for (int argIdx = 0; argIdx < rawArgs.length - 1; argIdx++) {
            String piece = rawArgs[argIdx] == null ? "" : rawArgs[argIdx];
            if (argIdx > 0) {
                if (quote != 0) {
                    currentLogical.append(' ');
                    currentRaw.append(' ');
                } else if (inToken) {
                    completed.add(currentLogical.toString());
                    currentLogical.setLength(0);
                    currentRaw.setLength(0);
                    inToken = false;
                }
            }
            for (int i = 0; i < piece.length(); i++) {
                char c = piece.charAt(i);
                if (quote != 0) {
                    if (c == '\\' && i + 1 < piece.length()) {
                        char next = piece.charAt(i + 1);
                        if (next == quote || next == '\\') {
                            currentLogical.append(next);
                            currentRaw.append('\\').append(next);
                            i++;
                            continue;
                        }
                    }
                    if (c == quote) {
                        quote = 0;
                        currentRaw.append(c);
                        continue;
                    }
                    currentLogical.append(c);
                    currentRaw.append(c);
                } else if (c == '"' || c == '\'') {
                    quote = c;
                    inToken = true;
                    currentRaw.append(c);
                } else {
                    currentLogical.append(c);
                    currentRaw.append(c);
                    inToken = true;
                }
            }
        }

        // Transition across the space before rawArgs[rawArgs.length - 1]
        String rawPrefixBeforeLast = "";
        if (rawArgs.length > 1) {
            if (quote != 0) {
                currentLogical.append(' ');
                currentRaw.append(' ');
                rawPrefixBeforeLast = currentRaw.toString();
            } else if (inToken) {
                completed.add(currentLogical.toString());
                currentLogical.setLength(0);
                currentRaw.setLength(0);
                inToken = false;
            }
        }

        // Now consume lastRaw (the token Bukkit replaces)
        char activeQuote = quote;
        for (int i = 0; i < lastRaw.length(); i++) {
            char c = lastRaw.charAt(i);
            if (quote != 0) {
                if (c == '\\' && i + 1 < lastRaw.length()) {
                    char next = lastRaw.charAt(i + 1);
                    if (next == quote || next == '\\') {
                        currentLogical.append(next);
                        i++;
                        continue;
                    }
                }
                if (c == quote) {
                    quote = 0;
                    continue;
                }
                currentLogical.append(c);
            } else if (c == '"' || c == '\'') {
                quote = c;
                if (activeQuote == 0) {
                    activeQuote = c;
                }
            } else {
                currentLogical.append(c);
            }
        }

        return new TabParse(
                Collections.unmodifiableList(completed),
                currentLogical.toString(),
                activeQuote,
                rawPrefixBeforeLast,
                lastRaw);
    }

    /**
     * Checks whether {@code token} is the plain {@code verbose} modifier word (case-insensitive).
     * Rejects flag forms such as {@code --verbose} or {@code -v}.
     */
    public static boolean isVerboseWord(String token) {
        return token != null && VERBOSE_WORD.equalsIgnoreCase(token);
    }

    /**
     * Quotes {@code value} with double quotes when it contains whitespace or quote characters;
     * otherwise returns it unchanged.
     */
    public static String quoteIfNeeded(String value) {
        if (value == null || value.isEmpty()) {
            return "\"\"";
        }
        boolean needsQuotes = false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isWhitespace(c) || c == '"' || c == '\'') {
                needsQuotes = true;
                break;
            }
        }
        if (!needsQuotes) {
            return value;
        }
        return quoteWith(value, '"');
    }

    /**
     * Wraps {@code value} in the given quote character, escaping backslashes and matching quotes.
     */
    public static String quoteWith(String value, char quoteChar) {
        StringBuilder sb = new StringBuilder(value.length() + 2);
        sb.append(quoteChar);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' || c == quoteChar) {
                sb.append('\\');
            }
            sb.append(c);
        }
        sb.append(quoteChar);
        return sb.toString();
    }

    private static String joinWithSpaces(String[] parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                sb.append(' ');
            }
            if (parts[i] != null) {
                sb.append(parts[i]);
            }
        }
        return sb.toString();
    }

    /**
     * Result of {@link #parse(String[])}.
     */
    public static final class ParseResult {
        private final boolean success;
        private final List<String> tokens;
        private final String errorKey;

        private ParseResult(boolean success, List<String> tokens, String errorKey) {
            this.success = success;
            this.tokens = tokens;
            this.errorKey = errorKey;
        }

        static ParseResult success(List<String> tokens) {
            return new ParseResult(true, Collections.unmodifiableList(new ArrayList<String>(tokens)), null);
        }

        static ParseResult unclosedQuote() {
            return new ParseResult(false, Collections.<String>emptyList(), "command.error.unclosed-quote");
        }

        public boolean isSuccess() {
            return success;
        }

        public List<String> tokens() {
            return tokens;
        }

        public String errorKey() {
            return errorKey;
        }
    }

    /**
     * Lenient parse snapshot for tab completion.
     */
    public static final class TabParse {
        private final List<String> completedTokens;
        private final String activeLogicalPrefix;
        private final char activeQuoteChar;
        private final String activeQuotedPrefixBeforeLastRaw;
        private final String lastRawToken;

        TabParse(
                List<String> completedTokens,
                String activeLogicalPrefix,
                char activeQuoteChar,
                String activeQuotedPrefixBeforeLastRaw,
                String lastRawToken) {
            this.completedTokens = completedTokens;
            this.activeLogicalPrefix = activeLogicalPrefix;
            this.activeQuoteChar = activeQuoteChar;
            this.activeQuotedPrefixBeforeLastRaw = activeQuotedPrefixBeforeLastRaw;
            this.lastRawToken = lastRawToken;
        }

        public List<String> completedTokens() {
            return completedTokens;
        }

        public int activeIndex() {
            return completedTokens.size();
        }

        public String activeLogicalPrefix() {
            return activeLogicalPrefix;
        }

        public char activeQuoteChar() {
            return activeQuoteChar;
        }

        public boolean isInsideMultiWordQuote() {
            return activeQuoteChar != 0 && !activeQuotedPrefixBeforeLastRaw.isEmpty();
        }

        public String activeQuotedPrefixBeforeLastRaw() {
            return activeQuotedPrefixBeforeLastRaw;
        }

        public String lastRawToken() {
            return lastRawToken;
        }
    }
}
