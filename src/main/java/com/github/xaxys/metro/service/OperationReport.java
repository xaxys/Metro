package com.github.xaxys.metro.service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.logging.Level;

import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;

import com.github.xaxys.metro.i18n.LocalizedMessage;
import com.github.xaxys.metro.i18n.MessageService;

/**
 * Structured immutable report returned by every {@link MetroService} and {@link ReconcileService}
 * operation (spec 4).
 *
 * <p>Carries a localized summary message, always-shown notices (such as index clamping or
 * auto-append notes), verbose detail lines, and per-entity sign/router operation counts.
 */
public final class OperationReport {

    public static final String LOG_MUTATION_KEY = "log.service.mutation";

    private static final OperationReport EMPTY = new Builder(true, LocalizedMessage.of(""))
            .logToConsole(false)
            .build();

    private final boolean success;
    private final LocalizedMessage summary;
    private final List<LocalizedMessage> notices;
    private final List<LocalizedMessage> details;
    private final int updatedSigns;
    private final int clearedSigns;
    private final int skippedSigns;
    private final int missingSigns;
    private final int updatedRouters;
    private final int clearedRouters;
    private final int skippedRouters;
    private final int missingRouters;
    private final boolean verbose;
    private final boolean logToConsole;

    private OperationReport(Builder builder) {
        this.success = builder.success;
        this.summary = builder.summary;
        this.notices = builder.notices.isEmpty()
                ? Collections.<LocalizedMessage>emptyList()
                : Collections.unmodifiableList(new ArrayList<LocalizedMessage>(builder.notices));
        this.details = builder.details.isEmpty()
                ? Collections.<LocalizedMessage>emptyList()
                : Collections.unmodifiableList(new ArrayList<LocalizedMessage>(builder.details));
        this.updatedSigns = builder.updatedSigns;
        this.clearedSigns = builder.clearedSigns;
        this.skippedSigns = builder.skippedSigns;
        this.missingSigns = builder.missingSigns;
        this.updatedRouters = builder.updatedRouters;
        this.clearedRouters = builder.clearedRouters;
        this.skippedRouters = builder.skippedRouters;
        this.missingRouters = builder.missingRouters;
        this.verbose = builder.verbose;
        this.logToConsole = builder.logToConsole;
    }

    /**
     * Silent no-op report used when an event-driven hook had nothing to do (for example an empty
     * chunk on chunk load).
     */
    public static OperationReport empty() {
        return EMPTY;
    }

    public static OperationReport failure(LocalizedMessage summary) {
        return new Builder(false, summary).build();
    }

    public static OperationReport failure(String summaryKey, Object... args) {
        return failure(LocalizedMessage.of(summaryKey, args));
    }

    public static Builder success(LocalizedMessage summary) {
        return new Builder(true, summary);
    }

    public static Builder success(String summaryKey, Object... args) {
        return new Builder(true, LocalizedMessage.of(summaryKey, args));
    }

    public boolean success() {
        return success;
    }

    public LocalizedMessage summary() {
        return summary;
    }

    public String summaryKey() {
        return summary.key();
    }

    public Object[] summaryArgs() {
        return summary.args();
    }

    /**
     * Supplementary notices always delivered to the actor alongside the summary (for example
     * index-clamped, appended-info, existing-index-kept, or empty-line cascade warnings).
     */
    public List<LocalizedMessage> notices() {
        return notices;
    }

    /**
     * Per-item diagnostic lines delivered when {@code verbose} is requested.
     */
    public List<LocalizedMessage> details() {
        return details;
    }

    public int updatedSigns() {
        return updatedSigns;
    }

    public int clearedSigns() {
        return clearedSigns;
    }

    public int skippedSigns() {
        return skippedSigns;
    }

    public int missingSigns() {
        return missingSigns;
    }

    public int updatedRouters() {
        return updatedRouters;
    }

    public int clearedRouters() {
        return clearedRouters;
    }

    public int skippedRouters() {
        return skippedRouters;
    }

    public int missingRouters() {
        return missingRouters;
    }

    public int totalUpdated() {
        return updatedSigns + updatedRouters;
    }

    public int totalCleared() {
        return clearedSigns + clearedRouters;
    }

    public int totalSkipped() {
        return skippedSigns + skippedRouters;
    }

    public int totalMissing() {
        return missingSigns + missingRouters;
    }

    public boolean verbose() {
        return verbose;
    }

    public boolean logToConsole() {
        return logToConsole;
    }

