package com.github.xaxys.metro.ui;

import org.bukkit.entity.Player;

/**
 * Callback implemented by {@link MetroPanelController} to receive semantic {@link PanelAction}s
 * from any {@link MetroGuiBackend}.
 */
@FunctionalInterface
public interface PanelActionDispatcher {

    void dispatch(Player player, PanelAction action);
}
