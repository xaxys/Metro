package com.github.xaxys.metro.command;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Supplier;

import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import com.github.xaxys.metro.config.FareConfig;
import com.github.xaxys.metro.config.MetroConfig;
import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.NameRules;
import com.github.xaxys.metro.service.ProtectionGateway;

/**
 * Collision-safe permission and line-ownership evaluator for Metro commands, listeners, and UI
 * (spec 5 + franchise ownership).
 *
 * <p>Permission hierarchy:
 * <ul>
 *     <li>{@code metro.admin} grants every Metro action.</li>
 *     <li>Fixed global nodes: {@code metro.use}, {@code metro.info}, {@code metro.info.verbose},
 *     {@code metro.create}, {@code metro.create.free}, {@code metro.destroy},
 *     {@code metro.line.edit.any}, {@code metro.reload}, {@code metro.fare.free}.</li>
 *     <li>Line-edit access on an existing {@link MetroLine} passes if ANY of:
 *     {@code metro.admin}, {@code metro.line.edit.any}, {@code metro.edit.<lineName>},
 *     line creator ({@link MetroLine#isCreator}), line manager ({@link MetroLine#isManager}),
 *     or Residence delegation ({@link ProtectionGateway#hasLineAdminDelegation}).</li>
 *     <li>Line-scoped actions ({@link LineAction#SPEED}, {@link LineAction#MODE},
 *     {@link LineAction#UPDATE}, {@link LineAction#REMOVE}, {@link LineAction#FARE},
 *     {@link LineAction#TRUST}) check {@code metro.admin}, global {@code metro.<action>},
 *     per-line {@code metro.<action>.<lineName>} or {@code metro.edit.<lineName>}, and
 *     creator/manager/Residence-delegated ownership rules.</li>
 * </ul>
 *
 * <p>Because line names cannot contain {@code .}, {@code *}, or spaces ({@link NameRules}),
 * {@code metro.<action>.<lineName>} is always 3 segments under a line-action namespace. To prevent
 * {@code metro.fare.free} (free ride pass) from ever colliding with per-line fare management on a
 * line named {@code free}, {@link LineAction#FARE} explicitly excludes {@code "free"} from its
 * per-line node mapping.</p>
 */
public final class PermissionService {

    public static final String ADMIN = "metro.admin";
    public static final String USE = "metro.use";
    public static final String INFO = "metro.info";
    public static final String INFO_VERBOSE = "metro.info.verbose";
    public static final String CREATE = "metro.create";
    public static final String CREATE_FREE = "metro.create.free";
    public static final String DESTROY = "metro.destroy";
    public static final String LINE_EDIT_ANY = "metro.line.edit.any";
    public static final String CONFIG = "metro.config";
    public static final String RELOAD = "metro.reload";
    public static final String FARE = "metro.fare";
    public static final String OWN_FARE = "metro.own.fare";
    public static final String FARE_FREE = "metro.fare.free";
    public static final String TRUST = "metro.trust";
    public static final String OWN_TRUST = "metro.own.trust";
    public static final String OWNER = "metro.owner";
    public static final String OWN_OWNER = "metro.own.owner";
    public static final String PER_LINE_EDIT_PREFIX = "metro.edit.";

    private final Supplier<ProtectionGateway> protectionSupplier;
    private final Function<MetroLine, Location> anchorResolver;
    private final Supplier<MetroConfig> configSupplier;
    private final Supplier<Collection<MetroLine>> linesSupplier;

    public PermissionService() {
        this(null, null, null, null);
    }

    public PermissionService(
            Supplier<ProtectionGateway> protectionSupplier,
            Function<MetroLine, Location> anchorResolver,
            Supplier<MetroConfig> configSupplier) {
        this(protectionSupplier, anchorResolver, configSupplier, null);
    }

    public PermissionService(
            Supplier<ProtectionGateway> protectionSupplier,
            Function<MetroLine, Location> anchorResolver,
            Supplier<MetroConfig> configSupplier,
            Supplier<Collection<MetroLine>> linesSupplier) {
        this.protectionSupplier = protectionSupplier != null
                ? protectionSupplier
                : new Supplier<ProtectionGateway>() {
                    @Override
                    public ProtectionGateway get() {
                        return ProtectionGateway.ALLOW_ALL;
                    }
                };
        this.anchorResolver = anchorResolver != null
                ? anchorResolver
                : new Function<MetroLine, Location>() {
                    @Override
                    public Location apply(MetroLine line) {
                        return null;
                    }
                };
        this.configSupplier = configSupplier != null
                ? configSupplier
                : MetroConfig::defaults;
        this.linesSupplier = linesSupplier != null
                ? linesSupplier
                : new Supplier<Collection<MetroLine>>() {
                    @Override
                    public Collection<MetroLine> get() {
                        return Collections.emptyList();
                    }
                };
    }

