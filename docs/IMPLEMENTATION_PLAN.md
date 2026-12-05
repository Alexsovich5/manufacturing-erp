# Manufacturing ERP Enhancement Suite — Implementation Plan

Each task is one commit and leaves `make test` green. Commands run from the repo root;
everything executes inside the `app` image built from `docker/app/Dockerfile`
(`openjdk:8u131-jdk` + Apache Maven 3.5.0) and, from T13, the `db` H2 container.
See `docs/SPEC.md` for the design these tasks implement.

Conventions:
- `make test` = `$(COMPOSE) run --rm app mvn -B $(MVN_ARGS) verify`
  (`COMPOSE ?= docker compose`; set `COMPOSE=docker-compose` for Compose v1).
- A test class "ran" is proven by its surefire/failsafe report file existing after
  `make test`; every acceptance command checks the report of every test class the task
  creates.
- Commit messages are exactly the text given per task: no `Co-Authored-By` or other author
  trailers, and no mention of Claude or Anthropic.
- DAOs and services take a `Connection` and never commit or roll back; the CLI command or
  `ProductionScheduler` owns the transaction (SPEC "Transaction ownership").

---

## T1 — Scaffold Docker build, Makefile and test harness

**Goal:** `make test` runs Maven inside the period image from the first commit, the
image can resolve dependencies from Maven Central, and the existing scheduler compiles.
This commit also adds `docs/SPEC.md` and `docs/IMPLEMENTATION_PLAN.md`.

**Files**
- add `docs/SPEC.md`, `docs/IMPLEMENTATION_PLAN.md` (currently untracked).
- modify `pom.xml` — drop `ojdbc7`; add pinned `h2 1.4.195`, `junit 4.12`; pin
  compiler 3.6.1, resources 3.0.2, jar 3.0.2, surefire 2.20, enforcer 1.4.1 (require
  Java 1.8, Maven 3.5.0); `project.build.sourceEncoding=UTF-8`.
- create `docker/app/Dockerfile` — `FROM openjdk:8u131-jdk`;
  `ADD https://archive.apache.org/dist/maven/maven-3/3.5.0/binaries/apache-maven-3.5.0-bin.tar.gz /tmp/maven.tgz`;
  `RUN echo "878b8b93a8f9685aefba5c21a17b46eb141b1122  /tmp/maven.tgz" | sha1sum -c - && tar -xzf /tmp/maven.tgz -C /opt && ln -s /opt/apache-maven-3.5.0 /opt/maven && rm /tmp/maven.tgz`;
  `ENV MAVEN_HOME=/opt/maven PATH=/opt/maven/bin:$PATH`; `WORKDIR /src`.
- create `docker-compose.yml` — service `app`: `build: docker/app`, volume `.:/src`,
  named volume `m2:/root/.m2`, `working_dir: /src`, `image: manufacturing-erp:app`; the
  default network is pinned to subnet `172.43.0.0/24` so the stack does not collide with
  other compose projects on a shared Docker host.
- create `Makefile` — targets `test`, `build` (`mvn -B -DskipTests package`), `shell`,
  `clean`, `smoke` (dependency resolution check, below); variables `COMPOSE`, `MVN_ARGS`.
- create `.gitignore` (`target/`, `*.iml`, `.idea/`, `data/`, `dependency-reduced-pom.xml`).
- modify `src/main/java/com/example/erp/ProductionScheduler.java` — add
  `import java.util.Date;` after the wildcard imports; with both `java.sql.*` and
  `java.util.*` imported, the bare `Date` is ambiguous (9 javac errors). No other change.
- create `src/main/java/com/example/erp/ProductionOrder.java`, `Machine.java`,
  `ScheduleEntry.java` — plain POJOs with the getters/setters the existing scheduler calls
  (`ProductionOrder.requiredMachineType`, `Machine.nextAvailable`), dates as
  `java.util.Date`.
- create `src/test/java/com/example/erp/ModelTest.java`.

**TLS smoke check:** the 2017 image (`ca-certificates-java 20170531`) must be able to reach
today's Maven Central. `make smoke` runs
`$(COMPOSE) run --rm app mvn -B org.apache.maven.plugins:maven-dependency-plugin:3.0.1:get -Dartifact=com.h2database:h2:1.4.195`
(plugin fully qualified so Maven does not fetch a current plugin that needs Maven 3.6.3).
If it fails with a PKIX / certificate error, add `docker/app/settings.xml` with a
`<mirror>` (`id` `central-repo1`, `mirrorOf` `central`, `url`
`https://repo1.maven.org/maven2`), `COPY` it to `/root/.m2/settings.xml` in the image
(or pass `-s docker/app/settings.xml` via `MVN_ARGS`), and re-run. If both hosts fail,
stop and report; do not disable TLS validation.

**Tests first:** `ModelTest` — POJO round-trip of fields; `Machine.getNextAvailable()`
defaults to a non-null epoch date so the existing comparator cannot NPE.

**Acceptance:** `make smoke && make test && test -f target/surefire-reports/TEST-com.example.erp.ModelTest.xml && test -f target/classes/com/example/erp/ProductionScheduler.class`

