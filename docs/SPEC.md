# Manufacturing ERP Enhancement Suite — Specification

Target period: February–June 2017. All tooling and dependencies are pinned to releases
available on or before 2017-06-30.

## Problem

A discrete manufacturer runs its core ERP on SAP and keeps an Oracle reporting database
next to it. Planners need three things SAP does not give them out of the box:

1. A **production schedule** that assigns open production orders to machines, ordered by
   priority and due date, and that refuses orders whose materials are not in stock.
2. **Inventory tracking** of raw materials: stock on hand, reservations for scheduled
   orders, a movement ledger, and a list of materials below their reorder level.
3. **Quality control records**: inspection results per order and a compliance report that
   flags orders whose pass rate is under a configured threshold.

Production orders originate in SAP (tables AUFK/AFKO) and are reported on by a custom ABAP
report (`Z_PRODUCTION_REPORT`). This project is a Java 8 middleware that imports those
orders, runs the three modules above against an Oracle-style schema, and prints a
combined KPI summary. SAP and Oracle are not available, so both are replaced by named
local stand-ins (see "Simulated/mocked integrations").

## In scope

1. **Oracle-style schema** (`sql/schema.sql`) — orders, machines, routings, bill of
   materials, material inventory, inventory movements, schedule, quality checks. Written in
   the subset of Oracle 12c SQL that H2 1.4.195 in `MODE=Oracle` also accepts
   (`VARCHAR2`, `NUMBER`, `CLOB`, `SYSTIMESTAMP`, sequences + `SELECT seq.NEXTVAL FROM dual`,
   `DROP TABLE ... CASCADE CONSTRAINTS`). A matching `sql/drop.sql` resets the schema.
   Both scripts (and `sql/sample_data.sql`) are packaged as classpath resources under
   `sql/`, so the jar works from any working directory.
2. **Configuration** (`config/application.properties`) — JDBC URL/user/password with
   `${ENV_VAR}` substitution, SAP fixture location, simulated SAP system/client (printed in
   the report header), quality threshold, scheduling time zone and planning limit
   (`schedule.timezone`, `schedule.max.days`, both optional); overridable via `-D` system properties. Connection
   errors and CLI error messages never contain the password or credentials embedded in the
   JDBC URL (`Redaction`).
3. **Production scheduler** — loads OPEN orders due in a date window, sorts by priority
   (desc) then due date (asc) and places each order whole or not at all. Every step of
   the product routing (in `step_no` order) goes to the operational machine of the step's
   machine type that finishes it earliest, starting no earlier than the horizon start, the
   end of the previous step and the end of the machine's latest booking. Run time is
   `ceil(quantity × minutes_per_unit)` working minutes, preceded by `ceil(setup_minutes)` when
   the machine last ran a different product (or nothing) and the quantity is not zero.
   Working time comes from the machine calendar (`MachineCalendar`): its weekly
   `machine_shifts` windows in `schedule.timezone`, minus its `machine_downtime` windows; a
   machine without shift rows works around the clock. A run pauses whenever working time
   ends and resumes at the next working instant; a setup is never split. Ties go to the
   lower machine id. The scheduler checks and reserves materials from the bill of
   materials, persists one schedule row per contiguous SETUP or RUN segment and marks
   orders `SCHEDULED` in one transaction. Orders that cannot be placed are returned with a
   reason (`NO_MACHINE`, `NO_ROUTING`, `INSUFFICIENT_MATERIAL`, or `NO_CAPACITY` when a step
   cannot end within `schedule.max.days` of the horizon start, default 90); placed orders
   that end after the midnight following their due date are reported as late. A material
   need that does not fit in an `int` counts as `INSUFFICIENT_MATERIAL`; a negative order
   quantity, BOM quantity per unit, setup or run time fails the command instead of being
   planned. Work is only appended after a machine's latest booking (no back-filling), so a
   re-run queues behind existing rows, and the last scheduled product per machine carries
   over to decide the next setup.
4. **Inventory manager** — receive, issue, reserve and release stock; every change writes
   an `inventory_movements` row; available = on-hand − reserved; list of materials at or
   below reorder level; rejects negative stock.
5. **Quality control** — record an inspection (type, result PASS/FAIL, defects, notes),
   pass rate per order and overall, compliance report listing orders under
   `quality.check.threshold` (default 95 %) and, separately, `COMPLETED` orders that have no
   inspection at all (such an order makes the report non-compliant; missing checks are never
   counted as passed).
