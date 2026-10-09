package com.example.erp.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RedactionTest {

    private static final String SECRET = "S3NTINEL-pw";

    @Test
    public void urlWithoutCredentialsIsUnchanged() {
        assertEquals("jdbc:h2:tcp://db:9092/erp;MODE=Oracle",
                Redaction.url("jdbc:h2:tcp://db:9092/erp;MODE=Oracle"));
    }

    @Test
    public void oracleThinUserPasswordIsMasked() {
        String r = Redaction.url("jdbc:oracle:thin:erp_user/" + SECRET + "@db:1521/XE");
        assertFalse(r, r.contains(SECRET));
        assertEquals("jdbc:oracle:thin:<redacted>@db:1521/XE", r);
    }

    @Test
    public void userInfoIsMasked() {
        String r = Redaction.url("jdbc:postgresql://erp_user:" + SECRET + "@db:5432/erp");
        assertEquals("jdbc:postgresql://<redacted>@db:5432/erp", r);
    }

    @Test
    public void passwordPropertiesAreMaskedWhateverTheirCase() {
        String r = Redaction.url("jdbc:h2:mem:x;MODE=Oracle;PASSWORD=" + SECRET + ";TRACE_LEVEL_FILE=0");
        assertEquals("jdbc:h2:mem:x;MODE=Oracle;PASSWORD=<redacted>;TRACE_LEVEL_FILE=0", r);
        r = Redaction.url("jdbc:x://db/erp?user=u&password=" + SECRET + "&ssl=true");
        assertEquals("jdbc:x://db/erp?user=u&password=<redacted>&ssl=true", r);
        r = Redaction.url("jdbc:x://db;pwd=" + SECRET);
        assertEquals("jdbc:x://db;pwd=<redacted>", r);
    }

    @Test
    public void scrubRemovesEverySecretAndCredentialsInText() {
        String text = "No suitable driver found for jdbc:oracle:thin:erp_user/" + SECRET + "@db:1521/XE"
                + " (password " + SECRET + ")";
        String r = Redaction.scrub(text, SECRET, "");
        assertFalse(r, r.contains(SECRET));
        assertTrue(r, r.startsWith("No suitable driver found for jdbc:oracle:thin:<redacted>@db"));
    }

    @Test
    public void scrubIgnoresEmptyAndNullSecrets() {
        assertEquals("plain text", Redaction.scrub("plain text", "", null));
        assertNull(Redaction.scrub(null, SECRET));
    }
}