**Commit:**
```
Add Docker-based Maven build and test harness

Run the build on OpenJDK 8u131 with Maven 3.5.0 via docker compose and a
Makefile. Replace the unavailable ojdbc7 dependency with H2, add the
model classes the scheduler needs and fix its ambiguous Date import.
Add the specification and implementation plan.
```

---

## T2 — Make the schema portable and add routing, BOM and ledger tables

**Goal:** `sql/schema.sql` loads into H2 in Oracle mode and is still valid Oracle 12c DDL;
`sql/drop.sql` resets it; both load from the classpath.

**Files**
- modify `sql/schema.sql` — sequences `seq_schedule`, `seq_quality_check`, `seq_movement`
  replace the identity columns (the identity columns do work on H2 1.4.195; the reason is
  explicit NEXTVAL IDs for batch inserts, SPEC "Schema"); add `plant`, `confirmed_qty`,
  `source` to `production_orders`; `quantity_reserved` to `material_inventory`; new tables
  `product_routing`, `bill_of_materials`, `inventory_movements`; keep existing indexes, add
  `idx_movements_material`.
- create `sql/drop.sql` — `DROP TABLE <t> CASCADE CONSTRAINTS` for the 8 tables in reverse
  FK order, then `DROP SEQUENCE` for the 3 sequences.
- modify `pom.xml` — `<resources>`: keep `src/main/resources`, add `sql/` with
  `<targetPath>sql</targetPath>`.
- create `src/main/java/com/example/erp/db/SchemaLoader.java` — reads `/sql/<name>` via
  `getResourceAsStream`, splits on `;` outside comments and string literals, executes in
  order; `apply(conn, name)`; `reset(conn)` = `drop.sql` with "object not found" errors
  ignored (H2 42102/90036, ORA-00942/ORA-02289), then `schema.sql`. Never commits.
- create `src/test/java/com/example/erp/db/TestDatabase.java` — helper returning a fresh
  `jdbc:h2:mem:<uuid>;MODE=Oracle;DB_CLOSE_DELAY=-1` connection with the schema applied.
- create `src/test/java/com/example/erp/db/SchemaLoaderTest.java`.

**Tests first:** `SchemaLoaderTest` — all 8 tables and 3 sequences exist
(`INFORMATION_SCHEMA`); `SELECT seq_schedule.NEXTVAL FROM dual` returns increasing
values; FK from `production_schedule.order_id` rejects an unknown order; defaults
(`status='OPEN'`, `priority=5`) apply; `reset` on an empty DB succeeds; `reset` twice on a
populated DB succeeds and leaves empty tables; a non-"not found" error in a script is
still thrown.

**Acceptance:** `make test && test -f target/surefire-reports/TEST-com.example.erp.db.SchemaLoaderTest.xml && test -f target/classes/sql/schema.sql && test -f target/classes/sql/drop.sql`

**Commit:**
```
Make schema portable across Oracle and H2 Oracle mode

Take IDs from sequences, add routing, bill of materials and inventory
movement tables, and add a drop script. Load both scripts from the
classpath with a schema loader and tests.
```

---

## T3 — Add configuration loading and database connection factory

**Goal:** Typed access to `config/application.properties` with `${ENV}` substitution and
`-D` overrides; one place that opens JDBC connections.

**Files**
- modify `config/application.properties` — values from SPEC "Config" section (drops
  `db.driver`, `sap.host`, `scheduler.interval.minutes`; `sap.system=DEV`).
- create `src/main/java/com/example/erp/config/AppConfig.java` — `load(Path)`,
  `get(key)`, `getInt`, `getDecimal`; precedence: system property > file; `${NAME}`
  resolved from environment (empty string if unset); `ConfigException` on missing
  required keys.
- create `src/main/java/com/example/erp/db/Database.java` — `Connection open()` using
  `db.url/username/password`, autocommit off.
- create `src/test/java/com/example/erp/config/AppConfigTest.java`,
  `src/test/java/com/example/erp/db/DatabaseTest.java`.

**Tests first:** `AppConfigTest` — file value read; system property wins; `${DB_PASSWORD}`
substitution via an injectable env map; missing required key throws.
`DatabaseTest` — opens an H2 mem URL from config, autocommit is false.

**Acceptance:** `make test && test -f target/surefire-reports/TEST-com.example.erp.config.AppConfigTest.xml && test -f target/surefire-reports/TEST-com.example.erp.db.DatabaseTest.xml`

**Commit:**
```
Add configuration loader and JDBC connection factory

Resolve ${ENV} placeholders and system property overrides, and point
the default config at H2 in Oracle mode.
```

---

## T4 — Add order, machine, routing and BOM data access objects

**Goal:** SQL for orders and master data lives in DAOs using `PreparedStatement`. The
remaining DAOs are created in the task that first needs them (`MaterialDao` in T6,
`ScheduleDao` in T7, `QualityDao` in T8).

**Files**
- create `src/main/java/com/example/erp/model/` — move `ProductionOrder`, `Machine`,
  `ScheduleEntry` here (from T1) and add `Routing`, `BomLine`.
