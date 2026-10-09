package com.example.erp.model;

import java.math.BigDecimal;

/**
 * One bill-of-materials line: how much of a material one unit of a product consumes.
 */
public class BomLine {

    private final String productId;
    private final String materialId;
    private final BigDecimal qtyPerUnit;

    public BomLine(String productId, String materialId, BigDecimal qtyPerUnit) {
        this.productId = productId;
        this.materialId = materialId;
        this.qtyPerUnit = qtyPerUnit;
    }

    public String getProductId() {
        return productId;
    }

    public String getMaterialId() {
        return materialId;
    }

    public BigDecimal getQtyPerUnit() {
        return qtyPerUnit;
    }
}