6. **SAP production-order import from a fake SAP gateway** — `SapOrderSource` interface;
   `FakeSapGateway` reads AUFK/AFKO-shaped CSV fixtures; `SapOrderImporter` maps SAP
   system status to local status and upserts into `production_orders`. The upsert is
   `UPDATE production_orders ... WHERE order_id = ?` followed by an `INSERT` when the update
   count is 0, in the caller's transaction. Oracle `MERGE INTO ... USING ... WHEN MATCHED`
   is rejected by H2 1.4.195 in Oracle mode, and H2's `MERGE ... KEY(...)` is not valid
   Oracle, so neither is used. A re-import keeps an existing order's local priority, and an
   order already `SCHEDULED` stays `SCHEDULED` while SAP still reports it as open, so the
   scheduler never books or reserves materials for it twice; SAP progress (`IN_PROGRESS`,
   `COMPLETED`) still overrides.
7. **Production report (Java port of `Z_PRODUCTION_REPORT`)** — selection by plant and
   start-date range, total orders, completed (confirmed yield > 0), efficiency % (2
   decimals, HALF_UP), fixed-column order listing matching the ABAP `WRITE` layout, and a
   header line naming the simulated SAP system and client from `sap.system`/`sap.client`.
   The ABAP source stays in the repo as the reference implementation.
8. **KPI summary** (the trimmed "unified dashboard") — one text/CSV view of: orders by
   status, scheduled machine hours per machine over the horizon, materials below reorder
   level, overall quality pass rate (`n/a` / empty when no checks exist, never 0.00), number of
   non-compliant orders and number of completed orders without checks.
9. **CLI** — single shaded jar, `java -jar manufacturing-erp.jar <command>` with commands
   `init-db [--reset]`, `seed`, `import-sap`, `schedule`, `inventory`, `quality`, `report`,
   `kpi`.
10. **Dockerised build, test and demo** — `make test` runs unit + integration tests in
    the `app` image (`docker/app/Dockerfile`: `openjdk:8u131-jdk` + Apache Maven 3.5.0);
    integration tests run against an H2 TCP server container in Oracle mode using their own
    database (`erp_it`); `make demo` runs the full CLI flow against the `erp` database,
    starting with `init-db --reset` so it can be repeated.

## Out of scope