- create `src/main/java/com/example/erp/db/OrderDao.java` (`findOpenDueBetween`,
  `upsert`, `updateStatus`, `countByStatus`), `MachineDao.java` (`findOperational`),
  `RoutingDao.java`, `BomDao.java`, `Sequences.java` (`next(conn, name)` via
  `SELECT <name>.NEXTVAL FROM dual`). All take a `Connection` and never commit.
  `OrderDao.upsert` = `UPDATE production_orders SET ... WHERE order_id = ?`, and if the
  update count is 0, `INSERT` (no `MERGE`: SPEC feature 6).
- modify `src/main/java/com/example/erp/ProductionScheduler.java` — update imports only.
- move `src/test/java/com/example/erp/ModelTest.java` → `.../model/ModelTest.java`.
- create `src/test/java/com/example/erp/db/DaoTest.java`.

**Tests first:** `DaoTest` — insert/find round-trip for each DAO; `findOpenDueBetween`
excludes non-OPEN and out-of-window orders; `upsert` of a new order inserts one row;
`upsert` of the same `order_id` with changed quantity/status updates it (row count stays
1); DAOs leave the transaction uncommitted (rollback after upsert leaves no row);
`Sequences.next` increases.

**Acceptance:** `make test && test -f target/surefire-reports/TEST-com.example.erp.db.DaoTest.xml && test -f target/surefire-reports/TEST-com.example.erp.model.ModelTest.xml`

**Commit:**
```
Add data access objects for orders and master data

Move model classes into their own package and put order, machine,
routing and bill of materials SQL in DAOs, with a portable upsert.
```

---

## T5 — Extract a pure schedule planner from the scheduler

**Goal:** Deterministic, DB-free scheduling algorithm (SPEC feature 3).

**Files**
- create `src/main/java/com/example/erp/schedule/SchedulePlanner.java`,
  `PlannedEntry.java`, `SkipReason.java` (`NO_ROUTING`, `NO_MACHINE`,
  `INSUFFICIENT_MATERIAL`).
- create `src/test/java/com/example/erp/schedule/SchedulePlannerTest.java`.

**Rules:** sort priority desc, due date asc, order id asc (tie-break); machine = same
`machine_type` as routing, earliest `nextAvailable`, tie by machine id; start =
max(machine free, horizon start); duration = ceil(quantity × minutes_per_unit) minutes;
material need = qty × qty_per_unit, all lines must be available else skip; on success
decrement the working stock map and advance the machine.

**Tests first:** priority ordering; due-date tie-break; two machines of one type are
load-balanced; missing routing → `NO_ROUTING`; no operational machine of type →
`NO_MACHINE`; shortage on one BOM line → `INSUFFICIENT_MATERIAL` and stock untouched;
a later lower-priority order still fits after an earlier one is skipped; duration math
(e.g. 50 units × 1.5 min = 75 min).

**Acceptance:** `make test && test -f target/surefire-reports/TEST-com.example.erp.schedule.SchedulePlannerTest.xml`

**Commit:**
```
Extract a pure production schedule planner

Order by priority and due date, pick the earliest free machine of the
routed type, size jobs from routing times and skip material shortfalls.
```

---

## T6 — Add inventory manager with reservations and movement ledger

**Goal:** SPEC feature 4.

**Files**
- create `src/main/java/com/example/erp/model/Material.java`, `InventoryMovement.java`.
- create `src/main/java/com/example/erp/db/MaterialDao.java` — find, row-locking read
  (`SELECT ... FOR UPDATE`), stock update, movement insert with `seq_movement` ID,
  `belowReorderLevel`.
- create `src/main/java/com/example/erp/inventory/InventoryManager.java`
  (constructor `InventoryManager(Connection)`; every method `throws SQLException`; never
  commits or rolls back), `InsufficientStockException.java` (unchecked).
- modify `src/test/java/com/example/erp/db/DaoTest.java` — `MaterialDao` round-trip and
  movement IDs from the sequence.
- create `src/test/java/com/example/erp/inventory/InventoryManagerTest.java`.

**Tests first:** receive increases on-hand and writes RECEIPT; reserve lowers available
not on-hand; reserve beyond available throws and writes nothing; release restores;
issue against a reservation lowers both on-hand and reserved; issue below zero throws;
`belowReorderLevel` uses available stock; non-positive quantities rejected; after any
call the connection still has uncommitted changes (a rollback undoes them).

**Acceptance:** `make test && test -f target/surefire-reports/TEST-com.example.erp.inventory.InventoryManagerTest.xml && test -f target/surefire-reports/TEST-com.example.erp.db.DaoTest.xml`

**Commit:**
```
Add inventory manager with reservations and movement ledger

Track on-hand and reserved stock, record every change as a movement,
and list materials at or below their reorder level.
```

---

## T7 — Rewire ProductionScheduler onto planner, DAOs and inventory

**Goal:** Working end-to-end scheduling in one transaction.

