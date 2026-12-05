package com.example.erp.model;

import java.math.BigDecimal;

/**
 * Single-step routing for a product: the machine type it runs on, the minutes each unit
 * takes there, and whether the product must have a bill of materials before it can be
 * scheduled.
 *
 * <p>{@code bomRequired} is true unless the product is declared to consume no raw
 * materials. A product whose routing requires a bill of materials but has no BOM lines is
 * never scheduled ({@code NO_BOM}), because a missing BOM cannot be told apart from an
 * empty one and scheduling it would skip the stock check.
 */
public class Routing {

    private final String productId;
    private final String machineType;
    private final BigDecimal minutesPerUnit;
    private final boolean bomRequired;

    /** A routing whose product needs a bill of materials. */
    public Routing(String productId, String machineType, BigDecimal minutesPerUnit) {
        this(productId, machineType, minutesPerUnit, true);
    }

    public Routing(String productId, String machineType, BigDecimal minutesPerUnit,
            boolean bomRequired) {
        this.productId = productId;
        this.machineType = machineType;
        this.minutesPerUnit = minutesPerUnit;
        this.bomRequired = bomRequired;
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

    /** False only for a product declared to consume no raw materials. */
    public boolean isBomRequired() {
        return bomRequired;
    }
}
