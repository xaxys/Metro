package com.github.xaxys.metro.command;

import java.util.Collection;
import java.util.Locale;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import com.github.xaxys.metro.model.MetroLine;
import com.github.xaxys.metro.model.NameRules;

/**
 * Collision-safe permission evaluator for Metro commands and actions (spec 5).
 *
 * <p>Permission hierarchy:
 * <ul>
 *     <li>{@code metro.admin} grants every Metro action.</li>
 *     <li>Fixed global nodes: {@code metro.use}, {@code metro.info}, {@code metro.info.verbose},
 *     {@code metro.create}, {@code metro.destroy}, {@code metro.reload}, {@code metro.fare.free}.</li>
 *     <li>Line-scoped actions ({@link LineAction#SPEED}, {@link LineAction#MODE},
 *     {@link LineAction#UPDATE}, {@link LineAction#REMOVE}) follow the exact check order:
 *     {@code metro.admin} OR {@code metro.<action>} OR {@code metro.<action>.<lineName>} OR
 *     ({@code metro.own.<action>} AND {@code line.creatorUuid == player}).</li>
 * </ul>
 *
 * <p>Because line names cannot contain {@code .}, {@code *}, or spaces ({@link NameRules}),
 * {@code metro.<action>.<lineName>} is always 3 segments under a line-action namespace and can
 * never collide with {@code metro.create}, {@code metro.destroy}, {@code metro.own.<action>},
 * {@code metro.info.verbose}, or {@code metro.fare.free} - even if a line is named {@code create},
 * {@code destroy}, or {@code own}.
 */
public final class PermissionService {

    public static final String ADMIN = "metro.admin";
    public static final String USE = "metro.use";
    public static final String INFO = "metro.info";
    public static final String INFO_VERBOSE = "metro.info.verbose";
    public static final String CREATE = "metro.create";
    public static final String DESTROY = "metro.destroy";
    public static final String RELOAD = "metro.reload";
    public static final String FARE_FREE = "metro.fare.free";

    /**
     * Line-scoped administrative actions supporting global, per-line, and creator-owned nodes.
     */
    public enum LineAction {
        SPEED("speed"),
        MODE("mode"),
        UPDATE("update"),
        REMOVE("remove");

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
         * or {@code null} if {@code lineName} fails {@link NameRules#checkLineName(String)}.
         */
        public String lineNode(String lineName) {
            if (NameRules.checkLineName(lineName) != null) {
                return null;
            }
            return perLinePrefix + NameRules.lineKey(lineName);
        }

        /**
         * Case-preserved per-line permission node for exact-case test/provider compatibility,
         * or {@code null} if {@code lineName} fails {@link NameRules#checkLineName(String)}.
         */
        String rawLineNode(String lineName) {
            if (NameRules.checkLineName(lineName) != null) {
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

    public boolean canDestroy(CommandSender sender) {
        return has(sender, DESTROY);
    }

    public boolean canReload(CommandSender sender) {
        return has(sender, RELOAD);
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
     * line names so node injection is impossible).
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
     * Collision-safe check for a line-scoped action on {@code line}:
     * {@code metro.admin} OR {@code metro.<action>} OR {@code metro.<action>.<lineName>} OR
     * ({@code metro.own.<action>} AND {@code line.isCreator(player)}).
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
        if (hasPerLineNode(sender, action, line.name())) {
            return true;
        }
        if (sender instanceof Player) {
            Player player = (Player) sender;
            if (line.isCreator(player.getUniqueId()) && sender.hasPermission(action.ownNode())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns {@code true} if {@code sender} has global permission for {@code action}, or owns /
     * has per-line permission for at least one line in {@code lines}. Used to filter subcommand
     * visibility in tab completion.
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
     * Checks whether {@code sender} may view the mode or speed of {@code line}.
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
}
