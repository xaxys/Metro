package com.github.xaxys.metro.compat.reflect;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * Version- and capability-mapped implementation dispatcher.
 *
 * <p>Candidates are evaluated in registration order against a {@link SelectionContext}:
 * server Minecraft version range, third-party plugin version ranges (read from
 * {@code PluginDescriptionFile#getVersion()}), and capability probes. The first matching candidate
 * whose factory succeeds is cached and reused; if a probe or factory fails with a
 * {@link LinkageError}, selection automatically falls back to the next candidate.
 *
 * <p>Example for a third-party protection hook:
 * <pre>{@code
 * VersionedDispatcher<ResidenceBridge> dispatcher = VersionedDispatcher.<ResidenceBridge>builder("residence")
 *         .candidate("residence-v6")
 *             .pluginVersion("Residence", VersionRange.atLeast(6, 0))
 *             .requireClass("com.bekvon.bukkit.residence.api.ResidenceApi")
 *             .factory(ResidenceV6Bridge::new)
 *             .add()
 *         .candidate("residence-v5")
 *             .pluginVersion("Residence", VersionRange.parse("[5.0,6.0)"))
 *             .requireClass("com.bekvon.bukkit.residence.Residence")
 *             .factory(ResidenceV5Bridge::new)
 *             .add()
 *         .candidate("residence-v4")
 *             .pluginVersion("Residence", VersionRange.below(5, 0))
 *             .requireClass("com.bekvon.bukkit.residence.Residence")
 *             .factory(ResidenceV4Bridge::new)
 *             .add()
 *         .build();
 *
 * Optional<ResidenceBridge> bridge = dispatcher.resolve(selectionContext);
 * String activeId = dispatcher.bindingStatus(); // e.g. "residence-v5" or "none"
 * }</pre>
 *
 * @param <T> service interface type
 */
public final class VersionedDispatcher<T> {

    public static final String STATUS_UNRESOLVED = "unresolved";
    public static final String STATUS_NONE = "none";

    private final String name;
    private final List<Candidate<T>> candidates;
    private final Object lock = new Object();

    private volatile Resolution<T> cached;

    private VersionedDispatcher(String name, List<Candidate<T>> candidates) {
        this.name = name;
        this.candidates = Collections.unmodifiableList(new ArrayList<>(candidates));
    }

    /**
     * Starts building a dispatcher.
     *
     * @param name short machine name used in diagnostics (for example {@code sign-access} or {@code residence})
     * @param <T> service type
     * @return a new builder
     */
    public static <T> Builder<T> builder(String name) {
        if (name == null || name.trim().isEmpty()) {
            throw new IllegalArgumentException("compat.dispatch.name");
        }
        return new Builder<>(name.trim());
    }

    /** @return machine name of this dispatcher */
    public String name() {
        return name;
    }

    /**
     * Resolves and caches the first matching candidate. Subsequent calls return the cached result
     * without re-running probes or factories.
     *
     * @param context server and plugin version context
     * @return the active implementation, or empty when no candidate matched
     */
    public Optional<T> resolve(SelectionContext context) {
        Objects.requireNonNull(context, "context");
        Resolution<T> existing = cached;
        if (existing != null) {
            return Optional.ofNullable(existing.instance);
        }
        synchronized (lock) {
            existing = cached;
            if (existing != null) {
                return Optional.ofNullable(existing.instance);
            }
            Resolution<T> resolved = selectFrom(0, context, Collections.<Attempt>emptyList());
            cached = resolved;
            return Optional.ofNullable(resolved.instance);
        }
    }

    /**
     * Like {@link #resolve(SelectionContext)}, but throws when no candidate matches.
     *
     * @param context server and plugin version context
     * @return the active implementation
     * @throws IllegalStateException with code {@code compat.dispatch.unresolved} when no candidate matches
     */
    public T require(SelectionContext context) {
        Optional<T> resolved = resolve(context);
        if (!resolved.isPresent()) {
            throw new IllegalStateException("compat.dispatch.unresolved");
        }
        return resolved.get();
    }

    /**
     * Falls back to the next candidate after an already-selected implementation fails at runtime with
     * a {@link LinkageError}. If another thread has already replaced {@code failedInstance}, returns
     * the newly cached implementation without advancing again.
     *
     * @param failedInstance the implementation that threw the linkage error
     * @param context server and plugin version context
     * @param error the linkage error observed
     * @return the next matching implementation, or empty if no fallback remains
     */
    public Optional<T> fallbackOnLinkageError(T failedInstance, SelectionContext context, LinkageError error) {
        Objects.requireNonNull(failedInstance, "failedInstance");
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(error, "error");
        synchronized (lock) {
            Resolution<T> current = cached;
            if (current == null) {
                Resolution<T> resolved = selectFrom(0, context, Collections.<Attempt>emptyList());
                cached = resolved;
                return Optional.ofNullable(resolved.instance);
            }
            if (current.instance != failedInstance) {
                return Optional.ofNullable(current.instance);
            }
            List<Attempt> history = new ArrayList<>(current.attempts);
            history.add(new Attempt(current.bindingId, Outcome.FAILED_LINKAGE, error.getClass().getSimpleName()));
            Resolution<T> next = selectFrom(current.candidateIndex + 1, context, history);
            cached = next;
            return Optional.ofNullable(next.instance);
        }
    }

    /** @return cached implementation if already resolved and matched */
    public Optional<T> getCached() {
        Resolution<T> current = cached;
        return current == null ? Optional.empty() : Optional.ofNullable(current.instance);
    }

    /** @return true after {@link #resolve(SelectionContext)} has completed at least once */
    public boolean isResolved() {
        return cached != null;
    }

    /** @return active candidate id, or empty when unresolved or no candidate matched */
    public Optional<String> activeBindingId() {
        Resolution<T> current = cached;
        if (current == null || current.bindingId == null) {
            return Optional.empty();
        }
        return Optional.of(current.bindingId);
    }

    /**
     * @return active candidate id, {@value #STATUS_NONE} if resolved with no match, or
     *         {@value #STATUS_UNRESOLVED} before resolution
     */
    public String bindingStatus() {
        Resolution<T> current = cached;
        if (current == null) {
            return STATUS_UNRESOLVED;
        }
        return current.bindingId != null ? current.bindingId : STATUS_NONE;
    }

    /** @return unmodifiable history of candidate evaluations performed so far */
    public List<Attempt> attempts() {
        Resolution<T> current = cached;
        if (current == null) {
            return Collections.emptyList();
        }
        return current.attempts;
    }

    private Resolution<T> selectFrom(int startIndex, SelectionContext context, List<Attempt> previousAttempts) {
        List<Attempt> attempts = new ArrayList<>(previousAttempts);
        SemanticVersion serverVersion = context.serverVersion().orElse(null);

        for (int i = startIndex; i < candidates.size(); i++) {
            Candidate<T> candidate = candidates.get(i);
            Attempt failure = evaluateGuards(candidate, serverVersion, context);
            if (failure != null) {
                attempts.add(failure);
                continue;
            }
            try {
                T instance = candidate.factory.get();
                if (instance == null) {
                    attempts.add(new Attempt(candidate.id, Outcome.FAILED_NULL, ""));
                    continue;
                }
                attempts.add(new Attempt(candidate.id, Outcome.SELECTED, ""));
                return new Resolution<>(candidate.id, i, instance, attempts);
            } catch (LinkageError error) {
                attempts.add(new Attempt(candidate.id, Outcome.FAILED_LINKAGE, error.getClass().getSimpleName()));
            }
        }
        return new Resolution<>(null, candidates.size(), null, attempts);
    }

    private Attempt evaluateGuards(Candidate<T> candidate, SemanticVersion serverVersion, SelectionContext context) {
        if (!candidate.serverRange.contains(serverVersion)) {
            return new Attempt(candidate.id, Outcome.SKIPPED_SERVER_VERSION, candidate.serverRange.toString());
        }
        for (PluginConstraint constraint : candidate.pluginConstraints) {
            Optional<String> rawVersion = context.pluginVersion(constraint.pluginName);
            if (!rawVersion.isPresent()) {
                return new Attempt(candidate.id, Outcome.SKIPPED_PLUGIN_MISSING, constraint.pluginName);
            }
            SemanticVersion parsed = SemanticVersion.parseLenient(rawVersion.get()).orElse(null);
            if (!constraint.range.contains(parsed)) {
                return new Attempt(candidate.id, Outcome.SKIPPED_PLUGIN_VERSION, constraint.pluginName);
            }
        }
        for (BooleanSupplier probe : candidate.probes) {
            try {
                if (!probe.getAsBoolean()) {
                    return new Attempt(candidate.id, Outcome.SKIPPED_PROBE, "");
                }
            } catch (LinkageError error) {
                return new Attempt(candidate.id, Outcome.FAILED_LINKAGE, error.getClass().getSimpleName());
            }
        }
        return null;
    }

    /** Evaluation outcome for a single candidate. */
    public enum Outcome {
        SELECTED,
        SKIPPED_SERVER_VERSION,
        SKIPPED_PLUGIN_MISSING,
        SKIPPED_PLUGIN_VERSION,
        SKIPPED_PROBE,
        FAILED_LINKAGE,
        FAILED_NULL
    }

    /** Immutable record of a candidate evaluation during selection. */
    public static final class Attempt {
        private final String candidateId;
        private final Outcome outcome;
        private final String detail;

        Attempt(String candidateId, Outcome outcome, String detail) {
            this.candidateId = candidateId;
            this.outcome = outcome;
            this.detail = detail == null ? "" : detail;
        }

        public String candidateId() {
            return candidateId;
        }

        public Outcome outcome() {
            return outcome;
        }

        /** @return short machine detail (plugin name, version range or linkage error class name) */
        public String detail() {
            return detail;
        }
    }

    private static final class Resolution<T> {
        private final String bindingId;
        private final int candidateIndex;
        private final T instance;
        private final List<Attempt> attempts;

        Resolution(String bindingId, int candidateIndex, T instance, List<Attempt> attempts) {
            this.bindingId = bindingId;
            this.candidateIndex = candidateIndex;
            this.instance = instance;
            this.attempts = Collections.unmodifiableList(new ArrayList<>(attempts));
        }
    }

    private static final class PluginConstraint {
        private final String pluginName;
        private final VersionRange range;

        PluginConstraint(String pluginName, VersionRange range) {
            this.pluginName = pluginName;
            this.range = range;
        }
    }

    private static final class Candidate<T> {
        private final String id;
        private final VersionRange serverRange;
        private final List<PluginConstraint> pluginConstraints;
        private final List<BooleanSupplier> probes;
        private final Supplier<? extends T> factory;

        Candidate(String id, VersionRange serverRange, List<PluginConstraint> pluginConstraints,
                List<BooleanSupplier> probes, Supplier<? extends T> factory) {
            this.id = id;
            this.serverRange = serverRange;
            this.pluginConstraints = Collections.unmodifiableList(new ArrayList<>(pluginConstraints));
            this.probes = Collections.unmodifiableList(new ArrayList<>(probes));
            this.factory = factory;
        }
    }

    /** Fluent builder for {@link VersionedDispatcher}. */
    public static final class Builder<T> {
        private final String name;
        private final List<Candidate<T>> candidates = new ArrayList<>();
        private final Set<String> seenIds = new HashSet<>();

        private Builder(String name) {
            this.name = name;
        }

        /**
         * Begins defining a candidate implementation.
         *
         * @param id unique candidate id (for example {@code modern-v1_20})
         * @return candidate builder
         */
        public CandidateBuilder<T> candidate(String id) {
            if (id == null || id.trim().isEmpty()) {
                throw new IllegalArgumentException("compat.dispatch.id");
            }
            String normalized = id.trim();
            if (seenIds.contains(normalized)) {
                throw new IllegalArgumentException("compat.dispatch.duplicate-id");
            }
            return new CandidateBuilder<>(this, normalized);
        }

        /**
         * Registers an unconditional fallback candidate.
         *
         * @param id unique candidate id
         * @param factory factory producing the fallback implementation
         * @return this builder
         */
        public Builder<T> fallback(String id, Supplier<? extends T> factory) {
            return candidate(id).factory(factory).add();
        }

        void append(Candidate<T> candidate) {
            if (!seenIds.add(candidate.id)) {
                throw new IllegalArgumentException("compat.dispatch.duplicate-id");
            }
            candidates.add(candidate);
        }

        /**
         * Builds the dispatcher.
         *
         * @return the dispatcher
         */
        public VersionedDispatcher<T> build() {
            return new VersionedDispatcher<>(name, candidates);
        }
    }

    /** Fluent builder for one candidate inside a {@link VersionedDispatcher}. */
    public static final class CandidateBuilder<T> {
        private final Builder<T> parent;
        private final String id;
        private VersionRange serverRange = VersionRange.any();
        private final List<PluginConstraint> pluginConstraints = new ArrayList<>();
        private final List<BooleanSupplier> probes = new ArrayList<>();
        private Supplier<? extends T> factory;

        private CandidateBuilder(Builder<T> parent, String id) {
            this.parent = parent;
            this.id = id;
        }

        /** Restricts this candidate to a Minecraft server version range. */
        public CandidateBuilder<T> serverVersion(VersionRange range) {
            this.serverRange = Objects.requireNonNull(range, "range");
            return this;
        }

        /** Restricts this candidate to a Minecraft server version range parsed from text. */
        public CandidateBuilder<T> serverVersion(String rangeSpec) {
            return serverVersion(VersionRange.parse(rangeSpec));
        }

        /** Requires a third-party plugin to be present and within the given version range. */
        public CandidateBuilder<T> pluginVersion(String pluginName, VersionRange range) {
            if (pluginName == null || pluginName.trim().isEmpty()) {
                throw new IllegalArgumentException("compat.dispatch.plugin");
            }
            pluginConstraints.add(new PluginConstraint(pluginName.trim(), Objects.requireNonNull(range, "range")));
            return this;
        }

        /** Requires a third-party plugin to be present and within the parsed version range. */
        public CandidateBuilder<T> pluginVersion(String pluginName, String rangeSpec) {
            return pluginVersion(pluginName, VersionRange.parse(rangeSpec));
        }

        /** Requires a third-party plugin to be present regardless of its version string. */
        public CandidateBuilder<T> requirePlugin(String pluginName) {
            return pluginVersion(pluginName, VersionRange.any());
        }

        /** Adds a custom capability probe that must return true for this candidate to match. */
        public CandidateBuilder<T> probe(BooleanSupplier capabilityProbe) {
            probes.add(Objects.requireNonNull(capabilityProbe, "capabilityProbe"));
            return this;
        }

        /** Adds a capability probe checking that the named class can be loaded. */
        public CandidateBuilder<T> requireClass(String className) {
            Objects.requireNonNull(className, "className");
            return probe(() -> Reflect.hasClass(className));
        }

        /** Adds a capability probe checking that the named class and method exist. */
        public CandidateBuilder<T> requireMethod(String className, String methodName, Class<?>... parameterTypes) {
            Objects.requireNonNull(className, "className");
            Objects.requireNonNull(methodName, "methodName");
            final Class<?>[] types = parameterTypes == null ? new Class<?>[0] : parameterTypes.clone();
            return probe(() -> Reflect.findClass(className)
                    .flatMap(cls -> Reflect.findMethod(cls, methodName, types))
                    .isPresent());
        }

        /** Sets the factory that constructs this candidate's implementation. */
        public CandidateBuilder<T> factory(Supplier<? extends T> supplier) {
            this.factory = Objects.requireNonNull(supplier, "supplier");
            return this;
        }

        /**
         * Sets a reflective factory that loads and instantiates {@code className} via its public
         * no-argument constructor, keeping version-specific bytecode out of the caller class.
         *
         * @param className binary class name of the implementation
         * @param serviceType expected service supertype
         * @return this builder
         */
        public CandidateBuilder<T> implementationClass(String className, Class<T> serviceType) {
            Objects.requireNonNull(className, "className");
            Objects.requireNonNull(serviceType, "serviceType");
            return factory(() -> Reflect.instantiate(className, serviceType));
        }

        /** Finalizes this candidate and returns to the dispatcher builder. */
        public Builder<T> add() {
            if (factory == null) {
                throw new IllegalStateException("compat.dispatch.factory");
            }
            parent.append(new Candidate<>(id, serverRange, pluginConstraints, probes, factory));
            return parent;
        }
    }
}