**Files**
- move/modify `src/main/java/com/example/erp/ProductionScheduler.java` →
  `src/main/java/com/example/erp/schedule/ProductionScheduler.java` — constructor takes
  `Connection`, `AppConfig`; `generateSchedule(from, to)` loads via DAOs, calls
  `SchedulePlanner`, reserves materials via `InventoryManager`, inserts schedule rows,
  sets orders to `SCHEDULED`, commits once (rollback on any exception, since
  `InventoryManager` and the DAOs never commit); returns `ScheduleResult`. Keeps the
  original logging.
- create `src/main/java/com/example/erp/db/ScheduleDao.java` (`insertBatch` with IDs
  taken from `seq_schedule` before the batch, `hoursByMachine`, `latestEndByMachine` —
  the scheduler sets each machine's `nextAvailable` to the end of its latest existing
  schedule row so a re-run queues new work behind earlier runs).
- create `src/main/java/com/example/erp/schedule/ScheduleResult.java`.
- modify `src/test/java/com/example/erp/db/DaoTest.java` — `ScheduleDao.insertBatch`
  assigns sequence IDs; `hoursByMachine` sums durations; `latestEndByMachine`.
- create `src/test/java/com/example/erp/schedule/ProductionSchedulerTest.java`.

**Tests first:** seeded H2 DB → schedule rows persisted with sequence ids, orders become
SCHEDULED, reservations and RESERVE movements written; skipped orders stay OPEN; forced
failure mid-way (closed-connection DAO stub) rolls back everything; re-running does not
reschedule SCHEDULED orders.

**Acceptance:** `make test && test -f target/surefire-reports/TEST-com.example.erp.schedule.ProductionSchedulerTest.xml && test -f target/surefire-reports/TEST-com.example.erp.db.DaoTest.xml && test ! -f src/main/java/com/example/erp/ProductionScheduler.java`

**Commit:**
```
Wire production scheduler to planner, DAOs and inventory

Persist schedule rows, reserve materials and mark orders scheduled in a
single transaction, reporting why unplaced orders were skipped.
```

---

## T8 — Add quality control module and compliance report

**Goal:** SPEC feature 5.

**Files**
- create `src/main/java/com/example/erp/model/QualityCheck.java`.
- create `src/main/java/com/example/erp/db/QualityDao.java` — insert with
  `seq_quality_check` ID, pass/fail counts per order.
- create `src/main/java/com/example/erp/quality/QualityControl.java`
  (`QualityControl(Connection, BigDecimal threshold)`; methods `throws SQLException`; never
  commits), `ComplianceReport.java`.
- modify `src/test/java/com/example/erp/db/DaoTest.java` — `QualityDao` round-trip.
- create `src/test/java/com/example/erp/quality/QualityControlTest.java`.

**Tests first:** record rejects result not in PASS/FAIL, negative defects, unknown order;
pass rate 3 PASS / 1 FAIL = 75.00; no checks → null and excluded from compliance;
compliance report lists orders under threshold 95 read from `AppConfig`; overall rate
across orders.

**Acceptance:** `make test && test -f target/surefire-reports/TEST-com.example.erp.quality.QualityControlTest.xml && test -f target/surefire-reports/TEST-com.example.erp.db.DaoTest.xml`

**Commit:**
```
Add quality control records and compliance report

Validate inspections, compute pass rates per order and overall, and
flag orders below the configured threshold.
```

---

## T9 — Add fake SAP gateway and production order importer

**Goal:** SPEC feature 6 with the SAP stand-in.

**Files**
- modify `pom.xml` — add `commons-csv 1.4`.
- create `src/main/java/com/example/erp/sap/SapOrderSource.java`,
  `SapProductionOrder.java`, `FakeSapGateway.java` (constructor
  `FakeSapGateway(String fixtureLocation)`: a `classpath:<dir>` value is read with
  `getResourceAsStream("/<dir>/aufk.csv")`, so it works inside the shaded jar; any other
  value is a filesystem directory read with `Files.newBufferedReader`; reads `aufk.csv` +
  `afko.csv`, joins on `AUFNR`, parses `DATS` `yyyyMMdd`, filters by plant and `GSTRP`
  range), `SapStatus.java` (mapping), `SapOrderImporter.java`
  (`SapOrderImporter(Connection, SapOrderSource)`, uses `OrderDao.upsert`, never commits).
- create `src/main/resources/sap-fixtures/aufk.csv`, `afko.csv` — ~12 orders over two
  plants (1000, 2000) in March 2017, mixed statuses.
- create `src/test/java/com/example/erp/sap/FakeSapGatewayTest.java`,
  `SapOrderImporterTest.java`.

**Tests first:** `FakeSapGatewayTest` — join and field parsing from
`classpath:sap-fixtures`; the same result from a filesystem copy of the fixtures in a
JUnit `TemporaryFolder`; missing fixture location gives a clear error; plant/date
filtering; AFKO row without AUFK row is ignored; status mapping table; malformed date
raises a clear error with file and line. `SapOrderImporterTest` — importer upserts with
`source='SAP'`, re-import is idempotent (row count unchanged), confirmed_qty and status
updated on re-import.

