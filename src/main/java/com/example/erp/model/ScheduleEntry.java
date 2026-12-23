package com.example.erp.model;

import java.util.Date;

/**
 * One contiguous stretch of machine time for an order: a SETUP or RUN segment of one
 * routing step on one machine. A step that pauses at a shift end or for downtime has one
 * RUN entry per working stretch.
 */
public class ScheduleEntry {

    public static final String SETUP = "SETUP";
    public static final String RUN = "RUN";

    private String orderId;
    private String machineId;
    private int stepNo = 1;
    private String segmentType = RUN;
    private Date startTime;
    private Date endTime;
    private String status;

    public String getOrderId() {
        return orderId;
    }

    public void setOrderId(String orderId) {
        this.orderId = orderId;
    }

    public String getMachineId() {
        return machineId;
    }

    public void setMachineId(String machineId) {
        this.machineId = machineId;
    }

    public Date getStartTime() {
        return startTime;
    }

    public void setStartTime(Date startTime) {
        this.startTime = startTime;
    }

    public Date getEndTime() {
        return endTime;
    }

    public void setEndTime(Date endTime) {
        this.endTime = endTime;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public int getStepNo() {
        return stepNo;
    }

    public void setStepNo(int stepNo) {
        this.stepNo = stepNo;
    }

    /** {@link #SETUP} or {@link #RUN}. */
    public String getSegmentType() {
        return segmentType;
    }

    public void setSegmentType(String segmentType) {
        this.segmentType = segmentType;
    }
}
