# Manufacturing ERP Enhancement Suite

A Java 8 command-line tool that imports production orders from a simulated SAP system,
schedules them onto machines by priority and due date while reserving raw materials from
stock, records quality inspections, and prints a production report and a KPI summary. All
data lives in an Oracle-style schema that runs on H2 in Oracle compatibility mode.

Personal project built on the 2017-era stack (Java 8, Maven 3.5, H2 in Oracle mode, ABAP reference).

## Status

**Implemented**

- Oracle-style schema with sequences, routing, bill of materials and an inventory movement
  ledger, plus a matching drop script, loaded from the classpath — `sql/schema.sql`,
  `sql/drop.sql`, `SchemaLoader.java`; tested in `SchemaLoaderTest.java` and `SchemaIT.java`.
- Configuration file with `${ENV_VAR}` substitution and `-D` overrides; connection and CLI
  errors never print the database password or credentials embedded in the JDBC URL —
  `config/application.properties`, `AppConfig.java`, `Redaction.java`, `Database.java`;
  tested in `AppConfigTest.java`, `RedactionTest.java`, `DatabaseTest.java` and `MainTest.java`.
- Production scheduler: open orders due in a window are sorted by priority then due date,
  placed on the earliest-free operational machine of the routed type, sized from the
  routing, checked and reserved against the bill of materials, and committed in one
  transaction; unplaceable orders are returned with `NO_MACHINE`, `NO_ROUTING`,
  `NO_BOM` or `INSUFFICIENT_MATERIAL` (also when a material need exceeds the `int` range), and negative
  order or BOM quantities fail the command — `SchedulePlanner.java`, `ProductionScheduler.java`; tested in
  `SchedulePlannerTest.java` and `ProductionSchedulerTest.java`.
- Missing bill of materials: a product with a routing but no BOM lines is skipped with
  `NO_BOM` and nothing is reserved, because a missing BOM looks the same as an empty one. A
  product that really consumes no raw materials is declared with
  `product_routing.bom_required = 'N'` and is then scheduled without a stock check —
  `Routing.java`, `RoutingDao.java`, `sql/schema.sql`; tested in `SchedulePlannerTest.java`
  and `DaoTest.java`.
- Inventory manager: receive, issue, reserve and release stock, each writing a ledger row;
  available stock is on-hand minus reserved; negative stock and on-hand overflow are rejected;
  materials at or below reorder level are listed — `InventoryManager.java`; tested in
  `InventoryManagerTest.java` and `DaoTest.java`.
- Quality control: record PASS/FAIL inspections with defect counts, pass rate per order and
  overall, and a compliance report of orders below `quality.check.threshold` plus completed
  orders that were never inspected (these make the report non-compliant) —
  `QualityControl.java`, `ComplianceReport.java`; tested in `QualityControlTest.java`.
- SAP production-order import from AUFK/AFKO-shaped CSV fixtures behind the
  `SapOrderSource` interface, with SAP status mapping and an UPDATE-then-INSERT upsert; a
  re-import keeps local priority and leaves already scheduled orders scheduled, so nothing is
  booked or reserved twice. When SAP changes the quantity or material of an order that is
  still scheduled, its slot keeps its start and gets a new end time and its reservations are
  topped up or released to match; when the longer run would overlap the next run on the
  machine, the extra stock is not available, or the product no longer has a routing to that
  machine type or a BOM, every reservation of the order is released, its slot is deleted and
  it goes back to `OPEN` for the next `schedule` run. `import-sap` lists such orders as
  `RESIZED` or `UNSCHEDULED` —
  `FakeSapGateway.java`, `SapOrderImporter.java`, `ScheduleResizer.java`, `aufk.csv`,
  `afko.csv`; tested in `FakeSapGatewayTest.java`, `SapOrderImporterTest.java`,
  `SapReimportResizeTest.java` and `MainTest.java`.
- Java port of the `Z_PRODUCTION_REPORT` ABAP report: totals, completed orders,
  efficiency rounded HALF_UP to two decimals and the fixed-column order listing —
  `ProductionReport.java`; tested in `ProductionReportTest.java` against the golden file
  `expected_plant1000.txt`.
- KPI summary as text or CSV: orders by status, scheduled machine hours, materials below
  reorder level, overall pass rate (`n/a` when no checks exist), non-compliant orders and
  completed orders without checks — `KpiService.java`,
  `KpiSnapshot.java`; tested in `KpiServiceTest.java`.
- Command-line interface in a single shaded jar with the commands `init-db`, `seed`,
  `import-sap`, `schedule`, `inventory`, `quality`, `report` and `kpi` — `Main.java`,
  `sql/sample_data.sql`; tested in `MainTest.java` and `EndToEndIT.java`.
- Dockerised build, test and demo: an `app` image with OpenJDK 8u131 and Maven 3.5.0, and a
  `db` image running an H2 TCP server in Oracle mode — `docker/app/Dockerfile`,
  `docker/h2/Dockerfile`, `docker-compose.yml`, `Makefile`; exercised by `SchemaIT.java`
  and `EndToEndIT.java`. Both downloads in the images are checksum-verified
  (`DockerfilesTest.java`), and no compose service publishes a port outside `127.0.0.1`
  (`ComposePortsTest.java`, run against the rendered `docker compose config`).

**Not implemented / known limitations**

- SAP ERP is simulated by `FakeSapGateway` (CSV fixtures); never run against a real SAP system.
  There is no RFC or SAP JCo connectivity, and SAP order status is flattened to one column.