**Acceptance:** `make test && test -f target/surefire-reports/TEST-com.example.erp.sap.SapOrderImporterTest.xml && test -f target/surefire-reports/TEST-com.example.erp.sap.FakeSapGatewayTest.xml`

**Commit:**
```
Add fake SAP gateway and production order importer

Read AUFK/AFKO-shaped CSV fixtures behind a SapOrderSource interface and
upsert the orders into the local schema with mapped statuses.
```

---

## T10 — Port the ABAP production report to Java

**Goal:** SPEC feature 7; make the ABAP reference consistent with the port.

**Files**
- create `src/main/java/com/example/erp/report/ProductionReport.java`
  (`ProductionReport(String sapSystem, String sapClient)`, values from `sap.system` /
  `sap.client`).
- create `src/test/resources/report/expected_plant1000.txt` (golden output).
- create `src/test/java/com/example/erp/report/ProductionReportTest.java`.
- modify `abap/Z_PRODUCTION_REPORT.abap` — replace the `SELECT` with
  `SELECT aufk~aufnr afko~plnbez AS matnr afko~gamng afko~igmng afko~gstrp afko~gltrp
  INTO CORRESPONDING FIELDS OF TABLE gt_production FROM aufk INNER JOIN afko ON
  aufk~aufnr = afko~aufnr WHERE aufk~werks IN s_plant AND afko~gstrp IN s_date`
  (qualified `aufnr`; material is `AFKO-PLNBEZ`; `werks` stays in the `WHERE` only, not
  added to the structure); remove the never-filled `status` field from `gt_production`;
  remove unused `AFVC` from `TABLES`; add a header comment pointing to
  `ProductionReport.java` and stating the ABAP is unexecuted and syntax-unverified.

**Tests first:** totals and completed count (yield > 0); efficiency 2 of 3 = 66.67
(HALF_UP); zero orders → "No production orders found" message and no division; column
positions match ABAP (`20/40/55/70/85`); header line reads
`SAP system DEV, client 100 (simulated)` for those constructor values; full output for
fixture plant 1000 equals golden file.

**Acceptance:** `make test && test -f target/surefire-reports/TEST-com.example.erp.report.ProductionReportTest.xml`

**Commit:**
```
Port Z_PRODUCTION_REPORT logic to a tested Java report

Reproduce the order totals, completion efficiency and column layout of
the ABAP report, and fix the ABAP select to match its structure.
```

---

## T11 — Add KPI summary service

**Goal:** SPEC feature 8 (text/CSV "dashboard").

**Files**
- create `src/main/java/com/example/erp/report/KpiService.java` (`KpiService(Connection,
  BigDecimal threshold)`, reads only, via `OrderDao`, `ScheduleDao`, `MaterialDao`,
  `QualityControl`), `KpiSnapshot.java` (text and CSV renderers).
- create `src/test/java/com/example/erp/report/KpiServiceTest.java`.

**Tests first:** orders by status counts; scheduled hours per machine within window
(entries crossing the window edge are clipped); below-reorder materials; overall pass
rate and non-compliant order count; empty database renders zeros without exceptions;
CSV has a fixed header.

**Acceptance:** `make test && test -f target/surefire-reports/TEST-com.example.erp.report.KpiServiceTest.xml`

**Commit:**
```
Add KPI summary across scheduling, inventory and quality

Report order status counts, machine hours, reorder alerts and quality
pass rates as text or CSV.
```

---

## T12 — Add command-line interface, sample data and runnable jar

**Goal:** SPEC feature 9.

**Files**
- modify `pom.xml` — add `commons-cli 1.4`, `maven-shade-plugin 3.0.0` (main class
  `com.example.erp.cli.Main`, final name `manufacturing-erp`,
  `<createDependencyReducedPom>false</createDependencyReducedPom>` so no
  `dependency-reduced-pom.xml` lands in the repo root).
- create `src/main/java/com/example/erp/cli/Main.java` — commands from SPEC "CLI";
  `-c` config path; `init-db [--reset]` via `SchemaLoader.apply` / `SchemaLoader.reset`;
  `seed` applies classpath `/sql/sample_data.sql`; each command opens one connection,
  commits on success and rolls back on failure; exit codes 0/1/2;
  `run(String[] args, PrintStream out, PrintStream err)` for testability.
- create `sql/sample_data.sql` — machines (CNC ×2 and PRESS ×1 operational, plus a
  second PRESS in MAINTENANCE),
  routings and BOM for the fixture products, stock with one material below reorder.
  Packaged on the classpath by the T2 `<resource>` entry.
- create `src/test/java/com/example/erp/cli/MainTest.java`.
- modify `Makefile` — `jar` target.

**Tests first:** unknown command → exit 1 with usage; `init-db` then `seed` on H2 mem
config; `init-db --reset` twice succeeds; `schedule` prints scheduled and skipped counts;
`inventory receive` with negative qty → exit 2 and nothing committed; `report --plant 1000`
output contains `Efficiency:` and the SAP system/client header; `kpi --csv` header.

