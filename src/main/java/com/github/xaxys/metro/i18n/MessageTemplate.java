package com.github.xaxys.metro.i18n;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * One raw message entry of a locale file: either a single string or a YAML list of lines.
 * Text is stored untranslated (with {@code &} colour codes) and unformatted.
 */
public final class MessageTemplate {

    private final List<String> lines;
    private final boolean list;

    private MessageTemplate(List<String> lines, boolean list) {
        this.lines = lines;
        this.list = list;
    }

    public static MessageTemplate single(String text) {
        Objects.requireNonNull(text, "text");
        return new MessageTemplate(Collections.singletonList(text), false);
    }

    public static MessageTemplate list(List<String> lines) {
        Objects.requireNonNull(lines, "lines");
        return new MessageTemplate(Collections.unmodifiableList(new ArrayList<String>(lines)), true);
    }

    /** True when the YAML value was a list. */
    public boolean isList() {
        return list;
    }

    /** The lines of this entry; a single entry has exactly one element. */
    public List<String> lines() {
        return lines;
    }

    /** The single text, or the list joined with newlines. */
    public String text() {
        if (!list) {
            return lines.get(0);
        }
        return String.join("\n", lines);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof MessageTemplate)) {
            return false;
        }
        MessageTemplate other = (MessageTemplate) o;
        return list == other.list && lines.equals(other.lines);
    }

    @Override
    public int hashCode() {
        return 31 * lines.hashCode() + (list ? 1 : 0);
    }

    @Override
    public String toString() {
        return list ? lines.toString() : lines.get(0);
    }
}
