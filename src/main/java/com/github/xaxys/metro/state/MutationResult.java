package com.github.xaxys.metro.state;

import java.util.Objects;

/**
 * Result of a pure {@link MetroRegistry} mutation computation: carries the resulting
 * {@link MetroRegistry} state, an operation-specific outcome value, and the {@link RegistryDelta}
 * describing every changed/removed entity and affected sign.
 */
public final class MutationResult<T> {

    private final MetroRegistry nextState;
    private final T value;
    private final RegistryDelta delta;

    public MutationResult(MetroRegistry nextState, T value, RegistryDelta delta) {
        this.nextState = Objects.requireNonNull(nextState, "nextState");
        this.value = value;
        this.delta = Objects.requireNonNull(delta, "delta");
    }

    /**
     * Detached view of the registry after applying this mutation. Pass this {@link MutationResult}
     * to {@link MetroRegistry#commit(MutationResult)} to publish it on the live registry.
     */
    public MetroRegistry nextState() {
        return nextState;
    }

    /**
     * Operation-specific return value (e.g. created/updated entity or detailed outcome).
     */
    public T value() {
        return value;
    }

    /**
     * Exact set of put/removed entities and signs requiring refresh.
     */
    public RegistryDelta delta() {
        return delta;
    }
}