**Acceptance:** `make test && test -f target/surefire-reports/TEST-com.example.erp.cli.MainTest.xml && make jar && test -f target/manufacturing-erp.jar && test ! -f dependency-reduced-pom.xml && docker compose run --rm app jar tf target/manufacturing-erp.jar | grep -q '^sql/schema.sql$'`
(the jar check confirms the scripts ship inside the jar, so the CLI does not depend on the
working directory).

**Commit:**
```
Add command-line interface and sample data

Expose schema setup, seeding, SAP import, scheduling, inventory, quality,
report and KPI commands from a single shaded jar.
```

---

## T13 — Run integration tests against an H2 Oracle-mode server container

**Goal:** SPEC feature 10; integration tests hit a networked DB like the real deployment
would.

**Files**
- create `docker/h2/Dockerfile` — `FROM openjdk:8u131-jre`; `ADD`
  `https://repo1.maven.org/maven2/com/h2database/h2/1.4.195/h2-1.4.195.jar`;
  `CMD java -cp /opt/h2.jar org.h2.tools.Server -tcp -tcpAllowOthers -tcpPort 9092 -baseDir /data`
  (1.4.195 creates the database on first remote connect; `-ifNotExists` only appeared in later H2).
- modify `docker-compose.yml` — service `db` (build `docker/h2`), `app` gains
  `depends_on: [db]` and env `ERP_IT_DB_URL=jdbc:h2:tcp://db:9092/erp_it;MODE=Oracle`
  (integration tests) — the demo keeps `db.url=jdbc:h2:tcp://db:9092/erp;MODE=Oracle`
  from the config file, so tests and demo never share a database.
- modify `pom.xml` — `maven-failsafe-plugin 2.20` (`integration-test`, `verify` goals),
  pass `db.url` system property from `${env.ERP_IT_DB_URL}`.
- create `src/test/java/com/example/erp/it/DbWait.java` (retry connect ≤30 s),
  `SchemaIT.java`, `EndToEndIT.java`.
- modify `Makefile` — `demo` target runs, in the stack, `java -jar
  target/manufacturing-erp.jar init-db --reset`, then `seed`, `import-sap`, `schedule`,
  `quality record`, `report`, `kpi` (depends on `jar`); `down` target.

**Tests first:** `SchemaIT` — `init-db --reset` over TCP succeeds twice in a row and on a
fresh database (drop script ignores missing objects); `EndToEndIT` — `init-db --reset →
seed → import-sap → schedule → quality record → kpi` through `Main.run`, then assert
schedule rows, reservations, and KPI output from a second connection.

**Acceptance:** `make test && test -f target/failsafe-reports/TEST-com.example.erp.it.SchemaIT.xml && test -f target/failsafe-reports/TEST-com.example.erp.it.EndToEndIT.xml && make demo && make demo`
(running the demo twice proves `init-db --reset` makes it repeatable).

**Commit:**
```
Run integration tests against an H2 server in Oracle mode

Add a db container serving H2 over TCP, failsafe integration tests for
the full CLI flow, and a demo target.
```

---

## T14 — Regenerate README from the template

**Goal:** Honest README per `tools/readme_template.md`.

**Files**
- modify `README.md` — title, one-paragraph description, "Personal project built on the
  2017-era stack (Java 8, Maven 3.5, H2 in Oracle mode, ABAP reference)"; Status
  "Implemented" bullets = SPEC in-scope features 1–10, each mapped to code and tests;
  "Not implemented / known limitations" = SPEC out-of-scope + known limitations, stating
  explicitly: "SAP ERP is simulated by `FakeSapGateway` (CSV fixtures); never run against
  a real SAP system. Oracle Database is simulated by H2 1.4.195 in Oracle mode. The ABAP
  report is reference source only and is not executed."; Built with = pinned versions;
  Running it = `docker compose up -d db` + `make demo`; Tests = `make test` followed by
  the template's one-sentence summary of what the tests cover and what they don't (e.g.
  "Unit and H2-backed tests cover scheduling, inventory, quality, the SAP import and the
  report port, plus CLI integration tests against the H2 server; nothing is tested
  against real SAP or Oracle."); Layout = tree generated from `git ls-files` with the same
  algorithm as `tree_block()` in `tools/gen_readme.py` (README.md excluded, directories
  emitted once with a trailing `/`, two-space indent per level), output pasted, not
  hand-written. Remove the template's rules comment. No badges, employer names, roles,
  organisation names, portfolio numbering, dates-of-development, status labels or metrics.

**Tests first:** none (docs); verification is the acceptance command.

**Acceptance:**
```
make test && ! grep -nEi 'badge|zambaiti|administrator|developed during|portfolio|efrem|#[0-9]+ of [0-9]+|status-complete|organi[sz]ation|uptime|%.*(improv|reduc|cut)' README.md \
  && ! grep -nE '^\*\*Role|^- \*\*Role|Role:' README.md \
  && grep -q 'SAP ERP is simulated' README.md && grep -q 'reference source only' README.md \
  && awk '/^## Tests/,/^## Layout/' README.md | grep -qE '^[A-Z][^`]*\.$' \
  && for f in $(grep -oE '[A-Za-z0-9_./-]+\.(java|sql|abap|properties|csv|yml|xml|md)' README.md | sort -u); do git ls-files --error-unmatch "$f" >/dev/null 2>&1 || git ls-files | grep -q "/$f$" || { echo "missing $f"; exit 1; }; done
