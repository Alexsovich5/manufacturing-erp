# Manufacturing ERP Enhancement Suite

Custom SAP ERP enhancements for manufacturing operations including production scheduling, inventory management, and quality control modules with Oracle database integration.

Personal project, built to explore modelling production scheduling against an ERP-style schema. It is not production software — see **Status** below for exactly what is and isn't implemented.

## Status

**Implemented**

- Production scheduler (Java/Maven)
- Oracle-style SQL schema
- An ABAP production report
- Application configuration

**Not implemented / known limitations**

- Scheduler only — no inventory manager, quality control module or stored procedures (the earlier README claimed all three)
- No SAP system to run the ABAP against; it is illustrative
- No tests

## Built with

- **Java** — Maven project — see `pom.xml`

## Running it

```bash
mvn package
```

## Layout

```
abap/
  Z_PRODUCTION_REPORT.abap
config/
  application.properties
pom.xml
sql/
  schema.sql
src/
  main/
    java/
      com/
        example/
          erp/
            ProductionScheduler.java
```

