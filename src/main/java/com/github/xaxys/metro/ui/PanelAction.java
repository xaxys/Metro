package com.github.xaxys.metro.ui;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable semantic user action emitted by any {@link MetroGuiBackend} and validated/executed by
 * {@link MetroPanelController}.
 */
public final class PanelAction {

    /** Semantic action types across all Metro panel screens. */
    public enum Type {
        OPEN_BROWSER,
        OPEN_DETAIL,
        CYCLE_MODE,
        ADJUST_SPEED,
        ADJUST_FARE,
        RESET_FARE,
        TOGGLE_PUBLIC,
        APPLY_DETAIL_FORM,
        REFRESH_SIGNS,
        OPEN_STATIONS,
        OPEN_MANAGERS,
        ADD_MANAGER_UUID,
        ADD_MANAGER_TEXT,
        REMOVE_MANAGER,
        REQUEST_REMOVE_LINE,
        CONFIRM_REMOVE_LINE,
        CLOSE
    }

    private final Type type;
    private final UUID lineId;
    private final UUID targetPlayerId;
    private final String textValue;
    private final boolean flag;
    private final int page;
    private final int returnPage;
    private final double delta;
    private final Map<String, Object> formValues;

    private PanelAction(
            Type type,
            UUID lineId,
            UUID targetPlayerId,
            String textValue,
            boolean flag,
            int page,
            int returnPage,
            double delta,
            Map<String, Object> formValues) {
        this.type = Objects.requireNonNull(type, "type");
        this.lineId = lineId;
        this.targetPlayerId = targetPlayerId;
        this.textValue = textValue;
        this.flag = flag;
        this.page = Math.max(0, page);
        this.returnPage = Math.max(0, returnPage);
        this.delta = delta;
        if (formValues == null || formValues.isEmpty()) {
            this.formValues = Collections.emptyMap();
        } else {
            this.formValues = Collections.unmodifiableMap(new LinkedHashMap<String, Object>(formValues));
        }
    }

    public static PanelAction openBrowser(boolean manageableOnly, int page) {
        return new PanelAction(Type.OPEN_BROWSER, null, null, null, manageableOnly, page, 0, 0.0, null);
    }

    public static PanelAction openDetail(UUID lineId, boolean returnManageableOnly, int returnPage) {
        return new PanelAction(
                Type.OPEN_DETAIL,
                Objects.requireNonNull(lineId, "lineId"),
                null,
                null,
                returnManageableOnly,
                0,
                returnPage,
                0.0,
                null);
    }

    public static PanelAction cycleMode(UUID lineId, boolean returnManageableOnly, int returnPage) {
        return new PanelAction(
                Type.CYCLE_MODE,
                Objects.requireNonNull(lineId, "lineId"),
                null,
                null,
                returnManageableOnly,
                0,
                returnPage,
                0.0,
                null);
    }

    public static PanelAction adjustSpeed(UUID lineId, double delta, boolean returnManageableOnly, int returnPage) {
        return new PanelAction(
                Type.ADJUST_SPEED,
                Objects.requireNonNull(lineId, "lineId"),
                null,
                null,
                returnManageableOnly,
                0,
                returnPage,
                delta,
                null);
    }

    public static PanelAction adjustFare(UUID lineId, double delta, boolean returnManageableOnly, int returnPage) {
        return new PanelAction(
                Type.ADJUST_FARE,
                Objects.requireNonNull(lineId, "lineId"),
                null,
                null,
                returnManageableOnly,
                0,
                returnPage,
                delta,
                null);
    }

    public static PanelAction resetFare(UUID lineId, boolean returnManageableOnly, int returnPage) {
        return new PanelAction(
                Type.RESET_FARE,
                Objects.requireNonNull(lineId, "lineId"),
                null,
                null,
                returnManageableOnly,
                0,
                returnPage,
                0.0,
                null);
    }

    public static PanelAction togglePublic(UUID lineId, boolean returnManageableOnly, int returnPage) {
        return new PanelAction(
                Type.TOGGLE_PUBLIC,
                Objects.requireNonNull(lineId, "lineId"),
                null,
                null,
                returnManageableOnly,
                0,
                returnPage,
                0.0,
                null);
    }

