package com.example.erp.cli;

import java.io.PrintStream;
import java.math.BigDecimal;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.SQLException;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.apache.commons.cli.CommandLine;
import org.apache.commons.cli.DefaultParser;
import org.apache.commons.cli.Option;
import org.apache.commons.cli.Options;
import org.apache.commons.cli.ParseException;

import com.example.erp.config.AppConfig;
import com.example.erp.config.Redaction;
import com.example.erp.db.Database;
import com.example.erp.db.MaterialDao;
import com.example.erp.db.OrderDao;
import com.example.erp.db.SchemaLoader;
import com.example.erp.inventory.InventoryManager;
import com.example.erp.model.Material;
import com.example.erp.model.QualityCheck;
import com.example.erp.model.ScheduleEntry;
import com.example.erp.quality.ComplianceReport;
import com.example.erp.quality.QualityControl;
import com.example.erp.report.KpiService;
import com.example.erp.report.KpiSnapshot;
import com.example.erp.report.ProductionReport;
import com.example.erp.sap.FakeSapGateway;
import com.example.erp.sap.SapOrderImporter;
import com.example.erp.sap.SapOrderSource;
import com.example.erp.sap.SapProductionOrder;
import com.example.erp.schedule.ProductionScheduler;
import com.example.erp.schedule.ScheduleResult;
import com.example.erp.schedule.SkipReason;

/**
 * Command-line entry point of the packaged jar.
 *
 * <p>Arguments are validated before the configuration is read or a connection is opened;
 * a bad command line exits with {@value #EXIT_USAGE}. A command that uses the database
 * opens one connection, commits once when it succeeds and rolls back when it fails; a
 * database, validation or configuration failure exits with {@value #EXIT_DATA}; its
 * message is printed with the database password and URL credentials masked.
 * Dates are {@code yyyy-MM-dd} and both ends of a {@code --from}/{@code --to} range are
 * included.
 */
public class Main {

    static final int EXIT_OK = 0;
    static final int EXIT_USAGE = 1;
    static final int EXIT_DATA = 2;

    static final String DEFAULT_CONFIG = "config/application.properties";

    static final String USAGE =
            "Usage: java -jar manufacturing-erp.jar [-c <config file>] <command> [options]\n"
            + "  -c, --config <file>   configuration file (default " + DEFAULT_CONFIG + ")\n"
            + "\n"
            + "Commands:\n"
            + "  init-db     [--reset]                     apply sql/schema.sql (--reset: sql/drop.sql first)\n"
            + "  seed                                      load sql/sample_data.sql\n"
            + "  import-sap  --plant <plant> --from <date> --to <date>\n"
            + "  schedule    --from <date> --to <date>\n"
            + "  inventory   list | below-reorder | receive <material> <qty>\n"
            + "              | issue <material> <qty> [--order <id>]\n"
            + "  quality     record --order <id> --type <type> --result PASS|FAIL\n"
            + "                     [--defects <n>] [--inspector <id>] [--notes <text>]\n"
            + "              | report\n"
            + "  report      --plant <plant> --from <date> --to <date>   (port of Z_PRODUCTION_REPORT)\n"
            + "  kpi         --from <date> --to <date> [--csv]\n"
            + "\n"
            + "Dates are yyyy-MM-dd; ranges include both ends.\n"
            + "Exit codes: 0 success, 1 usage error, 2 data or validation error.\n";

    private static final String DATE_FORMAT = "yyyy-MM-dd";
    private static final Pattern NEGATIVE_NUMBER = Pattern.compile("-\\d+(\\.\\d+)?");
    /** Marks a negative number so the option parser keeps it as a plain argument. */
    private static final char ESCAPE = '\u0000';

    /** Work done by a command once its arguments have been validated. */
    private interface Action {
        void execute(Connection conn, AppConfig config, PrintStream out) throws SQLException;
    }

    /** A validated command: its action and whether it needs a database connection. */
    private static final class Prepared {
        final boolean usesDatabase;
        final Action action;

        Prepared(boolean usesDatabase, Action action) {
            this.usesDatabase = usesDatabase;
            this.action = action;
        }
    }

    /** A command line that cannot be carried out as written. */
    static final class UsageException extends Exception {
        private static final long serialVersionUID = 1L;

        UsageException(String message) {
            super(message);
        }
    }

    public static void main(String[] args) {
        System.exit(new Main().run(args, System.out, System.err));
    }