    /**
     * Line-scoped administrative actions supporting global, per-line, and creator/manager nodes.
     */
    public enum LineAction {
        SPEED("speed"),
        MODE("mode"),
        UPDATE("update"),
        REMOVE("remove"),
        FARE("fare"),
        TRUST("trust"),
        OWNER("owner");

        private final String key;
        private final String globalNode;
        private final String ownNode;
        private final String perLinePrefix;

        LineAction(String key) {
            this.key = key;
            this.globalNode = "metro." + key;
            this.ownNode = "metro.own." + key;
            this.perLinePrefix = "metro." + key + ".";
        }

        public String key() {
            return key;
        }

        public String globalNode() {
            return globalNode;
        }

        public String ownNode() {
            return ownNode;
        }

        /**
         * Canonical lowercase per-line permission node ({@code metro.<action>.<lineName>}),
         * or {@code null} if {@code lineName} fails {@link NameRules#checkLineName(String)} or
         * collides with a reserved fixed permission node (such as {@code metro.fare.free}).
         */
        public String lineNode(String lineName) {
            if (NameRules.checkLineName(lineName) != null) {
                return null;
            }
            String canonicalKey = NameRules.lineKey(lineName);
            if (this == FARE && "free".equals(canonicalKey)) {
                return null;
            }
            return perLinePrefix + canonicalKey;
        }

        /**
         * Case-preserved per-line permission node for exact-case test/provider compatibility,
         * or {@code null} if {@code lineName} fails {@link NameRules#checkLineName(String)} or
         * collides with a reserved fixed permission node.
         */
        String rawLineNode(String lineName) {
            if (NameRules.checkLineName(lineName) != null) {
                return null;
            }
            if (this == FARE && "free".equals(NameRules.lineKey(lineName))) {
                return null;
            }
            return perLinePrefix + lineName;
        }
    }

    public boolean isAdmin(CommandSender sender) {
        return sender != null && sender.hasPermission(ADMIN);
    }

    public boolean has(CommandSender sender, String node) {
        if (sender == null || node == null || node.isEmpty()) {
            return false;
        }
        return sender.hasPermission(ADMIN) || sender.hasPermission(node);
    }

    public boolean canUse(CommandSender sender) {
        return has(sender, USE);
    }

    public boolean canInfo(CommandSender sender) {
        return has(sender, INFO);
    }

    public boolean canInfoVerbose(CommandSender sender) {
        return has(sender, INFO_VERBOSE);
    }

    public boolean canCreate(CommandSender sender) {
        return has(sender, CREATE);
    }

    public boolean hasFreeCreation(CommandSender sender) {
        return has(sender, CREATE_FREE);
    }

    public boolean canDestroy(CommandSender sender) {
        return has(sender, DESTROY);
    }

    public boolean canReload(CommandSender sender) {
        return has(sender, RELOAD);
    }

    public boolean canConfigureGlobal(CommandSender sender) {
        return has(sender, CONFIG);
    }

    public boolean hasFreeFare(CommandSender sender) {
        return has(sender, FARE_FREE);
    }

    /**
     * Checks global permission for a line-scoped action ({@code metro.admin} or
     * {@code metro.<action>}). Required for actions spanning all lines (such as
     * {@code /metro update} without a line name).
     */
    public boolean hasGlobal(CommandSender sender, LineAction action) {
        if (sender == null || action == null) {
            return false;
        }
        return sender.hasPermission(ADMIN) || sender.hasPermission(action.globalNode());
    }

    /**
     * Checks the per-line permission node {@code metro.<action>.<lineName>} (rejecting invalid
     * line names and reserved collisions such as {@code metro.fare.free}).
     */
    public boolean hasPerLineNode(CommandSender sender, LineAction action, String lineName) {
        if (sender == null || action == null || lineName == null) {
            return false;
        }
        String canonical = action.lineNode(lineName);
        if (canonical == null) {
            return false;
        }
        if (sender.hasPermission(canonical)) {
            return true;
        }
        String raw = action.rawLineNode(lineName);
        if (raw != null && !raw.equals(canonical)) {
            return sender.hasPermission(raw);
        }
        return false;
    }

