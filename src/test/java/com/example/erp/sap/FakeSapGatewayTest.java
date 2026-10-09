package com.example.erp.sap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class FakeSapGatewayTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static Date day(String yyyyMMdd) throws ParseException {
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd");
        f.setLenient(false);
        return f.parse(yyyyMMdd);
    }

    private static List<String> ids(List<SapProductionOrder> orders) {
        List<String> ids = new ArrayList<>();
        for (SapProductionOrder o : orders) {
            ids.add(o.getOrderNumber());
        }
        return ids;
    }

    private File copyFixtures() throws IOException {
        File dir = tmp.newFolder("fixtures");
        for (String name : new String[] {"aufk.csv", "afko.csv"}) {
            try (InputStream in = getClass().getResourceAsStream("/sap-fixtures/" + name)) {
                Files.copy(in, new File(dir, name).toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        return dir;
    }

    private File writeFixtures(String aufk, String afko) throws IOException {
        File dir = tmp.newFolder();
        Files.write(new File(dir, "aufk.csv").toPath(), aufk.getBytes(StandardCharsets.UTF_8));
        Files.write(new File(dir, "afko.csv").toPath(), afko.getBytes(StandardCharsets.UTF_8));
        return dir;
    }

    @Test
    public void joinsAufkAndAfkoAndParsesFieldsFromClasspath() throws Exception {
        FakeSapGateway gw = new FakeSapGateway("classpath:sap-fixtures");
        List<SapProductionOrder> orders = gw.fetchOrders("1000", day("20170301"), day("20170331"));

        assertEquals(7, orders.size());
        SapProductionOrder o = orders.get(2);
        assertEquals("000001000103", o.getOrderNumber());
        assertEquals("1000", o.getPlant());
        assertEquals("PP01", o.getOrderType());
        assertEquals("PCNF", o.getSystemStatus());
        assertEquals("FG-200", o.getMaterial());
        assertEquals(300, o.getOrderQuantity());
        assertEquals(120, o.getConfirmedYield());
        assertEquals(day("20170306"), o.getScheduledStart());
        assertEquals(day("20170310"), o.getScheduledFinish());
    }

    @Test
    public void filesystemCopyGivesSameResultAsClasspath() throws Exception {
        File dir = copyFixtures();
        List<SapProductionOrder> fromClasspath = new FakeSapGateway("classpath:sap-fixtures")
                .fetchOrders("2000", day("20170301"), day("20170331"));
        List<SapProductionOrder> fromFiles = new FakeSapGateway(dir.getAbsolutePath())
                .fetchOrders("2000", day("20170301"), day("20170331"));

        assertEquals(5, fromFiles.size());
        assertEquals(ids(fromClasspath), ids(fromFiles));
        for (int i = 0; i < fromFiles.size(); i++) {
            SapProductionOrder a = fromClasspath.get(i);
            SapProductionOrder b = fromFiles.get(i);
            assertEquals(a.getMaterial(), b.getMaterial());
            assertEquals(a.getOrderQuantity(), b.getOrderQuantity());
            assertEquals(a.getConfirmedYield(), b.getConfirmedYield());
            assertEquals(a.getSystemStatus(), b.getSystemStatus());
            assertEquals(a.getScheduledStart(), b.getScheduledStart());
            assertEquals(a.getScheduledFinish(), b.getScheduledFinish());
        }
    }

    @Test
    public void missingFilesystemLocationGivesClearError() {
        String missing = new File(tmp.getRoot(), "does-not-exist").getAbsolutePath();
        try {
            new FakeSapGateway(missing).fetchOrders("1000", new Date(0L), new Date());
            fail("expected an error for a missing fixture directory");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(missing));
            assertTrue(e.getMessage(), e.getMessage().contains("aufk.csv"));
        }
    }

    @Test
    public void missingClasspathLocationGivesClearError() {
        try {
            new FakeSapGateway("classpath:no-such-fixtures").fetchOrders("1000", new Date(0L), new Date());
            fail("expected an error for a missing classpath fixture directory");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("/no-such-fixtures/aufk.csv"));
        }
    }

    @Test
    public void filtersByPlantAndInclusiveStartDateRange() throws Exception {
        FakeSapGateway gw = new FakeSapGateway("classpath:sap-fixtures");

        List<SapProductionOrder> plant1000 = gw.fetchOrders("1000", day("20170306"), day("20170320"));
        assertEquals(java.util.Arrays.asList("000001000103", "000001000104", "000001000105", "000001000106"),
                ids(plant1000));

        List<SapProductionOrder> plant2000 = gw.fetchOrders("2000", day("20170301"), day("20170301"));
        assertEquals(java.util.Collections.singletonList("000001000201"), ids(plant2000));

        assertTrue(gw.fetchOrders("3000", day("20170301"), day("20170331")).isEmpty());
        assertTrue(gw.fetchOrders("1000", day("20170401"), day("20170430")).isEmpty());
    }

    @Test
    public void afkoRowWithoutAufkRowIsIgnored() throws Exception {
        File dir = writeFixtures(
                "AUFNR,WERKS,AUART,STAT\n"
                + "000001000001,1000,PP01,REL\n",
                "AUFNR,PLNBEZ,GAMNG,IGMNG,GSTRP,GLTRP\n"
                + "000001000001,FG-100,10,0,20170301,20170302\n"
                + "000009999999,FG-999,99,0,20170301,20170302\n");

        List<SapProductionOrder> orders = new FakeSapGateway(dir.getAbsolutePath())
                .fetchOrders("1000", day("20170301"), day("20170331"));

        assertEquals(java.util.Collections.singletonList("000001000001"), ids(orders));
    }

    @Test
    public void mapsSapSystemStatusToLocalStatus() {
        assertEquals("OPEN", SapStatus.toLocal("CRTD"));
        assertEquals("OPEN", SapStatus.toLocal("REL"));
        assertEquals("IN_PROGRESS", SapStatus.toLocal("PCNF"));
        assertEquals("COMPLETED", SapStatus.toLocal("CNF"));
        assertEquals("COMPLETED", SapStatus.toLocal("TECO"));
    }

    @Test
    public void unknownSapStatusIsRejected() {
        try {
            SapStatus.toLocal("DLFL");
            fail("expected an unknown status to be rejected");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("DLFL"));
        }
    }

    @Test
    public void malformedDateNamesFileAndLine() throws Exception {
        File dir = writeFixtures(
                "AUFNR,WERKS,AUART,STAT\n"
                + "000001000001,1000,PP01,REL\n"
                + "000001000002,1000,PP01,REL\n",
                "AUFNR,PLNBEZ,GAMNG,IGMNG,GSTRP,GLTRP\n"
                + "000001000001,FG-100,10,0,20170301,20170302\n"
                + "000001000002,FG-100,10,0,2017-03-05,20170306\n");
        try {
            new FakeSapGateway(dir.getAbsolutePath()).fetchOrders("1000", day("20170301"), day("20170331"));
            fail("expected a malformed date to be rejected");
        } catch (IllegalStateException e) {
            String msg = e.getMessage();
            assertTrue(msg, msg.contains("afko.csv"));
            assertTrue(msg, msg.contains("line 3"));
            assertTrue(msg, msg.contains("GSTRP"));
            assertTrue(msg, msg.contains("2017-03-05"));
        }
    }

    @Test
    public void impossibleCalendarDateIsRejected() throws Exception {
        File dir = writeFixtures(
                "AUFNR,WERKS,AUART,STAT\n"
                + "000001000001,1000,PP01,REL\n",
                "AUFNR,PLNBEZ,GAMNG,IGMNG,GSTRP,GLTRP\n"
                + "000001000001,FG-100,10,0,20170301,20170231\n");
        try {
            new FakeSapGateway(dir.getAbsolutePath()).fetchOrders("1000", day("20170301"), day("20170331"));
            fail("expected 20170231 to be rejected");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("line 2"));
            assertTrue(e.getMessage(), e.getMessage().contains("GLTRP"));
        }
    }
}
