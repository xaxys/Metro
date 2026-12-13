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
    public static final String DEFAULT_RESIDENCE_ADMIN_FLAG = "metro-admin";
    public static final boolean DEFAULT_RESIDENCE_FALLBACK_NATIVE = true;
    public static final boolean DEFAULT_RESIDENCE_RESADMIN_BYPASS = true;
    public static final boolean DEFAULT_RESIDENCE_DELEGATE_LINE_MANAGEMENT = true;
    public static final String DEFAULT_COREPROTECT_ACTOR = "#metro";
    public static final boolean DEFAULT_WORLDEDIT_PROTECT = false;

    private final boolean placeholderApiEnabled;
    private final boolean checkDestinationMove;
    private final boolean genericEventProbe;
    private final ResidenceConfig residence;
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
        this(
                placeholderApiEnabled,
                checkDestinationMove,
                genericEventProbe,
                residenceEnabled,
                residenceUseFlag,
                residenceBuildFlag,
                DEFAULT_RESIDENCE_ADMIN_FLAG,
                residenceFallbackNativeFlags,
                residenceAllowResadminBypass,
                DEFAULT_RESIDENCE_DELEGATE_LINE_MANAGEMENT,
                worldGuardEnabled,
                griefPreventionEnabled,
                townyEnabled,
                landsEnabled,
                plotSquaredEnabled,
                coreProtectEnabled,
                coreProtectActorName,
                worldEditEnabled,
                worldEditProtect);
    }

    public IntegrationConfig(
            boolean placeholderApiEnabled,
            boolean checkDestinationMove,
            boolean genericEventProbe,
            boolean residenceEnabled,
            String residenceUseFlag,
            String residenceBuildFlag,
            String residenceAdminFlag,
            boolean residenceFallbackNativeFlags,
            boolean residenceAllowResadminBypass,
            boolean residenceDelegateLineManagement,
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
        this.residence = new ResidenceConfig(
                residenceEnabled,
                residenceUseFlag,
                residenceBuildFlag,
                residenceAdminFlag,
                residenceFallbackNativeFlags,
                residenceAllowResadminBypass,
                residenceDelegateLineManagement);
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
                DEFAULT_RESIDENCE_ADMIN_FLAG,
                DEFAULT_RESIDENCE_FALLBACK_NATIVE,
                DEFAULT_RESIDENCE_RESADMIN_BYPASS,
                DEFAULT_RESIDENCE_DELEGATE_LINE_MANAGEMENT,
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

    public ResidenceConfig residence() {
        return residence;
    }

    public boolean residenceEnabled() {
        return residence.enabled();
    }

    public String residenceUseFlag() {
        return residence.useFlag();
    }

    public String residenceBuildFlag() {
        return residence.buildFlag();
    }

    public String residenceAdminFlag() {
        return residence.adminFlag();
    }

    public boolean residenceFallbackNativeFlags() {
        return residence.fallbackNativeFlags();
    }

    public boolean residenceAllowResadminBypass() {
        return residence.allowResadminBypass();
    }

    public boolean residenceDelegateLineManagement() {
        return residence.delegateLineManagement();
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

    /** Immutable Residence-specific integration settings. */
    public static final class ResidenceConfig {

        private final boolean enabled;
        private final String useFlag;
        private final String buildFlag;
        private final String adminFlag;
        private final boolean fallbackNativeFlags;
        private final boolean allowResadminBypass;
        private final boolean delegateLineManagement;

        public ResidenceConfig(
                boolean enabled,
                String useFlag,
                String buildFlag,
                String adminFlag,
                boolean fallbackNativeFlags,
                boolean allowResadminBypass,
                boolean delegateLineManagement) {
            this.enabled = enabled;
            this.useFlag = Objects.requireNonNull(useFlag, "useFlag");
            this.buildFlag = Objects.requireNonNull(buildFlag, "buildFlag");
            this.adminFlag = Objects.requireNonNull(adminFlag, "adminFlag");
            this.fallbackNativeFlags = fallbackNativeFlags;
            this.allowResadminBypass = allowResadminBypass;
            this.delegateLineManagement = delegateLineManagement;
        }

        public boolean enabled() {
            return enabled;
        }

        public String useFlag() {
            return useFlag;
        }

        public String buildFlag() {
            return buildFlag;
        }

        public String adminFlag() {
            return adminFlag;
        }

        public boolean fallbackNativeFlags() {
            return fallbackNativeFlags;
        }

        public boolean allowResadminBypass() {
            return allowResadminBypass;
        }

        public boolean delegateLineManagement() {
            return delegateLineManagement;
        }
    }
}