    /**
     * Checks the unified per-line edit permission node {@code metro.edit.<lineName>}.
     */
    public boolean hasPerLineEditNode(CommandSender sender, String lineName) {
        if (sender == null || lineName == null || NameRules.checkLineName(lineName) != null) {
            return false;
        }
        String canonicalKey = NameRules.lineKey(lineName);
        if (sender.hasPermission(PER_LINE_EDIT_PREFIX + canonicalKey)) {
            return true;
        }
        if (!lineName.equals(canonicalKey)) {
            return sender.hasPermission(PER_LINE_EDIT_PREFIX + lineName);
        }
        return false;
    }

    /**
     * Checks whether Residence (or another protection provider) delegates line administration for
     * {@code line} to {@code sender} at the line's station-0 first-platform anchor location.
     */
    public boolean hasResidenceDelegation(CommandSender sender, MetroLine line) {
        if (!(sender instanceof Player) || line == null) {
            return false;
        }
        ProtectionGateway protection = protectionSupplier.get();
        if (protection == null) {
            return false;
        }
        Location anchor = anchorResolver.apply(line);
        if (anchor == null) {
            return false;
        }
        return protection.hasLineAdminDelegation((Player) sender, anchor);
    }

    /**
     * Returns {@code true} when {@code sender} is a player who created {@code line}, is listed in
     * {@link MetroLine#managers()}, or holds Residence line-admin delegation for {@code line}.
     */
    public boolean isLineStakeholder(CommandSender sender, MetroLine line) {
        if (!(sender instanceof Player) || line == null) {
            return false;
        }
        Player player = (Player) sender;
        return line.isCreator(player.getUniqueId())
                || line.isManager(player.getUniqueId())
                || hasResidenceDelegation(player, line);
    }

    /**
     * Checks whether {@code sender} may physically edit an existing {@code line} (place or break
     * stations, platforms, routers, gates, or signals on that line).
     */
    public boolean canEditLine(CommandSender sender, MetroLine line) {
        if (sender == null || line == null) {
            return false;
        }
        if (isAdmin(sender) || sender.hasPermission(LINE_EDIT_ANY)) {
            return true;
        }
        if (hasPerLineEditNode(sender, line.name())) {
            return true;
        }
        return isLineStakeholder(sender, line);
    }

    /**
     * Checks whether {@code sender} may configure per-line fares on {@code line}.
     */
    public boolean canConfigureFare(CommandSender sender, MetroLine line) {
        return can(sender, LineAction.FARE, line);
    }

    /**
     * Checks whether {@code sender} may add or remove trusted managers on {@code line}.
     */
    public boolean canManageTrust(CommandSender sender, MetroLine line) {
        return can(sender, LineAction.TRUST, line);
    }

    /**
     * Checks whether {@code sender} may transfer {@code line}'s creator to another player.
     *
     * <p>Trusted managers and Residence co-admins are strictly excluded so collaborators cannot
     * hijack ownership; allowed for global {@code metro.owner}/{@code metro.admin}, per-line
     * {@code metro.owner.<line>}/{@code metro.edit.<line>}, or the line's current creator holding
     * {@code metro.own.owner}.</p>
     */
    public boolean canTransferCreator(CommandSender sender, MetroLine line) {
        return can(sender, LineAction.OWNER, line);
    }

    /**
     * Checks whether {@code sender} may transfer {@code line}'s creator to {@code server}
     * (creatorless / public server line) or reassign a server line to a player.
     *
     * <p>Restricted to administrators holding global {@code metro.owner}/{@code metro.admin} or
     * per-line {@code metro.owner.<line>}/{@code metro.edit.<line>} so non-OP creators cannot
     * unilaterally convert lines into server-owned public lines.</p>
     */
    public boolean canTransferToServer(CommandSender sender, MetroLine line) {
        if (sender == null || line == null) {
            return false;
        }
        return hasGlobal(sender, LineAction.OWNER)
                || hasPerLineNode(sender, LineAction.OWNER, line.name())
                || hasPerLineEditNode(sender, line.name());
    }

    /**
     * Alias of {@link #can(CommandSender, LineAction, MetroLine)} for line-scoped actions.
     */
    public boolean canActOnLine(CommandSender sender, LineAction action, MetroLine line) {
        return can(sender, action, line);
    }

