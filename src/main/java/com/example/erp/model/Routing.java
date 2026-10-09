package com.example.erp.model;

import java.math.BigDecimal;

/**
 * Single-step routing for a product: the machine type it runs on and the minutes each
 * unit takes there.
 */
public class Routing {

    private final String productId;
    private final String machineType;
    private final BigDecimal minutesPerUnit;

    public Routing(String productId, String machineType, BigDecimal minutesPerUnit) {
        this.productId = productId;
        this.machineType = machineType;
        this.minutesPerUnit = minutesPerUnit;
    }

    public String getProductId() {
        return productId;
    }

    public String getMachineType() {
        return machineType;
    }

    public BigDecimal getMinutesPerUnit() {
        return minutesPerUnit;
    }
}