```

**Commit:**
```
Rewrite README to match the implemented system

Describe what is implemented and tested, name the simulated SAP and
Oracle stand-ins, and list the repository layout.
```

---

## T15 — Security and hygiene hardening

**Goal:** Review the whole repository for injection, secret leakage, unverified downloads,
exposed services, data-corrupting re-runs and hygiene problems; fix what was found, test
first.

**Found and changed**
- *SAP re-import undid scheduling (major).* `SapOrderImporter` overwrote the local status
  with the SAP mapping, so re-importing a released order that had already been scheduled
  set it back to `OPEN`; the next `schedule` run booked a second slot and reserved its
  materials again. The importer now keeps `SCHEDULED` while SAP still reports the order as
  open (SAP progress to `IN_PROGRESS`/`COMPLETED` still wins) and keeps the order's local
  priority. Tests: `SapOrderImporterTest` (scheduled kept, progress applied, priority kept),
  `MainTest.reimportAfterScheduleDoesNotScheduleOrReserveTwice` (no new schedule rows,
  reservations or movements after import → schedule → import → schedule).
- *Credentials in error output (major).* A connect failure printed the JDBC URL verbatim
  (`No suitable driver found for jdbc:oracle:thin:user/password@...`). New
  `config/Redaction` masks Oracle thin `user/password@`, URL `user:password@` and
  `password=`/`pwd=` properties; `Database.open` rethrows connect failures with a scrubbed
  message (SQL state and vendor code kept, driver exception not chained), and `Main` scrubs
  every error message of the configured `db.password`. Tests: `RedactionTest`,
  `DatabaseTest` (no credential anywhere in the exception chain; vendor code 28000 kept),
  `MainTest` with the sentinel password `S3NTINEL-pw` for wrong password, refused
  connection, credential-bearing Oracle/PostgreSQL/SQL Server URLs and a `PASSWORD=` URL
  property — the sentinel never reaches stdout or stderr.
- *Unverified download (major).* `docker/h2/Dockerfile` fetched the H2 jar without a
  checksum; it now checks SHA-256
  `b99ea1f785c62b2a021664e72de696f8ea896f0da392a1c7baa3d4d47020b126` (matches the SHA-1
  published on Maven Central). `build/DockerfilesTest` fails if any Dockerfile uses
  `http://`, an apt/curl/wget verification bypass (`--allow-unauthenticated`, `--force-yes`,
  `[trusted=yes]`, `AllowUnauthenticated`, `--no-check-gpg`, `--no-check-certificate`,
  `--insecure`, `curl -k`) or an `ADD` of a URL whose file is not checked with
  `sha1sum`/`sha256sum -c`.
- *Published ports (required for this batch).* No service publishes a host port. New
  `build/ComposePortsTest` parses `docker-compose.yml` and the rendered configuration, which
  `make test` now writes first with `docker compose config` (`compose-config` target), and
  fails if any published port is not bound to `127.0.0.1` or a service uses
  `network_mode: host`. Adds `org.yaml:snakeyaml:1.18` (test scope, released 2017-02-22).
  README and SPEC state that the H2 TCP server is lab software reachable only on the
  compose network.
- *Minor.* `Sequences.next` threw an unhelpful error if the sequence query returned no row;
  it now raises a clear `SQLException`. Removed the class header in `ProductionScheduler`
  that claimed it "optimizes" scheduling (the planner is greedy), and replaced the pom
  description "Custom SAP ERP enhancements" with what the project does.

**Checked, no change needed:** all SQL uses `PreparedStatement` (the one concatenated
identifier, `Sequences.next`, is validated against an identifier pattern); `SchemaLoader`
only loads fixed classpath script names; the fixture directory comes from the operator's
config, not from command input; no web endpoint, deserialisation or shell execution exists;
no `@author`, dated or era comments, debug output or AI mentions.

**Acceptance:** `make smoke && make test && make demo && python3 ../../tools/check_period.py .`
and `test -f target/surefire-reports/TEST-com.example.erp.build.ComposePortsTest.xml`,
`TEST-com.example.erp.build.DockerfilesTest.xml`, `TEST-com.example.erp.config.RedactionTest.xml`.

**Commit:**
```
Harden SAP re-import, credential output and image downloads
```

---

## T16 — Security and hygiene hardening

**Goal:** Second whole-repository review for injection, secret leakage, exposed services,
missing data reported as healthy and hygiene problems, including the cross-repository
required-fix list; fix what was found, test first.

**Found and changed**
- *Material need overflow scheduled orders without reserving stock (major).* The planner cast
  `ceil(quantity * qty_per_unit)` to `int`; a need above `Integer.MAX_VALUE` (or two BOM lines
  summing past it) wrapped negative, passed the stock check, and the order was scheduled with
  no reservation. Needs are now summed as `long`; a need that does not fit in an `int` is
  `INSUFFICIENT_MATERIAL`. A negative BOM quantity per unit (which inflated the planner's
  working stock) and a negative order quantity now fail the command with
  `IllegalArgumentException`. Tests: `SchedulePlannerTest` (four new cases).
