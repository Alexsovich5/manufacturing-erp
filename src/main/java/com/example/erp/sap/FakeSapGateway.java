package com.example.erp.sap;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.ParseException;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

/**
 * {@link SapOrderSource} backed by CSV files shaped like the SAP tables AUFK
 * ({@code AUFNR,WERKS,AUART,STAT}) and AFKO ({@code AUFNR,PLNBEZ,GAMNG,IGMNG,GSTRP,GLTRP}).
 * Dates use the SAP {@code DATS} format {@code yyyyMMdd}.
 *
 * <p>A location of the form {@code classpath:<dir>} is read from the classpath (so it
 * works inside the packaged jar); any other location is a filesystem directory. The
 * files are read on every call.
 */
public class FakeSapGateway implements SapOrderSource {

    private static final String CLASSPATH_PREFIX = "classpath:";
    private static final String AUFK = "aufk.csv";
    private static final String AFKO = "afko.csv";

    private final String fixtureLocation;

    public FakeSapGateway(String fixtureLocation) {
        if (fixtureLocation == null || fixtureLocation.trim().isEmpty()) {
            throw new IllegalArgumentException("SAP fixture location is not set (sap.fixture.dir)");
        }
        this.fixtureLocation = fixtureLocation.trim();
    }

    @Override
    public List<SapProductionOrder> fetchOrders(String plant, Date from, Date to) {
        Map<String, CSVRecord> headers = new HashMap<>();
        for (CSVRecord r : read(AUFK)) {
            headers.put(field(r, AUFK, "AUFNR"), r);
        }

        List<SapProductionOrder> result = new ArrayList<>();
        for (CSVRecord r : read(AFKO)) {
            CSVRecord header = headers.get(field(r, AFKO, "AUFNR"));
            if (header == null) {
                continue;
            }
            SapProductionOrder o = toOrder(header, r);
            if (o.getPlant().equals(plant)
                    && !o.getScheduledStart().before(from)
                    && !o.getScheduledStart().after(to)) {
                result.add(o);
            }
        }
        Collections.sort(result, new Comparator<SapProductionOrder>() {
            @Override
            public int compare(SapProductionOrder a, SapProductionOrder b) {
                return a.getOrderNumber().compareTo(b.getOrderNumber());
            }
        });
        return result;
    }

    private static SapProductionOrder toOrder(CSVRecord aufk, CSVRecord afko) {
        SapProductionOrder o = new SapProductionOrder();
        o.setOrderNumber(field(aufk, AUFK, "AUFNR"));
        o.setPlant(field(aufk, AUFK, "WERKS"));
        o.setOrderType(field(aufk, AUFK, "AUART"));
        o.setSystemStatus(field(aufk, AUFK, "STAT"));
        o.setMaterial(field(afko, AFKO, "PLNBEZ"));
        o.setOrderQuantity(quantity(afko, "GAMNG"));
        o.setConfirmedYield(quantity(afko, "IGMNG"));
        o.setScheduledStart(date(afko, "GSTRP"));
        o.setScheduledFinish(date(afko, "GLTRP"));
        return o;
    }

    private List<CSVRecord> read(String file) {
        try (Reader reader = open(file);
             CSVParser parser = CSVFormat.DEFAULT.withFirstRecordAsHeader().parse(reader)) {
            return parser.getRecords();
        } catch (NoSuchFileException e) {
            throw new IllegalStateException("SAP fixture file not found: " + describe(file), e);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read SAP fixture file " + describe(file) + ": "
                    + e.getMessage(), e);
        }
    }

    private Reader open(String file) throws IOException {
        if (fixtureLocation.startsWith(CLASSPATH_PREFIX)) {
            InputStream in = FakeSapGateway.class.getResourceAsStream(classpathResource(file));
            if (in == null) {
                throw new NoSuchFileException(classpathResource(file));
            }
            return new InputStreamReader(in, StandardCharsets.UTF_8);
        }
        Path path = Paths.get(fixtureLocation, file);
        return Files.newBufferedReader(path, StandardCharsets.UTF_8);
    }

    private String classpathResource(String file) {
        String dir = fixtureLocation.substring(CLASSPATH_PREFIX.length());
        while (dir.startsWith("/")) {
            dir = dir.substring(1);
        }
        while (dir.endsWith("/")) {
            dir = dir.substring(0, dir.length() - 1);
        }
        return "/" + dir + "/" + file;
    }

    private String describe(String file) {
        if (fixtureLocation.startsWith(CLASSPATH_PREFIX)) {
            return "classpath:" + classpathResource(file);
        }
        return Paths.get(fixtureLocation, file).toString();
    }

    /** Line in the file of this record; the header is line 1. */
    private static long line(CSVRecord r) {
        return r.getRecordNumber() + 1;
    }

    private static String field(CSVRecord r, String file, String column) {
        if (!r.isSet(column)) {
            throw new IllegalStateException(file + " line " + line(r) + ": missing column " + column);
        }
        return r.get(column).trim();
    }

    private static int quantity(CSVRecord r, String column) {
        String raw = field(r, AFKO, column);
        try {
            int value = Integer.parseInt(raw);
            if (value < 0) {
                throw new NumberFormatException();
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalStateException(AFKO + " line " + line(r) + ": " + column
                    + " is not a non-negative whole number: '" + raw + "'", e);
        }
    }

    private static Date date(CSVRecord r, String column) {
        String raw = field(r, AFKO, column);
        SimpleDateFormat dats = new SimpleDateFormat("yyyyMMdd");
        dats.setLenient(false);
        ParsePosition pos = new ParsePosition(0);
        Date d = raw.length() == 8 ? dats.parse(raw, pos) : null;
        if (d == null || pos.getIndex() != raw.length()) {
            throw new IllegalStateException(AFKO + " line " + line(r) + ": " + column
                    + " is not a yyyyMMdd date: '" + raw + "'",
                    new ParseException(raw, pos.getErrorIndex()));
        }
        return d;
    }
}