    public static PanelAction applyDetailForm(
            UUID lineId,
            boolean returnManageableOnly,
            int returnPage,
            Map<String, Object> formValues) {
        return new PanelAction(
                Type.APPLY_DETAIL_FORM,
                Objects.requireNonNull(lineId, "lineId"),
                null,
                null,
                returnManageableOnly,
                0,
                returnPage,
                0.0,
                formValues);
    }

    public static PanelAction refreshSigns(UUID lineId, boolean returnManageableOnly, int returnPage) {
        return new PanelAction(
                Type.REFRESH_SIGNS,
                Objects.requireNonNull(lineId, "lineId"),
                null,
                null,
                returnManageableOnly,
                0,
                returnPage,
                0.0,
                null);
    }

    public static PanelAction openStations(UUID lineId, int page, boolean returnManageableOnly, int returnPage) {
        return new PanelAction(
                Type.OPEN_STATIONS,
                Objects.requireNonNull(lineId, "lineId"),
                null,
                null,
                returnManageableOnly,
                page,
                returnPage,
                0.0,
                null);
    }

    public static PanelAction openManagers(UUID lineId, int page, boolean returnManageableOnly, int returnPage) {
        return new PanelAction(
                Type.OPEN_MANAGERS,
                Objects.requireNonNull(lineId, "lineId"),
                null,
                null,
                returnManageableOnly,
                page,
                returnPage,
                0.0,
                null);
    }

    public static PanelAction addManagerUuid(
            UUID lineId,
            UUID targetPlayerId,
            String targetName,
            int managersPage,
            boolean returnManageableOnly,
            int returnPage) {
        return new PanelAction(
                Type.ADD_MANAGER_UUID,
                Objects.requireNonNull(lineId, "lineId"),
                Objects.requireNonNull(targetPlayerId, "targetPlayerId"),
                targetName,
                returnManageableOnly,
                managersPage,
                returnPage,
                0.0,
                null);
    }

    public static PanelAction addManagerText(
            UUID lineId,
            int managersPage,
            boolean returnManageableOnly,
            int returnPage,
            Map<String, Object> formValues) {
        return new PanelAction(
                Type.ADD_MANAGER_TEXT,
                Objects.requireNonNull(lineId, "lineId"),
                null,
                null,
                returnManageableOnly,
                managersPage,
                returnPage,
                0.0,
                formValues);
    }

    public static PanelAction removeManager(
            UUID lineId,
            UUID targetPlayerId,
            String targetName,
            int managersPage,
            boolean returnManageableOnly,
            int returnPage) {
        return new PanelAction(
                Type.REMOVE_MANAGER,
                Objects.requireNonNull(lineId, "lineId"),
                Objects.requireNonNull(targetPlayerId, "targetPlayerId"),
                targetName,
                returnManageableOnly,
                managersPage,
                returnPage,
                0.0,
                null);
    }

    public static PanelAction requestRemoveLine(UUID lineId, boolean returnManageableOnly, int returnPage) {
        return new PanelAction(
                Type.REQUEST_REMOVE_LINE,
                Objects.requireNonNull(lineId, "lineId"),
                null,
                null,
                returnManageableOnly,
                0,
                returnPage,
                0.0,
                null);
    }

    public static PanelAction confirmRemoveLine(UUID lineId, boolean returnManageableOnly, int returnPage) {
        return new PanelAction(
                Type.CONFIRM_REMOVE_LINE,
                Objects.requireNonNull(lineId, "lineId"),
                null,
                null,
                returnManageableOnly,
                0,
                returnPage,
                0.0,
                null);
    }

    public static PanelAction close() {
        return new PanelAction(Type.CLOSE, null, null, null, false, 0, 0, 0.0, null);
    }

    public PanelAction withFormValues(Map<String, Object> values) {
        return new PanelAction(type, lineId, targetPlayerId, textValue, flag, page, returnPage, delta, values);
    }

    public Type type() {
        return type;
    }

    public UUID lineId() {
        return lineId;
    }

    public UUID targetPlayerId() {
        return targetPlayerId;
    }

    public String textValue() {
        return textValue;
    }

    public boolean flag() {
        return flag;
    }

    public int page() {
        return page;
    }

    public int returnPage() {
        return returnPage;
    }

    public double delta() {
        return delta;
    }

    public Map<String, Object> formValues() {
        return formValues;
    }
}
