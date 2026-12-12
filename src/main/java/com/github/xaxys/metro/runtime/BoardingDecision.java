package com.github.xaxys.metro.runtime;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

import com.github.xaxys.metro.i18n.LocalizedMessage;

/**
 * Result of a {@link BoardingGatekeeper} check before spawning a Metro cart.
 *
 * <p>When boarding is allowed and a refund callback is supplied (for example by a Phase-2 fare
 * service), {@link #refundOnce()} guarantees the callback runs at most once if spawning or
 * auto-boarding fails.</p>
 */
public final class BoardingDecision {

    private static final Runnable NO_OP = new Runnable() {
        @Override
        public void run() {
        }
    };

    private static final BoardingDecision ALLOWED_NO_REFUND = new BoardingDecision(true, null, NO_OP);
    private static final BoardingDecision DENIED_SILENT = new BoardingDecision(false, null, NO_OP);

    private final boolean allowed;
    private final LocalizedMessage denialMessage;
    private final Runnable refundCallback;
    private final AtomicBoolean refunded = new AtomicBoolean(false);

    private BoardingDecision(boolean allowed, LocalizedMessage denialMessage, Runnable refundCallback) {
        this.allowed = allowed;
        this.denialMessage = denialMessage;
        this.refundCallback = refundCallback == null ? NO_OP : refundCallback;
    }

    /** Allows boarding with no refund callback needed on spawn failure. */
    public static BoardingDecision allow() {
        return ALLOWED_NO_REFUND;
    }

    /**
     * Allows boarding with a rollback/refund callback to invoke if cart spawning or auto-boarding
     * subsequently fails.
     */
    public static BoardingDecision allow(Runnable refundCallback) {
        if (refundCallback == null) {
            return ALLOWED_NO_REFUND;
        }
        return new BoardingDecision(true, null, refundCallback);
    }

    /** Denies boarding when the gatekeeper has already notified the player directly. */
    public static BoardingDecision deny() {
        return DENIED_SILENT;
    }

    /** Denies boarding and asks {@link CartService} to send {@code denialMessage} to the player. */
    public static BoardingDecision deny(LocalizedMessage denialMessage) {
        Objects.requireNonNull(denialMessage, "denialMessage");
        return new BoardingDecision(false, denialMessage, NO_OP);
    }

    public boolean allowed() {
        return allowed;
    }

    /** Optional localized denial message to send to the player, or {@code null} if already handled. */
    public LocalizedMessage denialMessage() {
        return denialMessage;
    }

    /** Invokes the refund callback at most once. */
    public void refundOnce() {
        if (refunded.compareAndSet(false, true)) {
            refundCallback.run();
        }
    }
}
