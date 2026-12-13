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
    private Inventory inventory;

    public MetroInventoryHolder(UUID ownerId, Map<Integer, PanelAction> slotActions) {
        this.ownerId = Objects.requireNonNull(ownerId, "ownerId");
        this.slotActions = slotActions == null || slotActions.isEmpty()
                ? Collections.<Integer, PanelAction>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<Integer, PanelAction>(slotActions));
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

    public Map<Integer, PanelAction> slotActions() {
        return slotActions;
    }
}
