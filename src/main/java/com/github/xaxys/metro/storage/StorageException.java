package com.github.xaxys.metro.storage;

import java.io.IOException;
import java.util.Arrays;

/**
 * Checked exception carrying an i18n error key and format arguments for storage failures.
 */
public final class StorageException extends IOException {

    private static final long serialVersionUID = 1L;
    private static final Object[] EMPTY_ARGS = new Object[0];

    private final String errorKey;
    private final Object[] args;

    public StorageException(String errorKey, Object... args) {
        super(errorKey);
        this.errorKey = errorKey;
        this.args = copyArgs(args);
    }

    public StorageException(String errorKey, Throwable cause, Object... args) {
        super(errorKey, cause);
        this.errorKey = errorKey;
        this.args = copyArgs(args);
    }

    public String errorKey() {
        return errorKey;
    }

    public Object[] args() {
        return args.length == 0 ? EMPTY_ARGS : Arrays.copyOf(args, args.length);
    }

    private static Object[] copyArgs(Object[] args) {
        if (args == null || args.length == 0) {
            return EMPTY_ARGS;
        }
        return Arrays.copyOf(args, args.length);
    }
}