| Original README item | Reason |
|---|---|
| Real SAP ERP 6.0 system / RFC connectivity (SAP JCo) | Proprietary and licensed; JCo is not on Maven Central. Replaced by `FakeSapGateway`. |
| Executing the ABAP report | Needs an SAP application server. Kept as reference source; its logic is ported to Java and tested there. |
| Real Oracle Database 12c and the `ojdbc7` driver | No Oracle JDBC driver was published on Maven Central within the period (the existing pom's `com.oracle:ojdbc7:12.1.0.2` returns 404; the `com.oracle.database.jdbc` artifacts were first published 2019–2020 and would fail the period check), and the unofficial XE images (e.g. `wnameless/oracle-xe-11g`) are 11g, not 12c, and licence-encumbered. H2 Oracle mode is used instead. |
| `sql/stored_procedures.sql` (PL/SQL) | PL/SQL cannot run on H2; the equivalent logic lives in the Java service layer where it is tested. |
| "Data warehouse" | A reporting schema plus KPI queries is the realistic solo core; no ETL/star schema. |
| "Real-time" inventory tracking | Batch CLI updates only; no event stream or push. |
| Graphical "unified dashboard" | Trimmed to the text/CSV KPI summary (feature 8); no web UI. |
| Periodic scheduler daemon (`scheduler.interval.minutes`) | One-shot CLI run; cron can call it. Key removed from config. |
| SAP host connectivity (`sap.host`) | No SAP connection exists; key removed from config. `sap.system`/`sap.client` are kept only as labels for the report header. |
| Business-impact figures (scheduling %, stockout %, reporting-time %) | Unmeasured claims; not carried over. |
| Multi-plant capacity calendars, setup matrices, finite-capacity optimisation | Beyond a solo core; scheduling is greedy with machine shift calendars, downtime, product-change setups and multi-step routings, one time zone for all calendars. |

## Architecture

```
                 +--------------------------+
 classpath:      |  FakeSapGateway          |  (stands in for SAP ERP 6.0:
 sap-fixtures/   |  implements SapOrderSource|   AUFK/AFKO production orders)
 aufk.csv  ----> |                          |
 afko.csv        +------------+-------------+
                              |
             +----------------+----------------+
             v                                 v
   +-------------------+             +--------------------+
   | SapOrderImporter  |             | ProductionReport   |  (Java port of
   | status map/upsert |             | Z_PRODUCTION_REPORT)|  ABAP report)
   +---------+---------+             +--------------------+
             |
             v                       CLI (Main, commons-cli)
   +---------------------------------------------------------------+
   | ProductionScheduler --> SchedulePlanner (pure, no JDBC)       |
   |        |                                                       |
   |        +--> InventoryManager (reserve/issue/receive, ledger)  |
   | QualityControl            KpiService                          |
   +------------------------------+--------------------------------+
                                  | DAOs (plain JDBC, PreparedStatement)
                                  v
             +----------------------------------------------+
             | H2 1.4.195, MODE=Oracle  (stands in for       |
             | Oracle 12c): jdbc:h2:mem (unit tests),         |
             | tcp://db:9092/erp_it (ITs), tcp://db:9092/erp  |
             | (demo)                                         |
             +----------------------------------------------+
```

Data flow for a normal run: `init-db --reset` applies `sql/drop.sql` (missing-object
errors ignored) then `sql/schema.sql` → `seed` loads `sql/sample_data.sql` (machines,
routings, BOM, stock) → `import-sap` pulls orders from
the fake gateway → `schedule` plans and reserves → `quality` records inspections →
`report` / `kpi` print results.

Package layout (`com.example.erp`): `config` (AppConfig), `db` (Database, SchemaLoader,
DAOs), `model` (POJOs), `schedule` (SchedulePlanner, ProductionScheduler),
`inventory` (InventoryManager), `quality` (QualityControl), `sap` (SapOrderSource,
FakeSapGateway, SapOrderImporter, SapProductionOrder), `report` (ProductionReport,
KpiService), `cli` (Main).

## Data model & interfaces

### Schema (`sql/schema.sql`)

| Table | Columns (key ones) |
|---|---|
| `production_orders` | `order_id VARCHAR2(20) PK`, `product_id`, `plant VARCHAR2(4)`, `quantity NUMBER(10)`, `confirmed_qty NUMBER(10) DEFAULT 0`, `priority NUMBER(2) DEFAULT 5`, `status VARCHAR2(20) DEFAULT 'OPEN'` (OPEN, SCHEDULED, IN_PROGRESS, COMPLETED), `due_date DATE`, `source VARCHAR2(10) DEFAULT 'LOCAL'` (LOCAL, SAP), `created_at`, `updated_at` |
| `machines` | as existing (`machine_id`, `machine_type`, `capacity_per_hour`, `status`, `location`, `last_maintenance`) |
| `product_routing` | `(product_id, step_no) PK`, `step_no NUMBER(3) DEFAULT 1`, `machine_type`, `setup_minutes NUMBER(6,2) DEFAULT 0`, `minutes_per_unit NUMBER(6,2)` |
| `machine_shifts` | `(machine_id, day_of_week, start_minute) PK`, `machine_id FK`, `day_of_week NUMBER(1)` (1 = Monday … 7 = Sunday), `start_minute`, `end_minute NUMBER(4)` (minutes from midnight in `schedule.timezone`, `0 <= start < end <= 1440`; a night shift is two rows) |
| `machine_downtime` | `downtime_id NUMBER(19) PK` (from `seq_downtime`), `machine_id FK`, `start_time`, `end_time` (after start), `reason VARCHAR2(100)` |
| `bill_of_materials` | `(product_id, material_id) PK`, `qty_per_unit NUMBER(10,3)` |
| `material_inventory` | existing columns + `quantity_reserved NUMBER(10) DEFAULT 0` |
| `inventory_movements` | `movement_id NUMBER(19) PK` (from `seq_movement`), `material_id FK`, `movement_type` (RECEIPT, ISSUE, RESERVE, RELEASE), `quantity`, `order_id NULL`, `created_at` |
| `production_schedule` | `schedule_id NUMBER(19) PK` (from `seq_schedule`), `order_id FK`, `machine_id FK`, `step_no NUMBER(3) DEFAULT 1`, `segment_type` (SETUP, RUN), `start_time`, `end_time`, `status`; one row per contiguous segment |
| `quality_checks` | `check_id NUMBER(19) PK` (from `seq_quality_check`), `order_id FK`, `inspector_id`, `check_type`, `result` (PASS/FAIL), `defects_found`, `notes CLOB`, `checked_at` |

IDs come from `SELECT seq_x.NEXTVAL FROM dual` in the DAO (valid in Oracle and H2). The
existing `GENERATED ALWAYS AS IDENTITY` columns do parse and work in H2 1.4.195 Oracle mode;
they are replaced anyway because the classic Oracle NEXTVAL-from-dual pattern gives the DAO
explicit IDs before a batch insert (`ScheduleDao.insertBatch`, movement rows), which
`getGeneratedKeys` does not reliably return for JDBC batches. Existing indexes are kept.

`sql/drop.sql` drops, in reverse FK order, `quality_checks`, `production_schedule`,
`inventory_movements`, `bill_of_materials`, `product_routing`, `machine_downtime`,
`machine_shifts`, `material_inventory`, `machines`, `production_orders` with
`DROP TABLE t CASCADE CONSTRAINTS`, then the four sequences with `DROP SEQUENCE`. Oracle has no `IF EXISTS`, so `SchemaLoader` runs this
script with "object not found" errors ignored (H2 codes 42102/90036, Oracle ORA-00942/
ORA-02289); every other error still fails.

### Scripts on the classpath

`pom.xml` declares `sql/` as a `<resource>` with `<targetPath>sql</targetPath>`, so
`schema.sql`, `drop.sql` and `sample_data.sql` are loaded by `SchemaLoader` through
`getResourceAsStream("/sql/<name>")` in tests, in the shaded jar and in the containers.

### Transaction ownership

`InventoryManager`, `QualityControl`, `SapOrderImporter` and all DAOs are constructed with
a `java.sql.Connection` (autocommit off) and never call `commit()` or `rollback()`. The
caller owns the transaction: `ProductionScheduler.generateSchedule` commits once after
planning, reserving, inserting schedule rows and updating order status, and rolls back on
any exception; every other CLI command commits on success and rolls back on failure in
`Main`. All methods that touch the database declare `throws SQLException`.

### Java interfaces (signatures)

```java
// schedule
List<PlannedEntry> SchedulePlanner.plan(List<ProductionOrder> orders, List<Machine> machines,
        Map<String, Routing> routings, Map<String, List<BomLine>> bom,
        Map<String, Integer> available, Date horizonStart);        // pure
ScheduleResult ProductionScheduler.generateSchedule(Date from, Date to) throws SQLException;
//   ScheduleResult { List<ScheduleEntry> scheduled; Map<String, Reason> skipped; }

// inventory
InventoryManager(Connection conn);                          // never commits
void InventoryManager.receive(String materialId, int qty) throws SQLException;
void InventoryManager.issue(String materialId, int qty, String orderId) throws SQLException;
void InventoryManager.reserve(String materialId, int qty, String orderId) throws SQLException;
// InsufficientStockException (unchecked, extends IllegalStateException) on shortfall,
// negative stock or non-positive qty; nothing is written in that case
void InventoryManager.release(String materialId, int qty, String orderId) throws SQLException;
int  InventoryManager.available(String materialId) throws SQLException;
List<Material> InventoryManager.belowReorderLevel() throws SQLException;

// quality
QualityControl(Connection conn, BigDecimal threshold);      // never commits
long QualityControl.record(QualityCheck check) throws SQLException; // result in {PASS, FAIL}, defects >= 0
BigDecimal QualityControl.passRate(String orderId) throws SQLException;  // null when no checks
BigDecimal QualityControl.overallPassRate() throws SQLException;
ComplianceReport QualityControl.complianceReport() throws SQLException; // orders below threshold, completed orders without checks

// sap
interface SapOrderSource { List<SapProductionOrder> fetchOrders(String plant, Date from, Date to); }
class FakeSapGateway implements SapOrderSource {
    FakeSapGateway(String fixtureLocation);
    // "classpath:<dir>" -> getResourceAsStream("/<dir>/aufk.csv"), works inside the shaded jar;
    // anything else     -> Files.newBufferedReader(Paths.get(fixtureLocation, "aufk.csv"))
}
SapOrderImporter(Connection conn, SapOrderSource source);  // never commits
int SapOrderImporter.importOrders(String plant, Date from, Date to) throws SQLException; // upsert count
void OrderDao.upsert(ProductionOrder o) throws SQLException; // UPDATE, then INSERT if 0 rows

// report
ProductionReport(String sapSystem, String sapClient);      // from sap.system / sap.client
ProductionReport.Summary ProductionReport.summarise(List<SapProductionOrder> orders);
String ProductionReport.format(ProductionReport.Summary s); // header: "SAP system DEV, client 100 (simulated)"
KpiSnapshot KpiService.snapshot(Date from, Date to) throws SQLException;

// db
void SchemaLoader.apply(Connection c, String resource) throws SQLException;   // e.g. "schema.sql"
void SchemaLoader.reset(Connection c) throws SQLException; // drop.sql (missing ignored) + schema.sql
```

### SAP fixture format (`src/main/resources/sap-fixtures/`)

- `aufk.csv`: `AUFNR,WERKS,AUART,STAT` — order number, plant, order type, simplified system
  status (real SAP keeps status in JEST; flattened here).
- `afko.csv`: `AUFNR,PLNBEZ,GAMNG,IGMNG,GSTRP,GLTRP` — material, order qty, confirmed
  yield, scheduled start/finish (`yyyyMMdd`, as SAP `DATS`).
- Status mapping: `CRTD`,`REL` → OPEN; `PCNF` → IN_PROGRESS; `CNF`,`TECO` → COMPLETED.
  Due date = `GLTRP`; priority defaults to 5.

### CLI

```
java -jar target/manufacturing-erp.jar [-c config/application.properties] <command> [options]
  init-db     [--reset]                     apply sql/schema.sql (--reset: sql/drop.sql first)
  seed                                      load sql/sample_data.sql
  import-sap  --plant 1000 --from 2017-03-01 --to 2017-03-31
  schedule    --from 2017-03-01 --to 2017-03-31
  inventory   list | below-reorder | receive <mat> <qty> | issue <mat> <qty> [--order id]
  quality     record --order id --type VISUAL --result PASS [--defects 0] [--inspector id]
              | report
  report      --plant 1000 --from 2017-03-01 --to 2017-03-31   (ABAP-port output)
  kpi         --from 2017-03-01 --to 2017-03-31 [--csv]
```

Exit codes: 0 success, 1 usage error, 2 data/validation error. SQL scripts are read from
the classpath (`/sql/*.sql`), the SAP fixtures from `sap.fixture.dir`; only the `-c`
config file is read relative to the working directory.

### Config (`config/application.properties`)

```
db.url=jdbc:h2:tcp://db:9092/erp;MODE=Oracle
db.username=erp_user
db.password=${DB_PASSWORD}
sap.gateway=fake
sap.fixture.dir=classpath:sap-fixtures
sap.client=100
sap.system=DEV
quality.check.threshold=95
```

`sap.fixture.dir` accepts `classpath:<dir>` (the default; fixtures live in
`src/main/resources/sap-fixtures/` and ship inside the jar) or a filesystem directory.
`sap.system` and `sap.client` are read only by `ProductionReport` for its header line.
Integration tests override `db.url` via `-Ddb.url` from `ERP_IT_DB_URL`.

## Stack & pinned versions

| Component | Version | Released | Why it was the popular choice then |
|---|---|---|---|
| Java (OpenJDK) | 8u131 (Debian `8u131-b11-2`) | 2017-04-18 | Java 8 was the current LTS-in-practice; Java 9 not GA until Sept 2017. Supplied by `openjdk:8u131-jdk`. |
| Apache Maven | 3.5.0 | 2017-04-03 (Central; announced 2017-04-07) | Current Maven 3 line; standard Java build tool in enterprise shops. Installed from the archive.apache.org binary tarball (SHA-1 `878b8b93a8f9685aefba5c21a17b46eb141b1122`). |
| H2 Database | 1.4.195 | 2017-04-23 | De-facto embedded test DB for JDBC code, with an Oracle compatibility mode. The server image checks the jar's SHA-256 `b99ea1f785c62b2a021664e72de696f8ea896f0da392a1c7baa3d4d47020b126`. |
| Apache Commons CLI | 1.4 | 2017-03-09 | Most common CLI parser for plain Java tools. |
| Apache Commons CSV | 1.4 | 2016-05-25 | Standard Apache CSV parser; used to read the SAP fixtures. |
| JUnit | 4.12 | 2014-12-04 | JUnit 5 was not GA until Sept 2017. |
| Hamcrest core | 1.3 | 2012-07-09 | Matchers bundled with JUnit 4.12. |
| SnakeYAML (test scope) | 1.18 | 2017-02-22 | Standard Java YAML parser; reads the compose files in `ComposePortsTest`. |
| maven-compiler-plugin | 3.6.1 | 2017-01-13 | Current release. |
| maven-surefire-plugin | 2.20 | 2017-04-08 | Current release (unit tests). |
| maven-failsafe-plugin | 2.20 | 2017-04-08 | Current release (`*IT` integration tests). |
| maven-shade-plugin | 3.0.0 | 2017-01-24 | Current release; builds the runnable fat jar. |
| maven-jar-plugin | 3.0.2 | 2016-06-18 | Current release. |
| maven-resources-plugin | 3.0.2 | 2016-12-05 | Current release. |
| maven-enforcer-plugin | 1.4.1 | 2015-08-23 | Current release; enforces Java 1.8 / Maven 3.5. |
| maven-dependency-plugin | 3.0.1 | 2017-05-11 | Only used, fully qualified, by the T1 dependency-resolution smoke check (the unqualified `dependency:get` would pull a current plugin that needs Maven 3.6.3). |
| Docker Compose file format | 3 | Compose 1.13, 2017-05 | Current compose format at the time. |

Logging stays on `java.util.logging` (as in the existing code) to avoid extra dependencies.
All Maven coordinates above, including `org.apache.maven:apache-maven:3.5.0`, were checked
with `tools/check_period.py` (exit 0, 14 checked; plugins were checked by listing them as
dependencies in a scratch pom). Plugins not pinned in `pom.xml` (clean, install) take the
defaults bound by Maven 3.5.0 itself.

## Docker images

| Image | Use | Verified |
|---|---|---|
| `openjdk:8u131-jdk` | base of `docker/app/Dockerfile` (`app` service): adds the Apache Maven 3.5.0 binary tarball via `ADD https://archive.apache.org/dist/maven/maven-3/3.5.0/binaries/apache-maven-3.5.0-bin.tar.gz`, checks its SHA-1, extracts to `/opt/maven`; used for build, unit + integration tests and the CLI demo | HTTP 200; image config `JAVA_VERSION=8u131`, `JAVA_DEBIAN_VERSION=8u131-b11-2`, `CA_CERTIFICATES_JAVA_VERSION=20170531+nmu1`. Tarball URL HTTP 200. |
| (rejected) `maven:3.5.0-jdk-8`, `maven:3-jdk-8` | — | Tags exist (HTTP 200), but the surviving `3.5.0-jdk-8` image ships JDK 8u141 (released 2017-07-18, after the period); no surviving `maven:3.5.0` tag has 8u131. |
| `openjdk:8u131-jre` | base of `docker/h2/Dockerfile` — H2 1.4.195 TCP server (`org.h2.tools.Server -tcp -tcpAllowOthers -tcpPort 9092 -baseDir /data`); the jar's SHA-256 is checked after download. No host port is published: the server is reachable only on the compose network | HTTP 200. Note `openjdk:8-jre` now returns 404, so the dated tag is used. |

## Simulated/mocked integrations

| Real system | Stand-in | Notes |
|---|---|---|
| SAP ERP 6.0 (AUFK/AFKO via RFC) | `FakeSapGateway` — CSV fixtures behind the `SapOrderSource` interface | No SAP connectivity exists in the code. Status is simplified to one column. |
| SAP ABAP runtime | Not run. `abap/Z_PRODUCTION_REPORT.abap` is reference source; its logic is re-implemented and tested as `ProductionReport`. | |
| Oracle Database 12c + ojdbc7 | H2 1.4.195 in `MODE=Oracle` — in-memory for unit tests, TCP server container (`db` service) for integration tests (`erp_it` database) and demo (`erp` database) | SQL restricted to the Oracle/H2 common subset (no `MERGE`, no `IF EXISTS`); not verified against a real Oracle. |

## Existing code inventory

| File | Decision | Reason |
|---|---|---|
| `README.md` | refactor | Regenerated from `tools/readme_template.md` in the last task with honest status and a generated layout. |
| `abap/Z_PRODUCTION_REPORT.abap` | refactor | Keep as reference; the `SELECT` uses unqualified `aufnr` (ambiguous in the AUFK/AFKO join), selects `matnr` (in neither table; the material is `AFKO-PLNBEZ`) and uses `INTO TABLE` against a mismatched structure. Fix to `SELECT aufk~aufnr afko~plnbez AS matnr afko~gamng afko~igmng afko~gstrp afko~gltrp INTO CORRESPONDING FIELDS OF TABLE gt_production`, drop the never-filled `status` field and unused `AFVC`. Remains unexecuted and syntax-unverified. |
| `config/application.properties` | refactor | Replace Oracle driver/URL with H2 Oracle-mode URL, add fake-SAP fixture keys, drop unused `scheduler.interval.minutes` and `sap.host`; keep `sap.client`/`sap.system` as report-header labels. |
| `pom.xml` | refactor | Remove `ojdbc7` (404 on Maven Central); add pinned H2, commons-cli, commons-csv and pinned plugins (surefire, failsafe, shade, enforcer). |
| `sql/schema.sql` | refactor | Keep the five tables; replace `GENERATED ALWAYS AS IDENTITY` with sequences, add plant/confirmed_qty/source, reserved stock, routing, BOM and movement tables. |
| `src/main/java/com/example/erp/ProductionScheduler.java` | refactor | Good skeleton (priority sort, JDBC, batch insert), but it does not compile: missing `ProductionOrder`, `Machine`, `ScheduleEntry`, `getRequiredMachineType`, and `import java.sql.*; import java.util.*;` make the bare `Date` ambiguous (`java.util.Date` vs `java.sql.Date`, 9 javac errors). Material checks are stubs and `nextAvailable` can be null. Add `import java.util.Date;` first (T1), then split into pure `SchedulePlanner` + JDBC orchestration in the `schedule` package. |

No file is deleted.

## Test strategy

- **Unit tests (surefire, `*Test.java`)** — pure logic without a DB: `SchedulePlanner`
  (priority/due ordering, machine choice, durations, material shortfall, skip reasons),
  `AppConfig` (env/system-property overrides), `FakeSapGateway` parsing and status mapping
  from both `classpath:` and filesystem fixture locations, `ProductionReport` (counts,
  efficiency rounding, zero-order case, SAP system/client header, golden text output).
- **DB tests (surefire)** — `SchemaLoader` (apply, reset twice, drop on an empty DB),
  DAOs (including `OrderDao.upsert` insert-then-update), `InventoryManager`,
  `QualityControl`, `ProductionScheduler`, `SapOrderImporter`, `KpiService` against a fresh
  `jdbc:h2:mem:<uuid>;MODE=Oracle` with `sql/schema.sql` applied per test.
- **Integration tests (failsafe, `*IT.java`)** — run in the compose stack against the
  `db` H2 TCP container using `jdbc:h2:tcp://db:9092/erp_it;MODE=Oracle`: schema reset,
  full CLI flow (`init-db --reset → seed → import-sap → schedule → quality → kpi`) through
  `Main`, asserting DB state and output. The demo's `erp` database is never touched by tests.
- `make test` = `docker compose run --rm app mvn -B verify` (compose starts `db` once it
  exists, from T13). No test needs network access beyond Maven Central for dependency
  download.

## Known limitations that will remain

- SAP and Oracle are simulated; the SQL is only proven on H2's Oracle mode.
- The ABAP report is never executed.
- Scheduling is greedy (priority then due date, earliest-free machine), assumes machines run
  24h with no shifts, setup times or maintenance windows, and uses one routing step per
  product.
- Single-user CLI; no authentication, no concurrency control beyond one DB transaction per
  command.
- The H2 TCP server is lab software: it accepts any client on the compose network, creates a
  database on first connect, and uses the `${DB_PASSWORD}` value (empty unless set). It is not
  published on any host port, and `ComposePortsTest` fails if a published port is ever bound to
  anything but `127.0.0.1`.
- An SAP re-import that changes the quantity of an already scheduled order does not resize
  its schedule entry or reservations.
- KPI "dashboard" is text/CSV only.
