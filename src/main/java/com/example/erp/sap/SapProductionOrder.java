package com.example.erp.sap;

import java.util.Date;

/**
 * One SAP production order as read from AUFK (header) joined with AFKO (order data).
 * Field comments give the SAP column each value comes from.
 */
public class SapProductionOrder {

    private String orderNumber;     // AUFK-AUFNR
    private String plant;           // AUFK-WERKS
    private String orderType;       // AUFK-AUART
    private String systemStatus;    // simplified system status (CRTD, REL, PCNF, CNF, TECO)
    private String material;        // AFKO-PLNBEZ
    private int orderQuantity;      // AFKO-GAMNG
    private int confirmedYield;     // AFKO-IGMNG
    private Date scheduledStart;    // AFKO-GSTRP
    private Date scheduledFinish;   // AFKO-GLTRP

    public String getOrderNumber() {
        return orderNumber;
    }

    public void setOrderNumber(String orderNumber) {
        this.orderNumber = orderNumber;
    }

    public String getPlant() {
        return plant;
    }

    public void setPlant(String plant) {
        this.plant = plant;
    }

    public String getOrderType() {
        return orderType;
    }

    public void setOrderType(String orderType) {
        this.orderType = orderType;
    }

    public String getSystemStatus() {
        return systemStatus;
    }

    public void setSystemStatus(String systemStatus) {
        this.systemStatus = systemStatus;
    }

    public String getMaterial() {
        return material;
    }

    public void setMaterial(String material) {
        this.material = material;
    }

    public int getOrderQuantity() {
        return orderQuantity;
    }

    public void setOrderQuantity(int orderQuantity) {
        this.orderQuantity = orderQuantity;
    }

    public int getConfirmedYield() {
        return confirmedYield;
    }

    public void setConfirmedYield(int confirmedYield) {
        this.confirmedYield = confirmedYield;
    }

    public Date getScheduledStart() {
        return scheduledStart;
    }

    public void setScheduledStart(Date scheduledStart) {
        this.scheduledStart = scheduledStart;
    }

    public Date getScheduledFinish() {
        return scheduledFinish;
    }

    public void setScheduledFinish(Date scheduledFinish) {
        this.scheduledFinish = scheduledFinish;
    }
}
