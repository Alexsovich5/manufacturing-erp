package com.example.erp.model;

import java.math.BigDecimal;

/**
 * One step of a product's routing: the machine type it runs on, the setup minutes paid
 * when that machine last ran a different product, and the minutes each unit takes there.
 * Steps of one product run in {@code stepNo} order.
 */
public class Routing {

    private final String productId;
    private final int stepNo;
    private final String machineType;
    private final BigDecimal setupMinutes;
    private final BigDecimal minutesPerUnit;

    /** A single-step routing (step 1) without setup time. */
    public Routing(String productId, String machineType, BigDecimal minutesPerUnit) {
        this(productId, 1, machineType, BigDecimal.ZERO, minutesPerUnit);
    }

    public Routing(String productId, int stepNo, String machineType, BigDecimal setupMinutes,
            BigDecimal minutesPerUnit) {
        this.productId = productId;
        this.stepNo = stepNo;
        this.machineType = machineType;
        this.setupMinutes = setupMinutes;
        this.minutesPerUnit = minutesPerUnit;
    }

    public String getProductId() {
        return productId;
    }

    public int getStepNo() {
        return stepNo;
    }

    public String getMachineType() {
        return machineType;
    }

    public BigDecimal getSetupMinutes() {
        return setupMinutes;
    }

    public BigDecimal getMinutesPerUnit() {
        return minutesPerUnit;
    }
}