    /**
     * Emits this report to {@code actor} (when non-null) and logs it to the server console through
     * {@link MessageService#log(Level, String, Object...)} using this report's {@link #verbose()}
     * setting.
     */
    public void emit(MessageService messages, CommandSender actor) {
        emit(messages, actor, null, verbose);
    }

    /**
     * Emits this report with an explicit {@code verbose} flag.
     */
    public void emit(MessageService messages, CommandSender actor, boolean includeDetails) {
        emit(messages, actor, null, includeDetails);
    }

    /**
     * Emits this report to {@code actor} (when non-null) and logs it to console attributed to
     * {@code explicitActorName} (or {@code actor.getName()} / {@code #metro} when omitted).
     */
    public void emit(
            MessageService messages,
            CommandSender actor,
            String explicitActorName,
            boolean includeDetails) {
        Objects.requireNonNull(messages, "messages");
        if (summary.key().isEmpty()) {
            return;
        }
        if (actor != null) {
            messages.send(actor, summary);
            for (LocalizedMessage notice : notices) {
                messages.send(actor, notice);
            }
            if (includeDetails) {
                for (LocalizedMessage detail : details) {
                    messages.sendRaw(actor, detail);
                }
            }
        }
        if (!logToConsole) {
            return;
        }
        String actorLabel = resolveActorLabel(actor, explicitActorName);
        Level level = success ? Level.INFO : Level.FINE;
        String plainSummary = ChatColor.stripColor(messages.formatDefault(summary));
        messages.log(level, LOG_MUTATION_KEY, actorLabel, plainSummary);
        if (success) {
            for (LocalizedMessage notice : notices) {
                String plainNotice = ChatColor.stripColor(messages.formatDefault(notice));
                messages.log(Level.INFO, LOG_MUTATION_KEY, actorLabel, plainNotice);
            }
            if (includeDetails || actor == null) {
                for (LocalizedMessage detail : details) {
                    messages.log(Level.INFO, detail);
                }
            }
        }
    }

    private static String resolveActorLabel(CommandSender actor, String explicitActorName) {
        if (explicitActorName != null && !explicitActorName.isEmpty()) {
            return explicitActorName;
        }
        if (actor != null) {
            String name = actor.getName();
            if (name != null && !name.isEmpty()) {
                return name;
            }
        }
        return "#metro";
    }

    public static final class Builder {
        private final boolean success;
        private final LocalizedMessage summary;
        private final List<LocalizedMessage> notices = new ArrayList<LocalizedMessage>();
        private final List<LocalizedMessage> details = new ArrayList<LocalizedMessage>();
        private int updatedSigns;
        private int clearedSigns;
        private int skippedSigns;
        private int missingSigns;
        private int updatedRouters;
        private int clearedRouters;
        private int skippedRouters;
        private int missingRouters;
        private boolean verbose;
        private boolean logToConsole = true;

        Builder(boolean success, LocalizedMessage summary) {
            this.success = success;
            this.summary = Objects.requireNonNull(summary, "summary");
        }

        public Builder addNotice(LocalizedMessage notice) {
            if (notice != null) {
                notices.add(notice);
            }
            return this;
        }

        public Builder addNotice(String key, Object... args) {
            notices.add(LocalizedMessage.of(key, args));
            return this;
        }

        public Builder addDetail(LocalizedMessage detail) {
            if (detail != null) {
                details.add(detail);
            }
            return this;
        }

        public Builder addDetail(String key, Object... args) {
            details.add(LocalizedMessage.of(key, args));
            return this;
        }

        public Builder addDetails(List<LocalizedMessage> extra) {
            if (extra != null) {
                details.addAll(extra);
            }
            return this;
        }

        public Builder addUpdatedSigns(int count) {
            this.updatedSigns += count;
            return this;
        }

        public Builder addClearedSigns(int count) {
            this.clearedSigns += count;
            return this;
        }

        public Builder addSkippedSigns(int count) {
            this.skippedSigns += count;
            return this;
        }

        public Builder addMissingSigns(int count) {
            this.missingSigns += count;
            return this;
        }

        public Builder addUpdatedRouters(int count) {
            this.updatedRouters += count;
            return this;
        }

        public Builder addClearedRouters(int count) {
            this.clearedRouters += count;
            return this;
        }

        public Builder addSkippedRouters(int count) {
            this.skippedRouters += count;
            return this;
        }

        public Builder addMissingRouters(int count) {
            this.missingRouters += count;
            return this;
        }

        public Builder verbose(boolean value) {
            this.verbose = value;
            return this;
        }

        public Builder logToConsole(boolean value) {
            this.logToConsole = value;
            return this;
        }

        public OperationReport build() {
            return new OperationReport(this);
        }
    }
}
