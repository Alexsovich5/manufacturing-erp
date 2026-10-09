package com.example.erp.model;

import java.util.Date;

/**
 * One ledger row of {@code inventory_movements}: RECEIPT, ISSUE, RESERVE or RELEASE of a
 * positive quantity, optionally tied to a production order.
 */
public class InventoryMovement {

    public static final String RECEIPT = "RECEIPT";
    public static final String ISSUE = "ISSUE";
    public static final String RESERVE = "RESERVE";
    public static final String RELEASE = "RELEASE";

    private final long movementId;
    private final String materialId;
    private final String movementType;
    private final int quantity;
    private final String orderId;
    private final Date createdAt;

    /** A movement not yet stored; the DAO assigns the id. */
    public InventoryMovement(String materialId, String movementType, int quantity, String orderId) {
        this(0L, materialId, movementType, quantity, orderId, null);
    }

    public InventoryMovement(long movementId, String materialId, String movementType, int quantity,
            String orderId, Date createdAt) {
        this.movementId = movementId;
        this.materialId = materialId;
        this.movementType = movementType;
        this.quantity = quantity;
        this.orderId = orderId;
        this.createdAt = createdAt == null ? null : new Date(createdAt.getTime());
    }

    public long getMovementId() {
        return movementId;
    }

    public String getMaterialId() {
        return materialId;
    }

    public String getMovementType() {
        return movementType;
    }

    public int getQuantity() {
        return quantity;
    }

    public String getOrderId() {
        return orderId;
    }

    public Date getCreatedAt() {
        return createdAt == null ? null : new Date(createdAt.getTime());
    }
}