    /** Runs one command and returns its exit code; nothing is written to {@code System.out}. */
    public int run(String[] args, PrintStream out, PrintStream err) {
        Prepared prepared;
        String configPath;
        try {
            Options global = new Options()
                    .addOption(Option.builder("c").longOpt("config").hasArg().argName("file").build())
                    .addOption(Option.builder("h").longOpt("help").build());
            CommandLine cl = new DefaultParser().parse(global, args, true);
            if (cl.hasOption("h")) {
                out.print(USAGE);
                return EXIT_OK;
            }
            List<String> rest = cl.getArgList();
            if (rest.isEmpty()) {
                throw new UsageException("No command given");
            }
            configPath = cl.getOptionValue("c", DEFAULT_CONFIG);
            String[] commandArgs = rest.subList(1, rest.size()).toArray(new String[0]);
            prepared = prepare(rest.get(0), commandArgs);
        } catch (UsageException | ParseException e) {
            err.println("Error: " + e.getMessage());
            err.print(USAGE);
            return EXIT_USAGE;
        }

        AppConfig config = null;
        try {
            config = AppConfig.load(Paths.get(configPath));
            if (!prepared.usesDatabase) {
                prepared.action.execute(null, config, out);
                return EXIT_OK;
            }
            try (Connection conn = new Database(config).open()) {
                try {
                    prepared.action.execute(conn, config, out);
                    conn.commit();
                } catch (SQLException | RuntimeException e) {
                    rollbackQuietly(conn, e);
                    throw e;
                }
            }
            return EXIT_OK;
        } catch (SQLException | RuntimeException e) {
            err.println("Error: " + describe(e, config));
            return EXIT_DATA;
        }
    }

    private Prepared prepare(String command, String[] args) throws UsageException, ParseException {
        switch (command) {
            case "init-db":
                return initDb(args);
            case "seed":
                return seed(args);
            case "import-sap":
                return importSap(args);
            case "schedule":
                return schedule(args);
            case "inventory":
                return inventory(args);
            case "quality":
                return quality(args);
            case "report":
                return report(args);
            case "kpi":
                return kpi(args);
            default:
                throw new UsageException("Unknown command: " + command);
        }
    }

    private Prepared initDb(String[] args) throws UsageException, ParseException {
        Parsed p = parse(new Options().addOption(Option.builder().longOpt("reset").build()), args);
        p.noPositionals("init-db");
        final boolean reset = p.cl.hasOption("reset");
        return new Prepared(true, new Action() {
            @Override
            public void execute(Connection conn, AppConfig config, PrintStream out) throws SQLException {
                if (reset) {
                    SchemaLoader.reset(conn);
                    out.println("Schema dropped and recreated");
                } else {
                    SchemaLoader.apply(conn, "schema.sql");
                    out.println("Schema created");
                }
            }
        });
    }

    private Prepared seed(String[] args) throws UsageException, ParseException {
        parse(new Options(), args).noPositionals("seed");
        return new Prepared(true, new Action() {
            @Override
            public void execute(Connection conn, AppConfig config, PrintStream out) throws SQLException {
                SchemaLoader.apply(conn, "sample_data.sql");
                out.println("Sample data loaded");
            }
        });
    }

    private Prepared importSap(String[] args) throws UsageException, ParseException {
        Parsed p = parse(rangeOptions(true), args);
        p.noPositionals("import-sap");
        final String plant = p.cl.getOptionValue("plant");
        final Date from = date(p.cl, "from");
        final Date to = date(p.cl, "to");
        checkRange(from, to);
        return new Prepared(true, new Action() {
            @Override
            public void execute(Connection conn, AppConfig config, PrintStream out) throws SQLException {
                int n = new SapOrderImporter(conn, sapSource(config)).importOrders(plant, from, to);
                out.println("Imported " + n + " orders from SAP plant " + plant);
            }
        });
    }

