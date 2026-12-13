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
 * adapters for one plugin lifecycle across MC 1.11.2 through 26.x.
 */
public final class CompatLayer {

    private final ServerEnvironment environment;
    private final SelectionContext selectionContext;
    private final MethodHandleCache methodHandleCache;
    private final VersionedDispatcher<SignAccess> signAccessDispatcher;
    private final SignAccess signAccess;
    private final VersionedDispatcher<BlockAccess> blockAccessDispatcher;
    private final BlockAccess blockAccess;
    private final BlockCompat blocks;
    private final SoundCompat sounds;
    private final ChatCompat chat;
    private final LocaleCompat locale;

    private CompatLayer(
            ServerEnvironment environment,
            SelectionContext selectionContext,
            BlockCompat blocks,
            VersionedDispatcher<BlockAccess> blockAccessDispatcher,
            VersionedDispatcher<SignAccess> signAccessDispatcher) {
        this.environment = Objects.requireNonNull(environment, "environment");
        this.selectionContext = Objects.requireNonNull(selectionContext, "selectionContext");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.blockAccessDispatcher = Objects.requireNonNull(blockAccessDispatcher, "blockAccessDispatcher");
        this.signAccessDispatcher = Objects.requireNonNull(signAccessDispatcher, "signAccessDispatcher");
        this.methodHandleCache = new MethodHandleCache();
        this.blockAccess = this.blocks.blockAccess();
        this.signAccess = this.signAccessDispatcher.require(this.selectionContext);
        this.sounds = new SoundCompat(this.environment);
        this.chat = new ChatCompat(this.selectionContext);
        this.locale = new LocaleCompat(this.selectionContext);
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
        VersionedDispatcher<BlockAccess> blockDispatcher = BlockAccess.createDispatcher(server);
        BlockAccess blockAccess = blockDispatcher.require(context);
        BlockCompat blocks = BlockCompat.createDefault(blockAccess);
        return new CompatLayer(environment, context, blocks, blockDispatcher, SignAccess.createDispatcher());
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
        Objects.requireNonNull(blocks, "blocks");
        VersionedDispatcher<BlockAccess> blockDispatcher = BlockAccess.createDispatcher();
        blockDispatcher.resolve(selectionContext);
        return new CompatLayer(environment, selectionContext, blocks, blockDispatcher, SignAccess.createDispatcher());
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

    public VersionedDispatcher<BlockAccess> blockAccessDispatcher() {
        return blockAccessDispatcher;
    }

    public BlockAccess blockAccess() {
        return blockAccess;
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

    public LocaleCompat locale() {
        return locale;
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
                .dispatcher(blockAccessDispatcher)
                .dispatcher(signAccessDispatcher)
                .dispatcher(chat.actionBarDispatcher())
                .dispatcher(locale.dispatcher())
                .dispatchers(extraDispatchers)
                .signAccess(signAccess)
                .blockCompat(blocks)
                .build();
    }
}
