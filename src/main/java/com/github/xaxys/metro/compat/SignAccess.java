package com.github.xaxys.metro.compat;

import com.github.xaxys.metro.compat.reflect.VersionedDispatcher;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.event.Listener;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.plugin.Plugin;

/**
 * Version-independent access to Bukkit sign operations across MC 1.13 through 26.x.
 *
 * <p>On MC 1.20+ this binds to {@code ModernSignAccess} (compiled in the {@code v1_20} source set)
 * after probing for {@code org.bukkit.block.sign.Side}. On older servers it falls back to
 * {@link LegacySignAccess}.
 */
public interface SignAccess {

    int LINE_COUNT = 4;
    String MODERN_CLASS = "com.github.xaxys.metro.compat.v1_20.ModernSignAccess";
    String MODERN_SIDE_CLASS = "org.bukkit.block.sign.Side";
    String MODERN_OPEN_EVENT_CLASS = "org.bukkit.event.player.PlayerSignOpenEvent";

    /** Sign face edited or read. */
    enum Side {
        FRONT,
        BACK
    }

    /** Allocation-free block position predicate for sign protection callbacks. */
    @FunctionalInterface
    interface PositionPredicate {
        boolean test(UUID worldId, int x, int y, int z);
    }

    /**
     * Reads all four lines from the front side of a sign.
     *
     * @param sign sign block state
     * @return a new array of length {@value #LINE_COUNT} with non-null strings
     */
    String[] getFrontLines(Sign sign);

    /**
     * Reads one line ({@code 0..3}) from the front side of a sign.
     *
     * @param sign sign block state
     * @param index line index ({@code 0..3})
     * @return line text, never null
     */
    String getFrontLine(Sign sign, int index);

    /**
     * Sets one line ({@code 0..3}) on the front side of a sign snapshot.
     * Callers must invoke {@link Sign#update()} after finishing edits.
     *
     * @param sign sign block state
     * @param index line index ({@code 0..3})
     * @param line text to write, null treated as empty string
     */
    void setFrontLine(Sign sign, int index, String line);

    /**
     * Sets all four front lines of a sign snapshot.
     * Callers must invoke {@link Sign#update()} after finishing edits.
     *
     * @param sign sign block state
     * @param lines lines to write (missing or null entries become empty strings)
     */
    default void setFrontLines(Sign sign, String[] lines) {
        Objects.requireNonNull(sign, "sign");
        for (int i = 0; i < LINE_COUNT; i++) {
            String text = (lines != null && i < lines.length && lines[i] != null) ? lines[i] : "";
            setFrontLine(sign, i, text);
        }
    }

    /**
     * Returns whether the sign is waxed (cannot be edited in-game). Always {@code false} before 1.20.
     *
     * @param sign sign block state
     * @return true if waxed
     */
    boolean isWaxed(Sign sign);

    /**
     * Sets the waxed state of a sign snapshot. No-op before 1.20.
     * Callers must invoke {@link Sign#update()} after finishing edits.
     *
     * @param sign sign block state
     * @param waxed desired waxed state
     */
    void setWaxed(Sign sign, boolean waxed);

    /** @return true on MC 1.20+ where signs support waxing and dual sides */
    boolean supportsWaxing();

    /**
     * Returns which side of the sign is being edited in a {@link SignChangeEvent}.
     * Always {@link Side#FRONT} before 1.20.
     *
     * @param event sign change event
     * @return the edited side
     */
    Side getEditedSide(SignChangeEvent event);

    /**
     * On MC 1.20+, registers a listener that cancels {@code PlayerSignOpenEvent} whenever
     * {@code protectedSign} matches the sign block being opened. No-op (returns empty) before 1.20.
     *
     * @param plugin owning plugin
     * @param protectedSign predicate returning true for plugin-managed sign blocks
     * @return the registered listener, or empty before 1.20
     */
    Optional<Listener> registerSignOpenProtector(Plugin plugin, Predicate<Block> protectedSign);

    /**
     * Convenience overload taking an allocation-free world-and-coordinates predicate.
     *
     * @param plugin owning plugin
     * @param protectedPosition predicate returning true for protected sign coordinates
     * @return the registered listener, or empty before 1.20
     */
    default Optional<Listener> registerSignOpenProtector(Plugin plugin, PositionPredicate protectedPosition) {
        Objects.requireNonNull(protectedPosition, "protectedPosition");
        return registerSignOpenProtector(plugin, block ->
                block != null && protectedPosition.test(
                        block.getWorld().getUID(), block.getX(), block.getY(), block.getZ()));
    }

    /**
     * Builds the {@link VersionedDispatcher} selecting between 1.20+ and legacy sign adapters.
     *
     * @return a new dispatcher
     */
    static VersionedDispatcher<SignAccess> createDispatcher() {
        return VersionedDispatcher.<SignAccess>builder("sign-access")
                .candidate("modern-v1_20")
                .requireClass(MODERN_SIDE_CLASS)
                .requireClass(MODERN_OPEN_EVENT_CLASS)
                .implementationClass(MODERN_CLASS, SignAccess.class)
                .add()
                .fallback("legacy-v1_13", LegacySignAccess::new)
                .build();
    }
}