- *Completed orders without inspection counted as compliant (major).* The compliance report and
  KPI summary ignored orders with no checks, so a completed order nobody inspected looked
  compliant, and the KPI printed a measured-looking `0.00` pass rate when no checks existed.
  `ComplianceReport` now lists `COMPLETED` orders without checks
  (`OrderDao.findCompletedWithoutChecks`) and is not compliant while any exist; `quality report`
  prints them; the KPI adds `completed_without_checks` and shows the pass rate as
  `n/a (no checks recorded)` / an empty CSV value when there are no checks. Tests:
  `QualityControlTest`, `KpiServiceTest`, `MainTest.qualityRecordAndReport`, `EndToEndIT`.
- *On-hand overflow (minor).* `InventoryManager.receive` added in `int`; a receipt past
  `Integer.MAX_VALUE` was rejected with a wrapped negative quantity in the message. It is now
  checked in `long` and rejected with a clear `IllegalArgumentException`, nothing written.
  Test: `InventoryManagerTest.receiveBeyondIntRangeIsRejectedAndWritesNothing`.
- *README limitations (minor).* Added: products with a routing but no BOM are scheduled without
  a material check (not changed: tests and data model cannot tell "no BOM" from "needs no
  materials"); `init-db`/`--reset` DDL commits implicitly and `make demo` resets `erp`; any
  client of the H2 TCP server can run SQL including `CREATE ALIAS`.

**Required cross-repository items re-checked, already satisfied by T15:** secrets in errors and
output (sentinel `S3NTINEL-pw` tests in `MainTest`/`DatabaseTest`; no logging of
configuration, URLs or credentials elsewhere); Dockerfile verification bypasses and plain-HTTP
downloads (`DockerfilesTest`; neither image runs apt); published ports loopback-only
(`ComposePortsTest` against the rendered compose file; no service publishes a port).

**Checked, no change needed:** all SQL is parameterised (`Sequences.next` validates its
identifier); no shell execution, deserialisation, web endpoint or path built from command input;
no `@author`, dated or era comments, debug output or AI mentions; README Layout matches
`git ls-files` (no files added or removed).

**Acceptance:** `make smoke && make test && python3 ../../tools/check_period.py .`

**Commit:**
```
Flag uninspected completed orders and guard planner overflow
```

---

## T17 — Keep schedule and reservations in line with SAP changes; require a BOM

**Goal:** Close the two data-integrity gaps listed in the README: an SAP re-import that
changes a scheduled order's quantity left its slot and reservations sized for the old
quantity, and a routed product with no bill of materials was scheduled with no stock check.

**Changed**
- *Stale slot and reservations after an SAP quantity change (major).* `SapOrderImporter`
  now hands an order that stays `SCHEDULED` but whose quantity or material changed to the new
  `schedule/ScheduleResizer`. It resizes in place (same start, new end, per-material
  release/reserve through `InventoryManager`, so the ledger records every change) when the
  order has one schedule row, the product still routes to that machine's type and has a BOM,
  available stock covers any increase and a longer run does not overlap the next run on the
  machine. Otherwise it releases everything the order still holds, deletes its rows and sets
  it back to `OPEN` for the next `schedule` run. `import-sap` prints `RESIZED` /
  `UNSCHEDULED` lines. New DAO methods: `ScheduleDao.findByOrder`, `countOverlapping`,
  `updateEndTime`, `deleteByOrder`; `MaterialDao.materialsMovedFor`; `MachineDao.find`.
  Tests: `SapReimportResizeTest` (shrink, grow, grow into next run, grow beyond stock,
  material changed to a product without BOM, unchanged, open order, rollback),
  `MainTest.reimportWithChangedQuantityResizesScheduledOrder`, `DaoTest`.
- *Routed product without BOM scheduled unchecked (major).* Rule: a product with a routing
  and no BOM lines is skipped with the new `SkipReason.NO_BOM` and reserves nothing. A
  product that consumes no raw materials is declared with the new column
  `product_routing.bom_required CHAR(1) DEFAULT 'Y' NOT NULL` (`'N'`), exposed as
  `Routing.isBomRequired()`. `NO_BOM` is checked after the machine, so `NO_MACHINE` keeps
  priority. Tests: `SchedulePlannerTest` (four new cases), `DaoTest` (default, round trip,
  check constraint); planner and scheduler fixtures that relied on BOM-less products now
  declare them material-free.

**Not changed:** reservations of orders SAP reports as `IN_PROGRESS`/`COMPLETED`, and SAP
finish-date changes, are still not reflected in the schedule. Existing databases need
`init-db --reset` (no migrations).

**Acceptance:** `make test` (204 unit tests; `SchemaIT`, `EndToEndIT` against the H2 server).

**Commit:**
```
Resize scheduled orders on SAP quantity change and require a BOM
```
