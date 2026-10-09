package com.example.erp.report;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;

import org.junit.Test;

import com.example.erp.sap.FakeSapGateway;
import com.example.erp.sap.SapProductionOrder;

public class ProductionReportTest {

    private final ProductionReport report = new ProductionReport("DEV", "100");

    private static Date day(String yyyyMMdd) throws ParseException {
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd");
        f.setLenient(false);
        return f.parse(yyyyMMdd);
    }

    private static SapProductionOrder order(String id, String material, int qty, int yield,
            String start, String finish) throws ParseException {
        SapProductionOrder o = new SapProductionOrder();
        o.setOrderNumber(id);
        o.setPlant("1000");
        o.setMaterial(material);
        o.setOrderQuantity(qty);
        o.setConfirmedYield(yield);
        o.setScheduledStart(day(start));
        o.setScheduledFinish(day(finish));
        return o;
    }

    private static List<String> lines(String text) {
        return Arrays.asList(text.split("\n", -1));
    }

    private static String lineStartingWith(String text, String prefix) {
        for (String line : lines(text)) {
            if (line.startsWith(prefix)) {
                return line;
            }
        }
        throw new AssertionError("no line starting with '" + prefix + "' in:\n" + text);
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = ProductionReportTest.class.getResourceAsStream(name)) {
            if (in == null) {
                throw new IOException("missing test resource " + name);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    @Test
    public void countsTotalOrdersAndOrdersWithConfirmedYield() throws Exception {
        List<SapProductionOrder> orders = new ArrayList<>();
        orders.add(order("000001000001", "FG-100", 100, 0, "20170301", "20170303"));
        orders.add(order("000001000002", "FG-100", 100, 1, "20170302", "20170304"));
        orders.add(order("000001000003", "FG-200", 100, 100, "20170303", "20170305"));
        orders.add(order("000001000004", "FG-200", 100, 0, "20170304", "20170306"));

        ProductionReport.Summary s = report.summarise(orders);

        assertEquals(4, s.getTotalOrders());
        assertEquals(2, s.getCompleted());
        assertEquals(new BigDecimal("50.00"), s.getEfficiency());
        assertEquals(4, s.getOrders().size());
    }

    @Test
    public void efficiencyIsRoundedHalfUpToTwoDecimals() throws Exception {
        List<SapProductionOrder> orders = new ArrayList<>();
        orders.add(order("000001000001", "FG-100", 10, 5, "20170301", "20170303"));
        orders.add(order("000001000002", "FG-100", 10, 10, "20170302", "20170304"));
        orders.add(order("000001000003", "FG-200", 10, 0, "20170303", "20170305"));

        ProductionReport.Summary s = report.summarise(orders);

        assertEquals(new BigDecimal("66.67"), s.getEfficiency());
        assertTrue(report.format(s).contains("Efficiency: 66.67 %"));
    }

    @Test
    public void zeroOrdersGiveNoOrdersMessageWithoutDividing() {
        ProductionReport.Summary s = report.summarise(Collections.<SapProductionOrder>emptyList());

        assertEquals(0, s.getTotalOrders());
        assertEquals(0, s.getCompleted());
        assertEquals(new BigDecimal("0.00"), s.getEfficiency());

        String text = report.format(s);
        assertTrue(text, text.contains("No production orders found"));
        assertFalse(text, text.contains("Efficiency"));
        assertFalse(text, text.contains("Material"));
    }

    @Test
    public void columnsStartWhereTheAbapWriteStatementPlacesThem() throws Exception {
        List<SapProductionOrder> orders = new ArrayList<>();
        orders.add(order("000001000101", "FG-100", 500, 120, "20170301", "20170303"));
        String text = report.format(report.summarise(orders));

        // ABAP positions 20/40/55/70/85 are 1-based columns, i.e. string index 19/39/...
        String heading = lineStartingWith(text, "Order");
        assertEquals(0, heading.indexOf("Order"));
        assertEquals(19, heading.indexOf("Material"));
        assertEquals(39, heading.indexOf("Quantity"));
        assertEquals(54, heading.indexOf("Yield"));
        assertEquals(69, heading.indexOf("Start"));
        assertEquals(84, heading.indexOf("Finish"));

        String row = lineStartingWith(text, "000001000101");
        assertEquals(19, row.indexOf("FG-100"));
        assertEquals(39, row.indexOf("500"));
        assertEquals(54, row.indexOf("120"));
        assertEquals(69, row.indexOf("01.03.2017"));
        assertEquals(84, row.indexOf("03.03.2017"));
    }

    @Test
    public void headerNamesTheSimulatedSapSystemAndClient() throws Exception {
        String text = report.format(report.summarise(
                Collections.singletonList(order("000001000101", "FG-100", 1, 1, "20170301", "20170303"))));
        assertEquals("Production Report", lines(text).get(0));
        assertEquals("SAP system DEV, client 100 (simulated)", lines(text).get(1));

        String other = new ProductionReport("QAS", "200")
                .format(report.summarise(Collections.<SapProductionOrder>emptyList()));
        assertEquals("SAP system QAS, client 200 (simulated)", lines(other).get(1));
    }

    @Test
    public void fullOutputForFixturePlant1000MatchesGoldenFile() throws Exception {
        List<SapProductionOrder> orders = new FakeSapGateway("classpath:sap-fixtures")
                .fetchOrders("1000", day("20170301"), day("20170331"));

        String actual = report.format(report.summarise(orders));

        assertEquals(resource("/report/expected_plant1000.txt"), actual);
    }
}
