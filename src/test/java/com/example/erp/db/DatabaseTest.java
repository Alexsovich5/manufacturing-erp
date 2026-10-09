package com.example.erp.db;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collections;
import java.util.Properties;
import java.util.UUID;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.example.erp.config.AppConfig;
import com.example.erp.config.ConfigException;

public class DatabaseTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private AppConfig config(String content) throws Exception {
        File f = tmp.newFile();
        Files.write(f.toPath(), content.getBytes(StandardCharsets.UTF_8));
        return AppConfig.load(f.toPath(), Collections.singletonMap("DB_PASSWORD", "pw"), new Properties());
    }

    @Test
    public void opensConnectionFromConfigWithAutocommitOff() throws Exception {
        String name = UUID.randomUUID().toString();
        AppConfig cfg = config("db.url=jdbc:h2:mem:" + name + ";MODE=Oracle\n"
                + "db.username=erp_user\ndb.password=${DB_PASSWORD}\n");

        Connection c = new Database(cfg).open();
        try {
            assertFalse(c.getAutoCommit());
            assertEquals("ERP_USER", c.getMetaData().getUserName().toUpperCase());
            ResultSet rs = c.createStatement().executeQuery("SELECT 1 FROM dual");
            assertTrue(rs.next());
            assertEquals(1, rs.getInt(1));
        } finally {
            c.close();
        }
    }

    @Test
    public void changesAreNotVisibleToOtherConnectionsUntilCommitted() throws Exception {
        String name = UUID.randomUUID().toString();
        AppConfig cfg = config("db.url=jdbc:h2:mem:" + name + ";MODE=Oracle;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=100\n"
                + "db.username=erp_user\ndb.password=${DB_PASSWORD}\n");
        Database db = new Database(cfg);

        Connection writer = db.open();
        Connection reader = db.open();
        try {
            writer.createStatement().execute("CREATE TABLE t (id NUMBER(10))");
            writer.commit();
            writer.createStatement().execute("INSERT INTO t VALUES (1)");
            writer.rollback();
            ResultSet rs = reader.createStatement().executeQuery("SELECT COUNT(*) FROM t");
            rs.next();
            assertEquals(0, rs.getInt(1));
        } finally {
            writer.createStatement().execute("SHUTDOWN");
            writer.close();
            reader.close();
        }
    }

    @Test
    public void connectionErrorCarriesNoCredentials() throws Exception {
        String secret = "S3NTINEL-pw";
        AppConfig cfg = config("db.url=jdbc:oracle:thin:erp_user/" + secret + "@db:1521/XE\n"
                + "db.username=erp_user\ndb.password=" + secret + "\n");
        try {
            new Database(cfg).open();
            fail("expected SQLException");
        } catch (SQLException e) {
            for (Throwable t = e; t != null; t = t.getCause()) {
                assertFalse(String.valueOf(t), String.valueOf(t).contains(secret));
            }
            assertTrue(e.getMessage(), e.getMessage().contains("jdbc:oracle:thin:<redacted>@db:1521/XE"));
        }
    }

    @Test
    public void wrongPasswordKeepsVendorErrorCode() throws Exception {
        String name = UUID.randomUUID().toString();
        String url = "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1";
        Connection owner = java.sql.DriverManager.getConnection(url, "erp_user", "right");
        try {
            AppConfig cfg = config("db.url=" + url + "\ndb.username=erp_user\ndb.password=Xq7-bad-pw\n");
            new Database(cfg).open();
            fail("expected SQLException");
        } catch (SQLException e) {
            assertEquals(28000, e.getErrorCode());
            assertFalse(e.getMessage(), e.getMessage().contains("Xq7-bad-pw"));
        } finally {
            owner.createStatement().execute("SHUTDOWN");
            owner.close();
        }
    }

    @Test
    public void missingUrlIsAConfigError() throws Exception {
        AppConfig cfg = config("db.username=erp_user\ndb.password=x\n");
        try {
            new Database(cfg).open();
            fail("expected ConfigException");
        } catch (ConfigException e) {
            assertTrue(e.getMessage().contains("db.url"));
        }
    }
}
