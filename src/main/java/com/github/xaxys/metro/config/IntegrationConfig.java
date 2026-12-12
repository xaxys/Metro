package com.github.xaxys.metro.config;

import java.util.Objects;

/**
 * Immutable third-party plugin integration settings from {@code config.yml}.
 */
public final class IntegrationConfig {

    public static final boolean DEFAULT_ENABLED = true;
    public static final boolean DEFAULT_CHECK_DESTINATION_MOVE = false;
    public static final boolean DEFAULT_GENERIC_EVENT_PROBE = false;
    public static final String DEFAULT_RESIDENCE_USE_FLAG = "metro-use";
    public static final String DEFAULT_RESIDENCE_BUILD_FLAG = "metro-build";
    public static final boolean DEFAULT_RESIDENCE_FALLBACK_NATIVE = true;
    public static final boolean DEFAULT_RESIDENCE_RESADMIN_BYPASS = true;
    public static final String DEFAULT_COREPROTECT_ACTOR = "#metro";
    public static final boolean DEFAULT_WORLDEDIT_PROTECT = false;

    private final boolean placeholderApiEnabled;
    private final boolean checkDestinationMove;
    private final boolean genericEventProbe;
    private final boolean residenceEnabled;
    private final String residenceUseFlag;
    private final String residenceBuildFlag;
    private final boolean residenceFallbackNativeFlags;
    private final boolean residenceAllowResadminBypass;
    private final boolean worldGuardEnabled;
    private final boolean griefPreventionEnabled;
    private final boolean townyEnabled;
    private final boolean landsEnabled;
    private final boolean plotSquaredEnabled;
    private final boolean coreProtectEnabled;
    private final String coreProtectActorName;
    private final boolean worldEditEnabled;
    private final boolean worldEditProtect;

    public IntegrationConfig(
            boolean placeholderApiEnabled,
            boolean checkDestinationMove,
            boolean genericEventProbe,
            boolean residenceEnabled,
            String residenceUseFlag,
            String residenceBuildFlag,
            boolean residenceFallbackNativeFlags,
            boolean residenceAllowResadminBypass,
            boolean worldGuardEnabled,
            boolean griefPreventionEnabled,
            boolean townyEnabled,
            boolean landsEnabled,
            boolean plotSquaredEnabled,
            boolean coreProtectEnabled,
            String coreProtectActorName,
            boolean worldEditEnabled,
            boolean worldEditProtect) {
        this.placeholderApiEnabled = placeholderApiEnabled;
        this.checkDestinationMove = checkDestinationMove;
        this.genericEventProbe = genericEventProbe;
        this.residenceEnabled = residenceEnabled;
        this.residenceUseFlag = Objects.requireNonNull(residenceUseFlag, "residenceUseFlag");
        this.residenceBuildFlag = Objects.requireNonNull(residenceBuildFlag, "residenceBuildFlag");
        this.residenceFallbackNativeFlags = residenceFallbackNativeFlags;
        this.residenceAllowResadminBypass = residenceAllowResadminBypass;
        this.worldGuardEnabled = worldGuardEnabled;
        this.griefPreventionEnabled = griefPreventionEnabled;
        this.townyEnabled = townyEnabled;
        this.landsEnabled = landsEnabled;
        this.plotSquaredEnabled = plotSquaredEnabled;
        this.coreProtectEnabled = coreProtectEnabled;
        this.coreProtectActorName = Objects.requireNonNull(coreProtectActorName, "coreProtectActorName");
        this.worldEditEnabled = worldEditEnabled;
        this.worldEditProtect = worldEditProtect;
    }

    public static IntegrationConfig defaults() {
        return new IntegrationConfig(
                DEFAULT_ENABLED,
                DEFAULT_CHECK_DESTINATION_MOVE,
                DEFAULT_GENERIC_EVENT_PROBE,
                DEFAULT_ENABLED,
                DEFAULT_RESIDENCE_USE_FLAG,
                DEFAULT_RESIDENCE_BUILD_FLAG,
                DEFAULT_RESIDENCE_FALLBACK_NATIVE,
                DEFAULT_RESIDENCE_RESADMIN_BYPASS,
                DEFAULT_ENABLED,
                DEFAULT_ENABLED,
                DEFAULT_ENABLED,
                DEFAULT_ENABLED,
                DEFAULT_ENABLED,
                DEFAULT_ENABLED,
                DEFAULT_COREPROTECT_ACTOR,
                DEFAULT_ENABLED,
                DEFAULT_WORLDEDIT_PROTECT);
    }

    public boolean placeholderApiEnabled() {
        return placeholderApiEnabled;
    }

    public boolean checkDestinationMove() {
        return checkDestinationMove;
    }

    public boolean genericEventProbe() {
        return genericEventProbe;
    }

    public boolean residenceEnabled() {
        return residenceEnabled;
    }

    public String residenceUseFlag() {
        return residenceUseFlag;
    }

    public String residenceBuildFlag() {
        return residenceBuildFlag;
    }

    public boolean residenceFallbackNativeFlags() {
        return residenceFallbackNativeFlags;
    }

    public boolean residenceAllowResadminBypass() {
        return residenceAllowResadminBypass;
    }

    public boolean worldGuardEnabled() {
        return worldGuardEnabled;
    }

    public boolean griefPreventionEnabled() {
        return griefPreventionEnabled;
    }

    public boolean townyEnabled() {
        return townyEnabled;
    }

    public boolean landsEnabled() {
        return landsEnabled;
    }

    public boolean plotSquaredEnabled() {
        return plotSquaredEnabled;
    }

    public boolean coreProtectEnabled() {
        return coreProtectEnabled;
    }

    public String coreProtectActorName() {
        return coreProtectActorName;
    }

    public boolean worldEditEnabled() {
        return worldEditEnabled;
    }

    public boolean worldEditProtect() {
        return worldEditProtect;
    }
}
