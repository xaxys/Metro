package com.github.xaxys.metro.compat;

import com.github.xaxys.metro.compat.reflect.BukkitSelectionContext;
import com.github.xaxys.metro.compat.reflect.MethodHandleCache;
import com.github.xaxys.metro.compat.reflect.SelectionContext;
import com.github.xaxys.metro.compat.reflect.ServerEnvironment;
import com.github.xaxys.metro.compat.reflect.VersionedDispatcher;
import java.util.Collection;
import java.util.Collections;
import java.util.Objects;
import org.bukkit.Server;

/**
 * Immutable facade grouping the server environment, reflection utilities and resolved Bukkit
 * adapters for one plugin lifecycle.
 */
public final class CompatLayer {

    private final ServerEnvironment environment;
    private final SelectionContext selectionContext;
    private final MethodHandleCache methodHandleCache;
    private final VersionedDispatcher<SignAccess> signAccessDispatcher;
    private final SignAccess signAccess;
    private final BlockCompat blocks;
    private final SoundCompat sounds;
    private final ChatCompat chat;

    private CompatLayer(ServerEnvironment environment, SelectionContext selectionContext,
            BlockCompat blocks, VersionedDispatcher<SignAccess> signAccessDispatcher) {
        this.environment = Objects.requireNonNull(environment, "environment");
        this.selectionContext = Objects.requireNonNull(selectionContext, "selectionContext");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.signAccessDispatcher = Objects.requireNonNull(signAccessDispatcher, "signAccessDispatcher");
        this.methodHandleCache = new MethodHandleCache();
        this.signAccess = this.signAccessDispatcher.require(this.selectionContext);
        this.sounds = new SoundCompat();
        this.chat = new ChatCompat(this.selectionContext);
    }

    /**
     * Detects the live server environment and resolves all built-in compatibility adapters.
     *
     * @param server live Bukkit server
     * @return initialized compatibility layer
     */
    public static CompatLayer initialize(Server server) {
        Objects.requireNonNull(server, "server");
        ServerEnvironment environment = ServerEnvironment.detect(server);
        SelectionContext context = new BukkitSelectionContext(environment, server.getPluginManager());
        return initialize(environment, context, BlockCompat.createDefault());
    }

    /**
     * Testable factory taking explicit environment, selection context and block table.
     *
     * @param environment server environment
     * @param selectionContext selection context
     * @param blocks block compatibility helper
     * @return initialized compatibility layer
     */
    public static CompatLayer initialize(ServerEnvironment environment, SelectionContext selectionContext,
            BlockCompat blocks) {
        return new CompatLayer(environment, selectionContext, blocks, SignAccess.createDispatcher());
    }

    public ServerEnvironment environment() {
        return environment;
    }

    public SelectionContext selectionContext() {
        return selectionContext;
    }

    public MethodHandleCache methodHandleCache() {
        return methodHandleCache;
    }

    public VersionedDispatcher<SignAccess> signAccessDispatcher() {
        return signAccessDispatcher;
    }

    public SignAccess signAccess() {
        return signAccess;
    }

    public BlockCompat blocks() {
        return blocks;
    }

    public SoundCompat sounds() {
        return sounds;
    }

    public ChatCompat chat() {
        return chat;
    }

    /** Builds a {@link CompatReport} for the built-in adapters. */
    public CompatReport report() {
        return report(Collections.<VersionedDispatcher<?>>emptyList());
    }

    /**
     * Builds a {@link CompatReport} including extra dispatchers (for example third-party plugin
     * hooks such as Residence, WorldGuard or CoreProtect).
     *
     * @param extraDispatchers additional dispatchers to include, may be null or empty
     * @return ordered key/value report
     */
    public CompatReport report(Collection<? extends VersionedDispatcher<?>> extraDispatchers) {
        return CompatReport.builder()
                .environment(environment)
                .dispatcher(signAccessDispatcher)
                .dispatcher(chat.actionBarDispatcher())
                .dispatchers(extraDispatchers)
                .signAccess(signAccess)
                .blockCompat(blocks)
                .build();
    }
}
