package com.example.erp.model;

import java.util.Date;

/**
 * A production order: what to make, how many, by when and on which machine type.
 * New orders default to status OPEN, source LOCAL and priority 5, matching the
 * column defaults of {@code production_orders}.
 */
public class ProductionOrder {

    private String orderId;
    private String productId;
    private String plant;
    private int quantity;
    private int confirmedQty;
    private int priority = 5;
    private String status = "OPEN";
    private Date dueDate;
    private String source = "LOCAL";
    private String requiredMachineType;

    public String getOrderId() {
        return orderId;
    }

    public void setOrderId(String orderId) {
        this.orderId = orderId;
    }

    public String getProductId() {
        return productId;
    }

    public void setProductId(String productId) {
        this.productId = productId;
    }

    public String getPlant() {
        return plant;
    }

    public void setPlant(String plant) {
        this.plant = plant;
    }

    public int getQuantity() {
        return quantity;
    }

    public void setQuantity(int quantity) {
        this.quantity = quantity;
    }

    public int getConfirmedQty() {
        return confirmedQty;
    }

    public void setConfirmedQty(int confirmedQty) {
        this.confirmedQty = confirmedQty;
    }

    public int getPriority() {
        return priority;
    }

    public void setPriority(int priority) {
        this.priority = priority;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Date getDueDate() {
        return dueDate;
    }

    public void setDueDate(Date dueDate) {
        this.dueDate = dueDate;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    /** Machine type of the first step of the product routing; not stored on the order row. */
    public String getRequiredMachineType() {
        return requiredMachineType;
    }

    public void setRequiredMachineType(String requiredMachineType) {
        this.requiredMachineType = requiredMachineType;
    }
}
