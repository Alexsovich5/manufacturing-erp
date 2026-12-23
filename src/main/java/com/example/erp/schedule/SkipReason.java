package com.example.erp.schedule;

/**
 * Why the planner could not place an order.
 */
public enum SkipReason {
    /** The product has no routing, so the machine types and run times are unknown. */
    NO_ROUTING,
    /** For at least one routing step no operational machine of its machine type exists. */
    NO_MACHINE,
    /** At least one bill-of-materials line exceeds the remaining stock. */
    INSUFFICIENT_MATERIAL,
    /**
     * Machines of the right types exist, but a routing step cannot finish within the
     * planning limit ({@code schedule.max.days} after the horizon start), for example
     * because the queue is too long, shifts are too short for the setup, or downtime covers
     * the period.
     */
    NO_CAPACITY
}
