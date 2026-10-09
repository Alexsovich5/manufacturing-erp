package com.example.erp.model;

import java.util.Date;

/**
 * One inspection of a production order, stored in {@code quality_checks}. The result is
 * {@link #PASS} or {@link #FAIL}; {@code checkId} and {@code checkedAt} are filled when the
 * row is read back from the database.
 */
public class QualityCheck {

    public static final String PASS = "PASS";
    public static final String FAIL = "FAIL";

    private long checkId;
    private String orderId;
    private String inspectorId;
    private String checkType;
    private String result;
    private int defectsFound;
    private String notes;
    private Date checkedAt;

    public long getCheckId() {
        return checkId;
    }

    public void setCheckId(long checkId) {
        this.checkId = checkId;
    }

    public String getOrderId() {
        return orderId;
    }

    public void setOrderId(String orderId) {
        this.orderId = orderId;
    }

    public String getInspectorId() {
        return inspectorId;
    }

    public void setInspectorId(String inspectorId) {
        this.inspectorId = inspectorId;
    }

    public String getCheckType() {
        return checkType;
    }

    public void setCheckType(String checkType) {
        this.checkType = checkType;
    }

    public String getResult() {
        return result;
    }

    public void setResult(String result) {
        this.result = result;
    }

    public int getDefectsFound() {
        return defectsFound;
    }

    public void setDefectsFound(int defectsFound) {
        this.defectsFound = defectsFound;
    }

    public String getNotes() {
        return notes;
    }

    public void setNotes(String notes) {
        this.notes = notes;
    }

    public Date getCheckedAt() {
        return checkedAt == null ? null : new Date(checkedAt.getTime());
    }

    public void setCheckedAt(Date checkedAt) {
        this.checkedAt = checkedAt == null ? null : new Date(checkedAt.getTime());
    }
}
