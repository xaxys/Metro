package com.github.xaxys.metro.storage.bitcask;

import java.io.IOException;

/**
 * Thrown when a Bitcask WAL file header is invalid or uses a newer unsupported format version.
 */
public final class BitcaskFormatException extends IOException {

    private static final long serialVersionUID = 1L;

    public BitcaskFormatException(String errorKey) {
        super(errorKey);
    }
}
