package com.example.erp.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class AppConfigTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static final Map<String, String> NO_ENV = Collections.emptyMap();

    private Path write(String content) throws IOException {
        File f = tmp.newFile("app.properties");
        Files.write(f.toPath(), content.getBytes(StandardCharsets.UTF_8));
        return f.toPath();
    }

    @Test
    public void readsValuesFromFile() throws Exception {
        Path p = write("db.url=jdbc:h2:mem:x\nsap.client=100\nquality.check.threshold=95.5\n");
        AppConfig cfg = AppConfig.load(p, NO_ENV, new Properties());

        assertEquals("jdbc:h2:mem:x", cfg.get("db.url"));
        assertEquals(100, cfg.getInt("sap.client"));
        assertEquals(new BigDecimal("95.5"), cfg.getDecimal("quality.check.threshold"));
    }

    @Test
    public void systemPropertyOverridesFileValue() throws Exception {
        Path p = write("db.url=jdbc:h2:tcp://db:9092/erp;MODE=Oracle\nsap.system=DEV\n");
        Properties sys = new Properties();
        sys.setProperty("db.url", "jdbc:h2:tcp://db:9092/erp_it;MODE=Oracle");

        AppConfig cfg = AppConfig.load(p, NO_ENV, sys);

        assertEquals("jdbc:h2:tcp://db:9092/erp_it;MODE=Oracle", cfg.get("db.url"));
        assertEquals("DEV", cfg.get("sap.system"));
    }

    @Test
    public void systemPropertyAloneSuppliesKeyAbsentFromFile() throws Exception {
        Path p = write("sap.system=DEV\n");
        Properties sys = new Properties();
        sys.setProperty("sap.client", "200");

        assertEquals(200, AppConfig.load(p, NO_ENV, sys).getInt("sap.client"));
    }

    @Test
    public void substitutesEnvironmentPlaceholders() throws Exception {
        Path p = write("db.password=${DB_PASSWORD}\ndb.url=jdbc:h2:tcp://${DB_HOST}:9092/erp\n");
        Map<String, String> env = new HashMap<String, String>();
        env.put("DB_PASSWORD", "s3cret");
        env.put("DB_HOST", "db");

        AppConfig cfg = AppConfig.load(p, env, new Properties());

        assertEquals("s3cret", cfg.get("db.password"));
        assertEquals("jdbc:h2:tcp://db:9092/erp", cfg.get("db.url"));
    }

    @Test
    public void unsetEnvironmentPlaceholderBecomesEmptyString() throws Exception {
        Path p = write("db.password=${DB_PASSWORD}\n");

        assertEquals("", AppConfig.load(p, NO_ENV, new Properties()).get("db.password"));
    }

    @Test
    public void placeholdersInSystemPropertiesAreResolvedToo() throws Exception {
        Path p = write("db.username=erp_user\n");
        Properties sys = new Properties();
        sys.setProperty("db.username", "${ERP_USER}");
        Map<String, String> env = Collections.singletonMap("ERP_USER", "ops");

        assertEquals("ops", AppConfig.load(p, env, sys).get("db.username"));
    }

    @Test
    public void missingRequiredKeyThrowsConfigException() throws Exception {
        Path p = write("db.url=jdbc:h2:mem:x\n");
        AppConfig cfg = AppConfig.load(p, NO_ENV, new Properties());
        try {
            cfg.get("db.username");
            fail("expected ConfigException");
        } catch (ConfigException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("db.username"));
        }
    }

    @Test
    public void defaultIsUsedOnlyWhenKeyMissing() throws Exception {
        Path p = write("sap.system=DEV\n");
        AppConfig cfg = AppConfig.load(p, NO_ENV, new Properties());

        assertEquals("DEV", cfg.get("sap.system", "PRD"));
        assertEquals("fake", cfg.get("sap.gateway", "fake"));
    }

    @Test
    public void nonNumericValueThrowsConfigException() throws Exception {
        Path p = write("sap.client=abc\nquality.check.threshold=high\n");
        AppConfig cfg = AppConfig.load(p, NO_ENV, new Properties());
        try {
            cfg.getInt("sap.client");
            fail("expected ConfigException for int");
        } catch (ConfigException e) {
            assertTrue(e.getMessage().contains("sap.client"));
        }
        try {
            cfg.getDecimal("quality.check.threshold");
            fail("expected ConfigException for decimal");
        } catch (ConfigException e) {
            assertTrue(e.getMessage().contains("quality.check.threshold"));
        }
    }

    @Test
    public void missingFileThrowsConfigException() {
        try {
            AppConfig.load(Paths.get(tmp.getRoot().getPath(), "nope.properties"), NO_ENV, new Properties());
            fail("expected ConfigException");
        } catch (ConfigException e) {
            assertTrue(e.getMessage().contains("nope.properties"));
        }
    }

    @Test
    public void shippedConfigFileHasTheSpecifiedKeys() throws Exception {
        Map<String, String> env = Collections.singletonMap("DB_PASSWORD", "pw");
        AppConfig cfg = AppConfig.load(Paths.get("config/application.properties"), env, new Properties());

        assertEquals("jdbc:h2:tcp://db:9092/erp;MODE=Oracle", cfg.get("db.url"));
        assertEquals("erp_user", cfg.get("db.username"));
        assertEquals("pw", cfg.get("db.password"));
        assertEquals("fake", cfg.get("sap.gateway"));
        assertEquals("classpath:sap-fixtures", cfg.get("sap.fixture.dir"));
        assertEquals("100", cfg.get("sap.client"));
        assertEquals("DEV", cfg.get("sap.system"));
        assertEquals(new BigDecimal("95"), cfg.getDecimal("quality.check.threshold"));
        assertEquals("UTC", cfg.get("schedule.timezone"));
        assertEquals(90, cfg.getInt("schedule.max.days"));
        assertEquals("absent", cfg.get("db.driver", "absent"));
        assertEquals("absent", cfg.get("sap.host", "absent"));
        assertEquals("absent", cfg.get("scheduler.interval.minutes", "absent"));
    }

    @Test
    public void intWithDefaultFallsBackOnlyWhenTheKeyIsMissing() throws Exception {
        Properties overrides = new Properties();
        overrides.setProperty("schedule.max.days", "14");
        AppConfig cfg = AppConfig.load(Paths.get("config/application.properties"),
                Collections.<String, String>emptyMap(), overrides);

        assertEquals(14, cfg.getInt("schedule.max.days", 90));
        assertEquals(7, cfg.getInt("no.such.key", 7));
        overrides.setProperty("schedule.max.days", "soon");
        try {
            AppConfig.load(Paths.get("config/application.properties"), Collections.<String, String>emptyMap(),
                    overrides).getInt("schedule.max.days", 90);
            fail("expected ConfigException");
        } catch (ConfigException e) {
            assertTrue(e.getMessage().contains("schedule.max.days"));
        }
    }
}
