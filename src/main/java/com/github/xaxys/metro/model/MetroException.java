package com.github.xaxys.metro.model;

import java.util.Objects;

/**
 * Validation / mutation failure carrying an {@link ErrorCode} and positional message arguments.
 * The exception message is the message key, never English text.
 */
public final class MetroException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final ErrorCode code;
    private final transient Object[] args;

    public MetroException(ErrorCode code, Object... args) {
        super(Objects.requireNonNull(code, "code").key(), null, false, false);
        this.code = code;
        this.args = args == null ? new Object[0] : args.clone();
    }

    public ErrorCode code() {
        return code;
    }

    /**
     * Positional arguments for the message template ({@code %1$s}, {@code %2$s}, ...). Returns a copy.
     */
    public Object[] args() {
        return args == null ? new Object[0] : args.clone();
    }
}
