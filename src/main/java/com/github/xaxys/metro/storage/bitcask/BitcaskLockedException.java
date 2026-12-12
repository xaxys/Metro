package com.github.xaxys.metro.storage.bitcask;

import java.io.IOException;

/**
 * Thrown when a Bitcask store lock is already held by another process or instance.
 */
public final class BitcaskLockedException extends IOException {

    private static final long serialVersionUID = 1L;

    public BitcaskLockedException(String errorKey) {
        super(errorKey);
    }
}