    private Prepared schedule(String[] args) throws UsageException, ParseException {
        Parsed p = parse(rangeOptions(false), args);
        p.noPositionals("schedule");
        final Date from = date(p.cl, "from");
        final Date to = date(p.cl, "to");
        checkRange(from, to);
        return new Prepared(true, new Action() {
            @Override
            public void execute(Connection conn, AppConfig config, PrintStream out) throws SQLException {
                ScheduleResult result = new ProductionScheduler(conn, config).generateSchedule(from, to);
                SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm");
                out.println("Scheduled: " + result.getScheduled().size());
                for (ScheduleEntry e : result.getScheduled()) {
                    out.println(String.format("  %-14s %-10s %s - %s", e.getOrderId(), e.getMachineId(),
                            f.format(e.getStartTime()), f.format(e.getEndTime())));
                }
                out.println("Skipped: " + result.getSkipped().size());
                for (Map.Entry<String, SkipReason> e : result.getSkipped().entrySet()) {
                    out.println("  " + e.getKey() + " " + e.getValue().name());
                }
            }
        });
    }

    private Prepared inventory(String[] args) throws UsageException, ParseException {
        Parsed p = parse(new Options().addOption(Option.builder().longOpt("order").hasArg().argName("id").build()),
                args);
        if (p.positionals.isEmpty()) {
            throw new UsageException("inventory needs a subcommand: list, below-reorder, receive or issue");
        }
        String sub = p.positionals.get(0);
        switch (sub) {
            case "list":
            case "below-reorder":
                p.expectPositionals("inventory " + sub, 1);
                final boolean belowOnly = "below-reorder".equals(sub);
                return new Prepared(true, new Action() {
                    @Override
                    public void execute(Connection conn, AppConfig config, PrintStream out) throws SQLException {
                        List<Material> list = belowOnly ? new InventoryManager(conn).belowReorderLevel()
                                : new MaterialDao(conn).findAll();
                        printMaterials(list, out);
                    }
                });
            case "receive":
            case "issue":
                p.expectPositionals("inventory " + sub + " <material> <qty>", 3);
                final boolean receive = "receive".equals(sub);
                final String material = p.positionals.get(1);
                final int qty = integer(p.positionals.get(2), "quantity");
                final String order = p.cl.getOptionValue("order");
                if (receive && order != null) {
                    throw new UsageException("--order applies to inventory issue only");
                }
                return new Prepared(true, new Action() {
                    @Override
                    public void execute(Connection conn, AppConfig config, PrintStream out) throws SQLException {
                        InventoryManager inventory = new InventoryManager(conn);
                        if (receive) {
                            inventory.receive(material, qty);
                            out.println("Received " + qty + " of " + material);
                        } else {
                            if (order != null && new OrderDao(conn).findById(order) == null) {
                                // A mistyped id would take the stock from free stock and
                                // leave the real order's reservation in place.
                                throw new IllegalArgumentException("Unknown order: " + order);
                            }
                            inventory.issue(material, qty, order);
                            out.println("Issued " + qty + " of " + material
                                    + (order == null ? "" : " for order " + order));
                        }
                        out.println("Available " + material + ": " + inventory.available(material));
                    }
                });
            default:
                throw new UsageException("Unknown inventory subcommand: " + sub);
        }
    }

    private Prepared quality(String[] args) throws UsageException, ParseException {
        Options options = new Options()
                .addOption(Option.builder().longOpt("order").hasArg().argName("id").build())
                .addOption(Option.builder().longOpt("type").hasArg().argName("type").build())
                .addOption(Option.builder().longOpt("result").hasArg().argName("PASS|FAIL").build())
                .addOption(Option.builder().longOpt("defects").hasArg().argName("n").build())
                .addOption(Option.builder().longOpt("inspector").hasArg().argName("id").build())
                .addOption(Option.builder().longOpt("notes").hasArg().argName("text").build());
        Parsed p = parse(options, args);
        if (p.positionals.isEmpty()) {
            throw new UsageException("quality needs a subcommand: record or report");
        }
        String sub = p.positionals.get(0);
        p.expectPositionals("quality " + sub, 1);
        if ("report".equals(sub)) {
            return new Prepared(true, new Action() {
                @Override
                public void execute(Connection conn, AppConfig config, PrintStream out) throws SQLException {
                    BigDecimal threshold = config.getDecimal("quality.check.threshold");
                    printCompliance(new QualityControl(conn, threshold).complianceReport(), out);
                }
            });
        }
        if (!"record".equals(sub)) {
            throw new UsageException("Unknown quality subcommand: " + sub);
        }
        final QualityCheck check = new QualityCheck();
        check.setOrderId(required(p.cl, "order"));
        check.setCheckType(required(p.cl, "type"));
        check.setResult(required(p.cl, "result"));
        check.setDefectsFound(integer(p.cl.getOptionValue("defects", "0"), "--defects"));
        check.setInspectorId(p.cl.getOptionValue("inspector"));
        check.setNotes(p.cl.getOptionValue("notes"));
        return new Prepared(true, new Action() {
            @Override
            public void execute(Connection conn, AppConfig config, PrintStream out) throws SQLException {
                BigDecimal threshold = config.getDecimal("quality.check.threshold");
                QualityControl quality = new QualityControl(conn, threshold);
                long id = quality.record(check);
                out.println("Recorded quality check " + id + " (" + check.getResult() + ") for order "
                        + check.getOrderId());
                out.println("Order pass rate: " + quality.passRate(check.getOrderId()).toPlainString() + " %");
            }
        });
    }

