package com.example.erp;

import java.util.Date;

/**
 * An open production order: what to make, how many, by when and on which machine type.
 */
public class ProductionOrder {

    private String orderId;
    private String productId;
    private int quantity;
    private int priority;
    private Date dueDate;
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

    public int getQuantity() {
        return quantity;
    }

    public void setQuantity(int quantity) {
        this.quantity = quantity;
    }

    public int getPriority() {
        return priority;
    }

    public void setPriority(int priority) {
        this.priority = priority;
    }

    public Date getDueDate() {
        return dueDate;
    }

    public void setDueDate(Date dueDate) {
        this.dueDate = dueDate;
    }

    public String getRequiredMachineType() {
        return requiredMachineType;
    }

    public void setRequiredMachineType(String requiredMachineType) {
        this.requiredMachineType = requiredMachineType;
    }
}
