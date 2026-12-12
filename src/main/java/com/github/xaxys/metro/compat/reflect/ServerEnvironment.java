package com.github.xaxys.metro.compat.reflect;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import org.bukkit.Server;

/**
 * Immutable description of the running server: Minecraft version, server flavour (detected by class
 * presence, never by brand strings) and Java feature version.
 */
public final class ServerEnvironment {

    static final String[] PAPER_CLASSES = {
        "io.papermc.paper.configuration.Configuration",
        "io.papermc.paper.configuration.GlobalConfiguration",
        "com.destroystokyo.paper.PaperConfig",
    };
    static final String[] PURPUR_CLASSES = {
        "org.purpurmc.purpur.PurpurConfig",
        "net.pl3x.purpur.PurpurConfig",
    };
    static final String[] FOLIA_CLASSES = {
        "io.papermc.paper.threadedregions.RegionizedServer",
    };

    private final SemanticVersion minecraftVersion;
    private final String bukkitVersion;
    private final String serverVersion;
    private final String serverName;
    private final boolean paper;
    private final boolean purpur;
    private final boolean folia;
    private final int javaVersion;

    private ServerEnvironment(Builder builder) {
        this.minecraftVersion = builder.minecraftVersion;
        this.bukkitVersion = nullToEmpty(builder.bukkitVersion);
        this.serverVersion = nullToEmpty(builder.serverVersion);
        this.serverName = nullToEmpty(builder.serverName);
        this.paper = builder.paper || builder.purpur || builder.folia;
        this.purpur = builder.purpur;
        this.folia = builder.folia;
        this.javaVersion = builder.javaVersion;
    }

    /**
     * Detects the environment of a live server. Call on the main thread during enable.
     *
     * @param server the server
     * @return the environment
     */
    public static ServerEnvironment detect(Server server) {
        return detect(server.getBukkitVersion(), server.getVersion(), server.getName(), Reflect::hasClass,
                System.getProperty("java.specification.version"));
    }

    /**
     * Detects the environment from raw values (testable without a server).
     *
     * @param bukkitVersion {@code Server#getBukkitVersion()}
     * @param serverVersion {@code Server#getVersion()}
     * @param serverName {@code Server#getName()}
     * @param classPresent class presence probe
     * @param javaSpecVersion {@code java.specification.version} system property
     * @return the environment
     */
    public static ServerEnvironment detect(String bukkitVersion, String serverVersion, String serverName,
            Predicate<String> classPresent, String javaSpecVersion) {
        Objects.requireNonNull(classPresent, "classPresent");
        return builder()
                .minecraftVersion(SemanticVersion.detectMinecraft(bukkitVersion, serverVersion).orElse(null))
                .bukkitVersion(bukkitVersion)
                .serverVersion(serverVersion)
                .serverName(serverName)
                .paper(anyPresent(classPresent, PAPER_CLASSES))
                .purpur(anyPresent(classPresent, PURPUR_CLASSES))
                .folia(anyPresent(classPresent, FOLIA_CLASSES))
                .javaVersion(parseJavaVersion(javaSpecVersion))
                .build();
    }

    /**
     * Parses {@code java.specification.version}: {@code 1.8} -> 8, {@code 17} -> 17.
     *
     * @param spec property value, may be null
     * @return feature version, 0 when unknown
     */
    public static int parseJavaVersion(String spec) {
        Optional<SemanticVersion> parsed = SemanticVersion.parseLenient(spec);
        if (!parsed.isPresent()) {
            return 0;
        }
        SemanticVersion version = parsed.get();
        if (version.major() == 1) {
            return version.minor();
        }
        return version.major();
    }

    public static Builder builder() {
        return new Builder();
    }

    private static boolean anyPresent(Predicate<String> classPresent, String[] names) {
        for (String name : names) {
            if (classPresent.test(name)) {
                return true;
            }
        }
        return false;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /** @return the Minecraft version, empty when it could not be parsed */
    public Optional<SemanticVersion> minecraftVersion() {
        return Optional.ofNullable(minecraftVersion);
    }

    /**
     * @param range server version range
     * @return true when the Minecraft version is known and inside the range, or the range is "any"
     */
    public boolean isMinecraft(VersionRange range) {
        return range.contains(minecraftVersion);
    }

    public String bukkitVersion() {
        return bukkitVersion;
    }

    public String serverVersion() {
        return serverVersion;
    }

    public String serverName() {
        return serverName;
    }

    /** @return true for Paper and its forks (Purpur, Folia) */
    public boolean isPaper() {
        return paper;
    }

    public boolean isPurpur() {
        return purpur;
    }

    public boolean isFolia() {
        return folia;
    }

    /** @return Java feature version (8, 17, 21, 25 ...), 0 when unknown */
    public int javaVersion() {
        return javaVersion;
    }

    /** @return short flavour id: {@code folia}, {@code purpur}, {@code paper} or {@code spigot} */
    public String flavour() {
        if (folia) {
            return "folia";
        }
        if (purpur) {
            return "purpur";
        }
        if (paper) {
            return "paper";
        }
        return "spigot";
    }

    /** Builder, mainly for tests. */
    public static final class Builder {
        private SemanticVersion minecraftVersion;
        private String bukkitVersion;
        private String serverVersion;
        private String serverName;
        private boolean paper;
        private boolean purpur;
        private boolean folia;
        private int javaVersion;

        private Builder() {
        }

        public Builder minecraftVersion(SemanticVersion value) {
            this.minecraftVersion = value;
            return this;
        }

        public Builder bukkitVersion(String value) {
            this.bukkitVersion = value;
            return this;
        }

        public Builder serverVersion(String value) {
            this.serverVersion = value;
            return this;
        }

        public Builder serverName(String value) {
            this.serverName = value;
            return this;
        }

        public Builder paper(boolean value) {
            this.paper = value;
            return this;
        }

        public Builder purpur(boolean value) {
            this.purpur = value;
            return this;
        }

        public Builder folia(boolean value) {
            this.folia = value;
            return this;
        }

        public Builder javaVersion(int value) {
            this.javaVersion = value;
            return this;
        }

        public ServerEnvironment build() {
            return new ServerEnvironment(this);
        }
    }
}
