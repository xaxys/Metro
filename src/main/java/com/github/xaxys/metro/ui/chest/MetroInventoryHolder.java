package com.github.xaxys.metro.ui.chest;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import com.github.xaxys.metro.ui.PanelAction;

/**
 * Custom {@link InventoryHolder} tagging Metro Chest GUI inventories so click/drag listeners can
 * strictly cancel every interaction and bind slot clicks to semantic {@link PanelAction}s.
 */
public final class MetroInventoryHolder implements InventoryHolder {

    private final UUID ownerId;
    private final Map<Integer, PanelAction> slotActions;
    private final Map<Integer, PanelAction> rightClickActions;
    private final Map<Integer, PanelAction> shiftLeftActions;
    private final Map<Integer, PanelAction> shiftRightActions;
    private Inventory inventory;

    public MetroInventoryHolder(UUID ownerId, Map<Integer, PanelAction> slotActions) {
        this(ownerId, slotActions, null, null, null);
    }

    public MetroInventoryHolder(
            UUID ownerId,
            Map<Integer, PanelAction> slotActions,
            Map<Integer, PanelAction> rightClickActions,
            Map<Integer, PanelAction> shiftLeftActions,
            Map<Integer, PanelAction> shiftRightActions) {
        this.ownerId = Objects.requireNonNull(ownerId, "ownerId");
        this.slotActions = copyOrEmpty(slotActions);
        this.rightClickActions = copyOrEmpty(rightClickActions);
        this.shiftLeftActions = copyOrEmpty(shiftLeftActions);
        this.shiftRightActions = copyOrEmpty(shiftRightActions);
    }

    private static Map<Integer, PanelAction> copyOrEmpty(Map<Integer, PanelAction> source) {
        return source == null || source.isEmpty()
                ? Collections.<Integer, PanelAction>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<Integer, PanelAction>(source));
    }

    void bindInventory(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public UUID ownerId() {
        return ownerId;
    }

    public boolean isOwner(UUID playerId) {
        return playerId != null && ownerId.equals(playerId);
    }

    public PanelAction actionAt(int rawSlot) {
        return slotActions.get(Integer.valueOf(rawSlot));
    }

    /** Resolves the bound action for a click modifier, falling back cleanly to the primary click action. */
    public PanelAction actionAt(int rawSlot, boolean rightClick, boolean shiftClick) {
        Integer key = Integer.valueOf(rawSlot);
        if (shiftClick) {
            PanelAction specific = rightClick ? shiftRightActions.get(key) : shiftLeftActions.get(key);
            if (specific != null) {
                return specific;
            }
        }
        if (rightClick) {
            PanelAction right = rightClickActions.get(key);
            if (right != null) {
                return right;
            }
        }
        return slotActions.get(key);
    }

    public Map<Integer, PanelAction> slotActions() {
        return slotActions;
    }
}
