package com.github.xaxys.metro.i18n;

import java.util.Arrays;
import java.util.Objects;

/**
 * A message key plus its positional arguments, rendered later by {@link MessageService}.
 *
 * <p>Use it to carry user-facing or log text through code that has no access to the
 * service (deferred warnings, operation reports, exception payloads).</p>
 */
public final class LocalizedMessage {

    private static final Object[] NO_ARGS = new Object[0];

    private final String key;
    private final Object[] args;

    private LocalizedMessage(String key, Object[] args) {
        this.key = Objects.requireNonNull(key, "key");
        this.args = args == null || args.length == 0 ? NO_ARGS : args.clone();
    }

    public static LocalizedMessage of(String key, Object... args) {
        return new LocalizedMessage(key, args);
    }

    public String key() {
        return key;
    }

    public Object[] args() {
        return args.clone();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof LocalizedMessage)) {
            return false;
        }
        LocalizedMessage other = (LocalizedMessage) o;
        return key.equals(other.key) && Arrays.equals(args, other.args);
    }

    @Override
    public int hashCode() {
        return 31 * key.hashCode() + Arrays.hashCode(args);
    }

    @Override
    public String toString() {
        return key + Arrays.toString(args);
    }
}
