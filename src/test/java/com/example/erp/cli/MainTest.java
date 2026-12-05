package com.example.erp.cli;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.UUID;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class MainTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private String dbUrl;
    private File config;
    private Connection keepAlive;
    private String out;
    private String err;

    @Before
    public void setUp() throws Exception {
        dbUrl = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=Oracle;DB_CLOSE_DELAY=-1";
        config = tmp.newFile("application.properties");
        String props = "db.url=" + dbUrl + "\n"
                + "db.username=sa\n"
                + "db.password=\n"
                + "sap.fixture.dir=classpath:sap-fixtures\n"
                + "sap.system=DEV\n"
                + "sap.client=100\n"
                + "quality.check.threshold=95\n";
        Files.write(config.toPath(), props.getBytes(StandardCharsets.UTF_8));
        keepAlive = DriverManager.getConnection(dbUrl, "sa", "");
    }

    @After
    public void tearDown() throws SQLException {
        try (Statement st = keepAlive.createStatement()) {
            st.execute("SHUTDOWN");
        }
        keepAlive.close();
    }

    private int run(String... args) throws UnsupportedEncodingException {
        String[] full = new String[args.length + 2];
        full[0] = "-c";
        full[1] = config.getPath();
        System.arraycopy(args, 0, full, 2, args.length);
        return runRaw(full);
    }

    private int runRaw(String... args) throws UnsupportedEncodingException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        int code = new Main().run(args, new PrintStream(o, true, "UTF-8"), new PrintStream(e, true, "UTF-8"));
        out = new String(o.toByteArray(), StandardCharsets.UTF_8);
        err = new String(e.toByteArray(), StandardCharsets.UTF_8);
        return code;
    }

    private int queryInt(String sql) throws SQLException {
        try (Connection c = DriverManager.getConnection(dbUrl, "sa", "");
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            assertTrue("no row for " + sql, rs.next());
            return rs.getInt(1);
        }
    }

    private void prepare() throws IOException {
        assertEquals(err, 0, run("init-db"));
        assertEquals(err, 0, run("seed"));
    }

    @Test
    public void unknownCommandIsUsageError() throws Exception {
        assertEquals(1, run("frobnicate"));
        assertTrue(err, err.contains("Unknown command: frobnicate"));
        assertTrue(err, err.toLowerCase().contains("usage"));
    }

    @Test
    public void missingCommandIsUsageError() throws Exception {
        assertEquals(1, runRaw());
        assertTrue(err, err.toLowerCase().contains("usage"));
    }

    @Test
    public void missingRequiredOptionIsUsageError() throws Exception {
        prepare();
        assertEquals(1, run("schedule", "--to", "2017-03-31"));
        assertTrue(err, err.contains("from"));
    }

    @Test
    public void malformedDateIsUsageError() throws Exception {
        prepare();
        assertEquals(1, run("kpi", "--from", "01/03/2017", "--to", "2017-03-31"));
        assertTrue(err, err.contains("yyyy-MM-dd"));
    }

    @Test
    public void initDbThenSeedLoadsSampleData() throws Exception {
        assertEquals(err, 0, run("init-db"));
        assertEquals(0, queryInt("SELECT COUNT(*) FROM machines"));

        assertEquals(err, 0, run("seed"));
        assertEquals(4, queryInt("SELECT COUNT(*) FROM machines"));
        assertEquals(1, queryInt("SELECT COUNT(*) FROM machines WHERE status = 'MAINTENANCE'"));
        assertEquals(2, queryInt("SELECT COUNT(*) FROM machines WHERE machine_type = 'CNC' AND status = 'OPERATIONAL'"));
        assertEquals(1, queryInt("SELECT COUNT(*) FROM machines WHERE machine_type = 'PRESS' AND status = 'OPERATIONAL'"));
        assertEquals(3, queryInt("SELECT COUNT(*) FROM product_routing"));
        assertEquals(1, queryInt("SELECT COUNT(*) FROM material_inventory "
                + "WHERE quantity_available - quantity_reserved <= reorder_level"));
    }

    @Test
    public void seedTwiceIsDataError() throws Exception {
        prepare();
        assertEquals(2, run("seed"));
        assertEquals(4, queryInt("SELECT COUNT(*) FROM machines"));
    }

    @Test
    public void commandAgainstMissingSchemaIsDataError() throws Exception {
        assertEquals(2, run("inventory", "list"));
    }

    @Test
    public void initDbResetRunsTwiceAndClearsData() throws Exception {
        assertEquals(err, 0, run("init-db", "--reset"));
        assertEquals(err, 0, run("seed"));
        assertEquals(err, 0, run("init-db", "--reset"));
        assertEquals(0, queryInt("SELECT COUNT(*) FROM machines"));
        assertEquals(err, 0, run("init-db", "--reset"));
    }

    @Test
    public void importSapUpsertsOrdersOfPlant() throws Exception {
        prepare();
        assertEquals(err, 0, run("import-sap", "--plant", "1000", "--from", "2017-03-01", "--to", "2017-03-31"));
        assertTrue(out, out.contains("Imported 7 orders"));
        assertEquals(7, queryInt("SELECT COUNT(*) FROM production_orders WHERE source = 'SAP'"));
    }

    @Test
    public void schedulePrintsScheduledAndSkippedCounts() throws Exception {
        prepare();
        assertEquals(err, 0, run("import-sap", "--plant", "1000", "--from", "2017-03-01", "--to", "2017-03-31"));

        assertEquals(err, 0, run("schedule", "--from", "2017-03-01", "--to", "2017-03-31"));
        assertTrue(out, out.contains("Scheduled: 2"));
        assertTrue(out, out.contains("Skipped: 1"));
        assertTrue(out, out.contains("000001000106 INSUFFICIENT_MATERIAL"));
        assertEquals(2, queryInt("SELECT COUNT(*) FROM production_schedule"));
        assertEquals(2, queryInt("SELECT COUNT(*) FROM production_orders WHERE status = 'SCHEDULED'"));
    }

    @Test
    public void reimportAfterScheduleDoesNotScheduleOrReserveTwice() throws Exception {
        prepare();
        assertEquals(err, 0, run("import-sap", "--plant", "1000", "--from", "2017-03-01", "--to", "2017-03-31"));
        assertEquals(err, 0, run("schedule", "--from", "2017-03-01", "--to", "2017-03-31"));
        int reserved = queryInt("SELECT SUM(quantity_reserved) FROM material_inventory");
        int movements = queryInt("SELECT COUNT(*) FROM inventory_movements");

        assertEquals(err, 0, run("import-sap", "--plant", "1000", "--from", "2017-03-01", "--to", "2017-03-31"));
        assertEquals(err, 0, run("schedule", "--from", "2017-03-01", "--to", "2017-03-31"));

        assertTrue(out, out.contains("Scheduled: 0"));
        assertEquals(2, queryInt("SELECT COUNT(*) FROM production_schedule"));
        assertEquals(2, queryInt("SELECT COUNT(*) FROM production_orders WHERE status = 'SCHEDULED'"));
        assertEquals(reserved, queryInt("SELECT SUM(quantity_reserved) FROM material_inventory"));
        assertEquals(movements, queryInt("SELECT COUNT(*) FROM inventory_movements"));
    }

    @Test
    public void reimportWithChangedQuantityResizesScheduledOrder() throws Exception {
        File fixtures = tmp.newFolder("sap");
        for (String name : new String[] {"aufk.csv", "afko.csv"}) {
            try (InputStream in = getClass().getResourceAsStream("/sap-fixtures/" + name)) {
                Files.copy(in, new File(fixtures, name).toPath());
            }
        }
        String props = new String(Files.readAllBytes(config.toPath()), StandardCharsets.UTF_8)
                .replace("sap.fixture.dir=classpath:sap-fixtures", "sap.fixture.dir=" + fixtures.getPath());
        Files.write(config.toPath(), props.getBytes(StandardCharsets.UTF_8));
        prepare();
        assertEquals(err, 0, run("import-sap", "--plant", "1000", "--from", "2017-03-01", "--to", "2017-03-31"));
        assertEquals(err, 0, run("schedule", "--from", "2017-03-01", "--to", "2017-03-31"));
        // 000001000101: 500 x FG-100 needs 2 RM-STEEL per unit.
        assertEquals(1000, queryInt("SELECT quantity_reserved FROM material_inventory WHERE material_id = 'RM-STEEL'"));

        File afko = new File(fixtures, "afko.csv");
        String rows = new String(Files.readAllBytes(afko.toPath()), StandardCharsets.UTF_8)
                .replace("000001000101,FG-100,500,", "000001000101,FG-100,300,");
        Files.write(afko.toPath(), rows.getBytes(StandardCharsets.UTF_8));
        assertEquals(err, 0, run("import-sap", "--plant", "1000", "--from", "2017-03-01", "--to", "2017-03-31"));

        assertTrue(out, out.contains("000001000101 RESIZED"));
        assertEquals(600, queryInt("SELECT quantity_reserved FROM material_inventory WHERE material_id = 'RM-STEEL'"));
        assertEquals(2, queryInt("SELECT COUNT(*) FROM production_schedule"));
        // 300 units x 0.5 min = 150 min from the original start.
        assertEquals(150, queryInt("SELECT DATEDIFF('MINUTE', start_time, end_time) FROM production_schedule "
                + "WHERE order_id = '000001000101'"));
    }

    private static final String SENTINEL = "S3NTINEL-pw";

    private void writeConfig(String url, String password) throws IOException {
        String props = "db.url=" + url + "\n"
                + "db.username=sa\n"
                + "db.password=" + password + "\n"
                + "sap.fixture.dir=classpath:sap-fixtures\n"
                + "sap.system=DEV\n"
                + "sap.client=100\n"
                + "quality.check.threshold=95\n";
        Files.write(config.toPath(), props.getBytes(StandardCharsets.UTF_8));
    }

    private void assertFailsWithoutSecret(String url, String password) throws Exception {
        writeConfig(url, password);
        assertEquals(err, 2, run("inventory", "list"));
        assertTrue(err, err.startsWith("Error: "));
        assertTrue("password in stderr: " + err, !err.contains(SENTINEL));
        assertTrue("password in stdout: " + out, !out.contains(SENTINEL));
    }

    @Test
    public void wrongPasswordDoesNotRevealPassword() throws Exception {
        assertFailsWithoutSecret(dbUrl, SENTINEL);
    }

    @Test
    public void refusedConnectionDoesNotRevealPassword() throws Exception {
        assertFailsWithoutSecret("jdbc:h2:tcp://127.0.0.1:1/erp;MODE=Oracle", SENTINEL);
    }

    @Test
    public void credentialsInUnsupportedUrlAreNotPrinted() throws Exception {
        assertFailsWithoutSecret("jdbc:oracle:thin:erp_user/" + SENTINEL + "@db:1521/XE", SENTINEL);
        assertFailsWithoutSecret("jdbc:postgresql://erp_user:" + SENTINEL + "@db/erp", "");
        assertFailsWithoutSecret("jdbc:sqlserver://db;user=erp_user;password=" + SENTINEL, "");
    }

    @Test
    public void passwordPropertyInUrlIsNotPrinted() throws Exception {
        assertFailsWithoutSecret("jdbc:h2:mem:" + UUID.randomUUID() + ";PASSWORD=" + SENTINEL + ";BOGUS=1", "");
    }

    @Test
    public void inventoryReceiveCommits() throws Exception {
        prepare();
        int before = queryInt("SELECT quantity_available FROM material_inventory WHERE material_id = 'RM-STEEL'");
        assertEquals(err, 0, run("inventory", "receive", "RM-STEEL", "25"));
        assertEquals(before + 25,
                queryInt("SELECT quantity_available FROM material_inventory WHERE material_id = 'RM-STEEL'"));
    }

    @Test
    public void inventoryReceiveNegativeQuantityIsDataErrorAndCommitsNothing() throws Exception {
        prepare();
        int before = queryInt("SELECT quantity_available FROM material_inventory WHERE material_id = 'RM-STEEL'");
        int movements = queryInt("SELECT COUNT(*) FROM inventory_movements");

        assertEquals(2, run("inventory", "receive", "RM-STEEL", "-5"));
        assertTrue(err, err.contains("positive"));
        assertEquals(before,
                queryInt("SELECT quantity_available FROM material_inventory WHERE material_id = 'RM-STEEL'"));
        assertEquals(movements, queryInt("SELECT COUNT(*) FROM inventory_movements"));
    }

    @Test
    public void inventoryIssueOverAvailableRollsBack() throws Exception {
        prepare();
        int before = queryInt("SELECT quantity_available FROM material_inventory WHERE material_id = 'RM-PAINT'");
        assertEquals(2, run("inventory", "issue", "RM-PAINT", String.valueOf(before + 1)));
        assertEquals(before,
                queryInt("SELECT quantity_available FROM material_inventory WHERE material_id = 'RM-PAINT'"));
    }

    @Test
    public void inventoryBelowReorderListsShortMaterial() throws Exception {
        prepare();
        assertEquals(err, 0, run("inventory", "below-reorder"));
        assertTrue(out, out.contains("RM-PAINT"));
        assertTrue(out, !out.contains("RM-STEEL"));
    }

    @Test
    public void qualityRecordAndReport() throws Exception {
        prepare();
        assertEquals(err, 0, run("import-sap", "--plant", "1000", "--from", "2017-03-01", "--to", "2017-03-31"));
        assertEquals(err, 0, run("quality", "record", "--order", "000001000102", "--type", "VISUAL",
                "--result", "PASS", "--inspector", "QC-01"));
        assertEquals(err, 0, run("quality", "record", "--order", "000001000102", "--type", "DIMENSIONAL",
                "--result", "FAIL", "--defects", "3"));
        assertEquals(2, queryInt("SELECT COUNT(*) FROM quality_checks"));

        assertEquals(err, 0, run("quality", "report"));
        assertTrue(out, out.contains("000001000102"));
        assertTrue(out, out.contains("50.00"));
        // 000001000105 is COMPLETED (TECO) in the fixtures but was never inspected.
        assertTrue(out, out.contains("Completed orders without checks: 1"));
        assertTrue(out, out.contains("  000001000105"));
    }

    @Test
    public void qualityRecordWithBadResultIsDataError() throws Exception {
        prepare();
        assertEquals(err, 0, run("import-sap", "--plant", "1000", "--from", "2017-03-01", "--to", "2017-03-31"));
        assertEquals(2, run("quality", "record", "--order", "000001000102", "--type", "VISUAL",
                "--result", "MAYBE"));
        assertEquals(0, queryInt("SELECT COUNT(*) FROM quality_checks"));
    }

    @Test
    public void reportPrintsAbapPortWithSapHeader() throws Exception {
        assertEquals(err, 0, run("report", "--plant", "1000", "--from", "2017-03-01", "--to", "2017-03-31"));
        assertTrue(out, out.contains("SAP system DEV, client 100 (simulated)"));
        assertTrue(out, out.contains("Total Orders: 7"));
        assertTrue(out, out.contains("Efficiency: 57.14 %"));
    }

    @Test
    public void kpiCsvHasFixedHeader() throws Exception {
        prepare();
        assertEquals(err, 0, run("kpi", "--from", "2017-03-01", "--to", "2017-03-31", "--csv"));
        assertEquals("section,key,value", out.split("\n")[0].trim());
        assertTrue(out, out.contains("below_reorder,RM-PAINT,"));
    }

    @Test
    public void kpiTextByDefault() throws Exception {
        prepare();
        assertEquals(err, 0, run("kpi", "--from", "2017-03-01", "--to", "2017-03-31"));
        assertTrue(out, out.startsWith("KPI Summary"));
    }

    @Test
    public void configFileIsRequired() throws Exception {
        assertEquals(2, runRaw(Arrays.asList("-c", new File(tmp.getRoot(), "missing.properties").getPath(), "kpi",
                "--from", "2017-03-01", "--to", "2017-03-31").toArray(new String[0])));
        assertTrue(err, err.contains("missing.properties"));
    }
}
