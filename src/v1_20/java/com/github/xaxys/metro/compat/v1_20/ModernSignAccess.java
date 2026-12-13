package com.github.xaxys.metro.compat.v1_20;

import com.github.xaxys.metro.compat.SignAccess;
import com.github.xaxys.metro.compat.reflect.Reflect;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.SignSide;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.player.PlayerSignOpenEvent;
import org.bukkit.plugin.Plugin;

/**
 * {@link SignAccess} implementation for MC 1.20 through 26.x using {@link SignSide},
 * {@link org.bukkit.block.sign.Side}, waxing and {@link PlayerSignOpenEvent}.
 *
 * <p>Compiled in the {@code v1_20} source set and loaded reflectively only after capability probing.
 */
public final class ModernSignAccess implements SignAccess {

    @Override
    public String[] getFrontLines(Sign sign) {
        Objects.requireNonNull(sign, "sign");
        String[] raw = sign.getSide(org.bukkit.block.sign.Side.FRONT).getLines();
        String[] copy = new String[LINE_COUNT];
        for (int i = 0; i < LINE_COUNT; i++) {
            copy[i] = (raw != null && i < raw.length && raw[i] != null) ? raw[i] : "";
        }
        return copy;
    }

    @Override
    public String getFrontLine(Sign sign, int index) {
        Objects.requireNonNull(sign, "sign");
        String line = sign.getSide(org.bukkit.block.sign.Side.FRONT).getLine(index);
        return line == null ? "" : line;
    }

    @Override
    public void setFrontLine(Sign sign, int index, String line) {
        Objects.requireNonNull(sign, "sign");
        SignSide front = sign.getSide(org.bukkit.block.sign.Side.FRONT);
        front.setLine(index, line == null ? "" : line);
    }

    @Override
    public void setFrontLines(Sign sign, String[] lines) {
        Objects.requireNonNull(sign, "sign");
        SignSide front = sign.getSide(org.bukkit.block.sign.Side.FRONT);
        for (int i = 0; i < LINE_COUNT; i++) {
            String text = (lines != null && i < lines.length && lines[i] != null) ? lines[i] : "";
            front.setLine(i, text);
        }
    }

    @Override
    public boolean isWaxed(Sign sign) {
        Objects.requireNonNull(sign, "sign");
        return sign.isWaxed();
    }

    @Override
    public void setWaxed(Sign sign, boolean waxed) {
        Objects.requireNonNull(sign, "sign");
        sign.setWaxed(waxed);
    }

    @Override
    public boolean supportsWaxing() {
        return true;
    }

    @Override
    public Side getEditedSide(SignChangeEvent event) {
        Objects.requireNonNull(event, "event");
        return event.getSide() == org.bukkit.block.sign.Side.BACK ? Side.BACK : Side.FRONT;
    }

    @Override
    public Optional<Listener> registerSignOpenProtector(Plugin plugin, Predicate<Block> protectedSign) {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(protectedSign, "protectedSign");
        if (!Reflect.hasClass(MODERN_OPEN_EVENT_CLASS)) {
            return Optional.empty();
        }
        try {
            Listener listener = new SignOpenProtector(protectedSign);
            plugin.getServer().getPluginManager().registerEvents(listener, plugin);
            return Optional.of(listener);
        } catch (LinkageError absent) {
            return Optional.empty();
        }
    }

    public static final class SignOpenProtector implements Listener {

        private final Predicate<Block> protectedSign;

        private SignOpenProtector(Predicate<Block> protectedSign) {
            this.protectedSign = protectedSign;
        }

        @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
        public void onPlayerSignOpen(PlayerSignOpenEvent event) {
            Sign sign = event.getSign();
            if (sign != null && protectedSign.test(sign.getBlock())) {
                event.setCancelled(true);
            }
        }
    }
}