    private Prepared report(String[] args) throws UsageException, ParseException {
        Parsed p = parse(rangeOptions(true), args);
        p.noPositionals("report");
        final String plant = p.cl.getOptionValue("plant");
        final Date from = date(p.cl, "from");
        final Date to = date(p.cl, "to");
        checkRange(from, to);
        // Reads the SAP side only, like the ABAP report; no database connection is opened.
        return new Prepared(false, new Action() {
            @Override
            public void execute(Connection conn, AppConfig config, PrintStream out) {
                List<SapProductionOrder> orders = sapSource(config).fetchOrders(plant, from, to);
                ProductionReport report = new ProductionReport(config.get("sap.system"), config.get("sap.client"));
                out.print(report.format(report.summarise(orders)));
            }
        });
    }

    private Prepared kpi(String[] args) throws UsageException, ParseException {
        Options options = rangeOptions(false).addOption(Option.builder().longOpt("csv").build());
        Parsed p = parse(options, args);
        p.noPositionals("kpi");
        final Date from = date(p.cl, "from");
        final Date to = date(p.cl, "to");
        checkRange(from, to);
        final boolean csv = p.cl.hasOption("csv");
        return new Prepared(true, new Action() {
            @Override
            public void execute(Connection conn, AppConfig config, PrintStream out) throws SQLException {
                BigDecimal threshold = config.getDecimal("quality.check.threshold");
                KpiSnapshot snapshot = new KpiService(conn, threshold).snapshot(from, nextDay(to));
                out.print(csv ? snapshot.toCsv() : snapshot.toText());
            }
        });
    }

    private static SapOrderSource sapSource(AppConfig config) {
        String gateway = config.get("sap.gateway", "fake");
        if (!"fake".equals(gateway)) {
            throw new IllegalArgumentException("Unsupported sap.gateway '" + gateway + "'; only 'fake' is available");
        }
        return new FakeSapGateway(config.get("sap.fixture.dir"));
    }

    private static void printMaterials(List<Material> materials, PrintStream out) {
        out.println(String.format("%-12s %-24s %10s %10s %10s %10s %-4s", "Material", "Name", "On hand",
                "Reserved", "Available", "Reorder", "UoM"));
        for (Material m : materials) {
            out.println(String.format("%-12s %-24s %10d %10d %10d %10d %-4s", m.getMaterialId(),
                    m.getMaterialName(), m.getQuantityOnHand(), m.getQuantityReserved(), m.getAvailable(),
                    m.getReorderLevel(), m.getUnitOfMeasure() == null ? "" : m.getUnitOfMeasure()));
        }
        out.println(materials.size() + " material(s)");
    }

    private static void printCompliance(ComplianceReport r, PrintStream out) {
        out.println("Quality compliance report");
        out.println("Threshold: " + r.getThreshold().stripTrailingZeros().toPlainString() + " %");
        out.println("Orders inspected: " + r.getOrdersChecked());
        out.println("Overall pass rate: "
                + (r.getOverallPassRate() == null ? "n/a" : r.getOverallPassRate().toPlainString() + " %"));
        out.println("Non-compliant orders: " + r.getNonCompliant().size());
        for (ComplianceReport.OrderQuality q : r.getNonCompliant()) {
            out.println(String.format("  %-14s passed %3d, failed %3d, pass rate %s %%", q.getOrderId(),
                    q.getPassed(), q.getFailed(), q.getPassRate().toPlainString()));
        }
        out.println("Completed orders without checks: " + r.getCompletedWithoutChecks().size());
        for (String orderId : r.getCompletedWithoutChecks()) {
            out.println("  " + orderId);
        }
    }

