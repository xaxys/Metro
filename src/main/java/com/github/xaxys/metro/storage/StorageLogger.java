package com.github.xaxys.metro.storage;

import com.github.xaxys.metro.i18n.MessageService;

import java.util.Objects;
import java.util.logging.Level;

/**
 * i18n-keyed logging sink used by storage components so all log output is routed through
 * {@link MessageService} without hardcoded strings.
 */
public interface StorageLogger {

    StorageLogger NOOP = new StorageLogger() {
        @Override
        public void log(Level level, String key, Object... args) {
        }

        @Override
        public void log(Level level, Throwable error, String key, Object... args) {
        }
    };

    void log(Level level, String key, Object... args);

    void log(Level level, Throwable error, String key, Object... args);

    default void info(String key, Object... args) {
        log(Level.INFO, key, args);
    }

    default void warn(String key, Object... args) {
        log(Level.WARNING, key, args);
    }

    default void warn(Throwable error, String key, Object... args) {
        log(Level.WARNING, error, key, args);
    }

    default void severe(String key, Object... args) {
        log(Level.SEVERE, key, args);
    }

    default void severe(Throwable error, String key, Object... args) {
        log(Level.SEVERE, error, key, args);
    }

    static StorageLogger of(final MessageService messages) {
        Objects.requireNonNull(messages, "messages");
        return new StorageLogger() {
            @Override
            public void log(Level level, String key, Object... args) {
                messages.log(level, key, args);
            }

            @Override
            public void log(Level level, Throwable error, String key, Object... args) {
                messages.log(level, error, key, args);
            }
        };
    }
}
