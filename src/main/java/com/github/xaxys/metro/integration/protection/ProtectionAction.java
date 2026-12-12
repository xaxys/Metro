package com.github.xaxys.metro.integration.protection;

/**
 * Region-protected actions evaluated by {@link ProtectionService}.
 */
public enum ProtectionAction {

    /** Creating a Metro station, platform, router, gate, or signal sign. */
    CREATE("integration.protection.denied-create", true),

    /** Destroying a Metro sign or its supporting block. */
    DESTROY("integration.protection.denied-destroy", true),

    /** Interacting with a Metro sign (selecting destination, spawning/riding a cart). */
    USE("integration.protection.denied-use", false),

    /** Entering a destination or region boundary (Residence move / WorldGuard entry). */
    ENTER_REGION("integration.protection.denied-destination", false);

    private final String deniedMessageKey;
    private final boolean failClosedOnError;

    ProtectionAction(String deniedMessageKey, boolean failClosedOnError) {
        this.deniedMessageKey = deniedMessageKey;
        this.failClosedOnError = failClosedOnError;
    }

    /**
     * Localization key used when this action is denied by a protection hook.
     */
    public String deniedMessageKey() {
        return deniedMessageKey;
    }

    /**
     * Whether unexpected hook failures must deny this action rather than failing open.
     * Always {@code true} for {@link #CREATE} and {@link #DESTROY}.
     */
    public boolean failClosedOnError() {
        return failClosedOnError;
    }
}
