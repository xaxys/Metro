package com.github.xaxys.metro.storage.bitcask;

/**
 * Single key/value mutation inside a {@link BitcaskStore} transaction batch.
 */
public final class Mutation {

    private final String key;
    private final byte[] value;

    private Mutation(String key, byte[] value) {
        if (key == null || key.isEmpty()) {
            throw new IllegalArgumentException("storage.error.empty-key");
        }
        this.key = key;
        this.value = value;
    }

    public static Mutation put(String key, byte[] value) {
        if (value == null) {
            throw new IllegalArgumentException("storage.error.null-value");
        }
        return new Mutation(key, value.clone());
    }

    public static Mutation delete(String key) {
        return new Mutation(key, null);
    }

    public String key() {
        return key;
    }

    public byte[] value() {
        return value == null ? null : value.clone();
    }

    public boolean isDelete() {
        return value == null;
    }
}
