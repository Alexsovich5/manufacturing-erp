package com.example.erp.schedule;

/**
 * Why the planner could not place an order.
 */
public enum SkipReason {
    /** The product has no routing, so the machine type and run time are unknown. */
    NO_ROUTING,
    /** No operational machine of the routed machine type exists. */
    NO_MACHINE,
    /** At least one bill-of-materials line exceeds the remaining stock. */
    INSUFFICIENT_MATERIAL,
    /**
     * The product has a routing but no bill-of-materials lines, and its routing does not
     * declare it material-free ({@code bom_required = 'N'}), so its stock cannot be checked.
     */
    NO_BOM
}