    /** Options for a date range, with {@code --plant} when the command selects SAP orders. */
    private static Options rangeOptions(boolean withPlant) {
        Options options = new Options()
                .addOption(Option.builder().longOpt("from").hasArg().argName("date").required().build())
                .addOption(Option.builder().longOpt("to").hasArg().argName("date").required().build());
        if (withPlant) {
            options.addOption(Option.builder().longOpt("plant").hasArg().argName("plant").required().build());
        }
        return options;
    }

    /** Parsed command options plus the plain arguments, in order. */
    private static final class Parsed {
        final CommandLine cl;
        final List<String> positionals;

        Parsed(CommandLine cl, List<String> positionals) {
            this.cl = cl;
            this.positionals = positionals;
        }

        void noPositionals(String command) throws UsageException {
            if (!positionals.isEmpty()) {
                throw new UsageException("Unexpected argument for " + command + ": " + positionals.get(0));
            }
        }

        void expectPositionals(String form, int count) throws UsageException {
            if (positionals.size() != count) {
                throw new UsageException("Expected: " + form);
            }
        }
    }

    /**
     * Parses command options. A negative number that is not an option value is kept as a
     * plain argument, so {@code receive RM-STEEL -5} reaches validation instead of being
     * rejected as an unknown option.
     */
    private static Parsed parse(Options options, String[] args) throws ParseException {
        String[] escaped = new String[args.length];
        for (int i = 0; i < args.length; i++) {
            boolean optionValue = i > 0 && takesValue(options, args[i - 1]);
            escaped[i] = !optionValue && NEGATIVE_NUMBER.matcher(args[i]).matches() ? ESCAPE + args[i] : args[i];
        }
        CommandLine cl = new DefaultParser().parse(options, escaped);
        List<String> positionals = new ArrayList<>();
        for (String a : cl.getArgList()) {
            positionals.add(!a.isEmpty() && a.charAt(0) == ESCAPE ? a.substring(1) : a);
        }
        for (Option o : cl.getOptions()) {
            if (o.getValue() != null && !o.getValue().isEmpty() && o.getValue().charAt(0) == ESCAPE) {
                throw new ParseException("Invalid value for --" + o.getLongOpt());
            }
        }
        return new Parsed(cl, positionals);
    }

    private static boolean takesValue(Options options, String token) {
        if (!token.startsWith("-") || token.contains("=")) {
            return false;
        }
        Option o = options.getOption(token.replaceFirst("^--?", ""));
        return o != null && o.hasArg();
    }

    private static String required(CommandLine cl, String option) throws UsageException {
        String value = cl.getOptionValue(option);
        if (value == null || value.trim().isEmpty()) {
            throw new UsageException("Missing required option: --" + option);
        }
        return value.trim();
    }

    private static int integer(String value, String what) throws UsageException {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw new UsageException("Invalid " + what + ": '" + value + "' is not a whole number");
        }
    }

    private static Date date(CommandLine cl, String option) throws UsageException {
        String value = cl.getOptionValue(option);
        SimpleDateFormat f = new SimpleDateFormat(DATE_FORMAT);
        f.setLenient(false);
        ParsePosition pos = new ParsePosition(0);
        Date d = value == null ? null : f.parse(value.trim(), pos);
        if (d == null || pos.getIndex() != value.trim().length()) {
            throw new UsageException("Invalid date for --" + option + ": '" + value + "' (expected " + DATE_FORMAT + ")");
        }
        return d;
    }

    private static void checkRange(Date from, Date to) throws UsageException {
        if (to.before(from)) {
            throw new UsageException("--to must not be before --from");
        }
    }

    private static Date nextDay(Date d) {
        Calendar c = Calendar.getInstance();
        c.setTime(d);
        c.add(Calendar.DAY_OF_MONTH, 1);
        return c.getTime();
    }

    /** The exception's message with the database password and URL credentials masked. */
    private static String describe(Exception e, AppConfig config) {
        String message = e.getMessage();
        if (message == null || message.isEmpty()) {
            return e.getClass().getSimpleName();
        }
        String password = config == null ? null : config.get("db.password", null);
        return Redaction.scrub(message, password);
    }

    private static void rollbackQuietly(Connection conn, Exception cause) {
        try {
            conn.rollback();
        } catch (SQLException rollbackFailure) {
            cause.addSuppressed(rollbackFailure);
        }
    }
}