- Oracle Database is simulated by H2 1.4.195 in Oracle mode. The SQL is restricted to the
  subset both accept (no `MERGE`, no `IF EXISTS`) and has not been run on a real Oracle
  database; there is no Oracle JDBC driver in the build.
- The ABAP report is reference source only and is not executed. Its logic is re-implemented
  and tested in Java; the ABAP itself is syntax-unverified.
- No PL/SQL stored procedures; that logic lives in the Java service layer.
- No data warehouse, ETL or star schema; reporting is a set of KPI queries.
- No real-time inventory tracking; stock changes only through batch CLI commands.
- No graphical dashboard or web UI; the KPI summary is text or CSV only.
- No scheduler daemon; scheduling is a one-shot CLI command.
- Scheduling is greedy (priority, then due date, earliest-free machine), assumes machines run
  24 hours a day with no shifts, setup times, maintenance windows or multi-plant capacity
  calendars, and uses one routing step per product.
- Single-user CLI with no authentication and no concurrency control beyond one database
  transaction per command.
- The H2 TCP server is lab software: it accepts any client on the compose network, creates a
  database on first connect and uses the `DB_PASSWORD` value (empty unless set). It publishes
  no host port and is reachable only from the compose network.
- An SAP re-import resizes only orders that are still `SCHEDULED`. Reservations of an order
  SAP reports as in progress or completed are left as they are, and a changed SAP finish date
  does not move a slot.
- A database created before the `product_routing.bom_required` column existed has to be
  recreated with `init-db --reset` (or given the column with `ALTER TABLE`); there are no
  schema migrations.
- `init-db` and `init-db --reset` run DDL, which Oracle and H2 commit implicitly, so a failure
  part-way through a reset is not rolled back and the dropped data is gone. `make demo` resets
  the `erp` database on every run.
- Anyone who can reach the H2 TCP server can run arbitrary SQL, including H2's
  `CREATE ALIAS` (Java code in the database container); that is why it stays on the compose
  network.

## Built with

- **Java 8** (OpenJDK 8u131) with **Apache Maven 3.5.0**
- **H2 Database 1.4.195** (Oracle mode), **Apache Commons CLI 1.4**, **Apache Commons CSV 1.4**
- **JUnit 4.12** with Hamcrest core 1.3; **SnakeYAML 1.18** (tests only, reads the compose files)
- Maven plugins: compiler 3.6.1, surefire 2.20, failsafe 2.20, shade 3.0.0, jar 3.0.2,
  resources 3.0.2, enforcer 1.4.1
- Docker images `openjdk:8u131-jdk` (build and CLI) and `openjdk:8u131-jre` (H2 server),
  Docker Compose file format 3

## Running it

Everything runs in Docker images from the project's era, so nothing needs installing locally beyond Docker.

```bash
docker compose up -d db  # start the H2 database server
make demo                # build the jar, then init-db, seed, import-sap, schedule, quality, report, kpi
```

## Tests

```bash
make test                # runs the suite inside the period image
```

Unit and H2-backed tests cover scheduling, inventory, quality, the SAP import and the report port, plus CLI integration tests against the H2 server; nothing is tested against real SAP or Oracle.

## Layout

```
.gitignore
Makefile
abap/
  Z_PRODUCTION_REPORT.abap
config/
  application.properties
docker-compose.yml
docker/
  app/
    Dockerfile
  h2/
    Dockerfile
docs/
  IMPLEMENTATION_PLAN.md
  SPEC.md
pom.xml
sql/
  drop.sql
  sample_data.sql
  schema.sql
src/
  main/
    java/
      com/
        example/
          erp/
            cli/
              Main.java
            config/
              AppConfig.java
              ConfigException.java
              Redaction.java
            db/
              BomDao.java
              Database.java
              MachineDao.java
              MaterialDao.java
              OrderDao.java
              QualityDao.java
              RoutingDao.java
              ScheduleDao.java
              SchemaLoader.java
              Sequences.java
            inventory/
              InsufficientStockException.java
              InventoryManager.java
            model/
              BomLine.java
              InventoryMovement.java
              Machine.java
              Material.java
              ProductionOrder.java
              QualityCheck.java
              Routing.java
              ScheduleEntry.java
            quality/
              ComplianceReport.java
              QualityControl.java
            report/
              KpiService.java
              KpiSnapshot.java
              ProductionReport.java
            sap/
              FakeSapGateway.java
              SapOrderImporter.java
              SapOrderSource.java
              SapProductionOrder.java
              SapStatus.java
            schedule/
              PlannedEntry.java
              ProductionScheduler.java
              SchedulePlanner.java
              ScheduleResizer.java
              ScheduleResult.java
              SkipReason.java
    resources/
      sap-fixtures/
        afko.csv
        aufk.csv
  test/
    java/
      com/
        example/
          erp/
            build/
              ComposePortsTest.java
              DockerfilesTest.java
            cli/
              MainTest.java
            config/
              AppConfigTest.java
              RedactionTest.java
            db/
              DaoTest.java
              DatabaseTest.java
              SchemaLoaderTest.java
              TestDatabase.java
            inventory/
              InventoryManagerTest.java
            it/
              DbWait.java
              EndToEndIT.java
              SchemaIT.java
            model/
              ModelTest.java
            quality/
              QualityControlTest.java
            report/
              KpiServiceTest.java
              ProductionReportTest.java
            sap/
              FakeSapGatewayTest.java
              SapOrderImporterTest.java
              SapReimportResizeTest.java
            schedule/
              ProductionSchedulerTest.java
              SchedulePlannerTest.java
    resources/
      report/
        expected_plant1000.txt
      sql/
        test_fails_after_missing.sql
```
