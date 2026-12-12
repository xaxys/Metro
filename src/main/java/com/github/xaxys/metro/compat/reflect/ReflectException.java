package com.github.xaxys.metro.compat.reflect;

/**
 * Unchecked wrapper for reflection failures. The message is always an error code
 * (for example {@code compat.reflect.invoke}), never user-facing text.
 */
public final class ReflectException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public ReflectException(String code, Throwable cause) {
        super(code, cause);
    }

    /** @return the error code */
    public String code() {
        return getMessage();
    }
}
