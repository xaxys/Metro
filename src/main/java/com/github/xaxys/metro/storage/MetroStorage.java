package com.github.xaxys.metro.storage;

import java.io.Closeable;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Pluggable crash-safe persistence SPI for Metro v2.0 (spec 3).
 *
 * <p>Implementations operate at row/entity granularity (never whole-database rewrites) and commit
 * each {@link #apply(List)} batch atomically and durably.
 */
public interface MetroStorage extends Closeable {

    /** Short ASCII backend identifier (e.g. {@code sqlite}, {@code bitcask}). */
    String backendName();

    /** Loads every persisted entity and metadata entry from the backing store. */
    StorageSnapshot loadAll() throws StorageException;

    /**
     * Applies all operations as a single atomic, durable transaction (one SQLite transaction or
     * one Bitcask WAL transaction frame forced to disk).
     */
    void apply(List<StorageOp> ops) throws StorageException;

    /** Key/value diagnostics for {@code /metro debug storage}. */
    default Map<String, String> diagnostics() {
        return Collections.singletonMap("backend", backendName());
    }

    @Override
    void close() throws StorageException;
}
