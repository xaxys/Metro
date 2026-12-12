package com.github.xaxys.metro.psd;

import java.util.Objects;

import org.bukkit.Server;
import org.bukkit.block.data.BlockData;

/**
 * Indirection for {@link Server#createBlockData(String)} so screen door crash restoration remains
 * deterministically testable without a live Bukkit server.
 */
@FunctionalInterface
public interface BlockDataParser {

    /** Parses a serialized Bukkit {@link BlockData} string. */
    BlockData parse(String data);

    /** Adapts a live Bukkit {@link Server}. */
    static BlockDataParser fromServer(final Server server) {
        Objects.requireNonNull(server, "server");
        return new BlockDataParser() {
            @Override
            public BlockData parse(String data) {
                return server.createBlockData(data);
            }
        };
    }
}
