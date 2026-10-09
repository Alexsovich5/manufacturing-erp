package com.example.erp.sap;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Maps the simplified SAP system status of a production order to the local order status.
 */
public final class SapStatus {

    private static final Map<String, String> TO_LOCAL;

    static {
        Map<String, String> m = new HashMap<>();
        m.put("CRTD", "OPEN");
        m.put("REL", "OPEN");
        m.put("PCNF", "IN_PROGRESS");
        m.put("CNF", "COMPLETED");
        m.put("TECO", "COMPLETED");
        TO_LOCAL = Collections.unmodifiableMap(m);
    }

    private SapStatus() {
    }

    /**
     * Local status for an SAP system status: CRTD/REL to OPEN, PCNF to IN_PROGRESS,
     * CNF/TECO to COMPLETED.
     *
     * @throws IllegalArgumentException for any other status
     */
    public static String toLocal(String sapStatus) {
        String local = sapStatus == null ? null : TO_LOCAL.get(sapStatus.trim());
        if (local == null) {
            throw new IllegalArgumentException("Unknown SAP system status '" + sapStatus
                    + "'; expected one of CRTD, REL, PCNF, CNF, TECO");
        }
        return local;
    }
}
