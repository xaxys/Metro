package com.github.xaxys.metro.compat;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.event.Listener;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.plugin.Plugin;

/**
 * {@link SignAccess} implementation for MC 1.13 through 1.19 (single-sided signs, no waxing, no
 * {@code PlayerSignOpenEvent}).
 */
public final class LegacySignAccess implements SignAccess {

    @Override
    public String[] getFrontLines(Sign sign) {
        Objects.requireNonNull(sign, "sign");
        String[] raw = sign.getLines();
        String[] copy = new String[LINE_COUNT];
        for (int i = 0; i < LINE_COUNT; i++) {
            copy[i] = (raw != null && i < raw.length && raw[i] != null) ? raw[i] : "";
        }
        return copy;
    }

    @Override
    public String getFrontLine(Sign sign, int index) {
        Objects.requireNonNull(sign, "sign");
        String line = sign.getLine(index);
        return line == null ? "" : line;
    }

    @Override
    public void setFrontLine(Sign sign, int index, String line) {
        Objects.requireNonNull(sign, "sign");
        sign.setLine(index, line == null ? "" : line);
    }

    @Override
    public boolean isWaxed(Sign sign) {
        Objects.requireNonNull(sign, "sign");
        return false;
    }

    @Override
    public void setWaxed(Sign sign, boolean waxed) {
        Objects.requireNonNull(sign, "sign");
    }

    @Override
    public boolean supportsWaxing() {
        return false;
    }

    @Override
    public Side getEditedSide(SignChangeEvent event) {
        Objects.requireNonNull(event, "event");
        return Side.FRONT;
    }

    @Override
    public Optional<Listener> registerSignOpenProtector(Plugin plugin, Predicate<Block> protectedSign) {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(protectedSign, "protectedSign");
        return Optional.empty();
    }
}