    /**
     * Collision-safe unified authorization check for a line-scoped action on {@code line}.
     */
    public boolean can(CommandSender sender, LineAction action, MetroLine line) {
        if (sender == null || action == null) {
            return false;
        }
        if (hasGlobal(sender, action)) {
            return true;
        }
        if (line == null) {
            return false;
        }
        if (hasPerLineNode(sender, action, line.name()) || hasPerLineEditNode(sender, line.name())) {
            return true;
        }
        if (sender instanceof Player) {
            Player player = (Player) sender;
            if (action == LineAction.FARE) {
                return isLineStakeholder(player, line) && hasOwnerPricingAccess(player);
            }
            if (action == LineAction.TRUST) {
                boolean ownerOrDelegated = line.isCreator(player.getUniqueId())
                        || hasResidenceDelegation(player, line);
                return ownerOrDelegated && player.hasPermission(action.ownNode());
            }
            if (action == LineAction.OWNER) {
                return line.isCreator(player.getUniqueId()) && player.hasPermission(action.ownNode());
            }
            return isLineStakeholder(player, line) && player.hasPermission(action.ownNode());
        }
        return false;
    }

    /**
     * Returns {@code true} if {@code sender} has any management or edit authority over {@code line}
     * (used for {@code /metro list own} and line management panels).
     */
    public boolean canManageLine(CommandSender sender, MetroLine line) {
        if (sender == null || line == null) {
            return false;
        }
        if (canEditLine(sender, line)) {
            return true;
        }
        for (LineAction action : LineAction.values()) {
            if (can(sender, action, line)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns {@code true} if {@code sender} can manage at least one line in the bound registry.
     */
    public boolean canManageAnyLine(CommandSender sender) {
        return canManageAnyLine(sender, linesSupplier.get());
    }

    /**
     * Returns {@code true} if {@code sender} can manage at least one line in {@code lines}.
     */
    public boolean canManageAnyLine(CommandSender sender, Collection<MetroLine> lines) {
        if (sender == null || lines == null || lines.isEmpty()) {
            return false;
        }
        for (MetroLine line : lines) {
            if (canManageLine(sender, line)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns all lines in the bound registry that {@code sender} can manage.
     */
    public List<MetroLine> getManageableLines(CommandSender sender) {
        return getManageableLines(sender, linesSupplier.get());
    }

    /**
     * Filters {@code lines} to those that {@code sender} can manage, preserving iteration order.
     */
    public List<MetroLine> getManageableLines(CommandSender sender, Collection<MetroLine> lines) {
        if (sender == null || lines == null || lines.isEmpty()) {
            return Collections.emptyList();
        }
        List<MetroLine> result = new ArrayList<MetroLine>();
        for (MetroLine line : lines) {
            if (canManageLine(sender, line)) {
                result.add(line);
            }
        }
        return result;
    }

    /**
     * Returns {@code true} if {@code sender} has global permission for {@code action}, or owns /
     * manages / has per-line permission for at least one line in {@code lines}. Used to filter
     * subcommand visibility in tab completion.
     */
    public boolean canActOnAnyLine(CommandSender sender, LineAction action, Collection<MetroLine> lines) {
        if (sender == null || action == null) {
            return false;
        }
        if (hasGlobal(sender, action)) {
            return true;
        }
        if (lines == null || lines.isEmpty()) {
            return false;
        }
        for (MetroLine line : lines) {
            if (can(sender, action, line)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Checks whether {@code sender} may view the mode, speed, or fare of {@code line}.
     */
    public boolean canViewLineConfig(CommandSender sender, LineAction action, MetroLine line) {
        return canInfo(sender) || can(sender, action, line);
    }

    /**
     * Normalizes a permission node to lowercase.
     */
    public static String normalizeNode(String node) {
        return node == null ? "" : node.toLowerCase(Locale.ROOT);
    }

    private boolean hasOwnerPricingAccess(Player player) {
        if (player.hasPermission(OWN_FARE)) {
            return true;
        }
        MetroConfig cfg = configSupplier.get();
        FareConfig fare = cfg != null ? cfg.fare() : FareConfig.defaults();
        if (!fare.allowOwnerPricing()) {
            return false;
        }
        return !(player.isPermissionSet(OWN_FARE) && !player.hasPermission(OWN_FARE));
    }
}
