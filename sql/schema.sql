-- Manufacturing ERP Database Schema
-- IT Administrator - Zambaiti (2017)
-- Oracle Database 12c

CREATE TABLE production_orders (
    order_id        VARCHAR2(20) PRIMARY KEY,
    product_id      VARCHAR2(20) NOT NULL,
    quantity        NUMBER(10) NOT NULL,
    priority        NUMBER(2) DEFAULT 5,
    status          VARCHAR2(20) DEFAULT 'OPEN',
    due_date        DATE NOT NULL,
    created_at      TIMESTAMP DEFAULT SYSTIMESTAMP,
    updated_at      TIMESTAMP DEFAULT SYSTIMESTAMP
);

CREATE TABLE machines (
    machine_id          VARCHAR2(20) PRIMARY KEY,
    machine_type        VARCHAR2(50) NOT NULL,
    capacity_per_hour   NUMBER(10) DEFAULT 0,
    status              VARCHAR2(20) DEFAULT 'OPERATIONAL',
    location            VARCHAR2(50),
    last_maintenance    DATE
);

CREATE TABLE production_schedule (
    schedule_id     NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id        VARCHAR2(20) REFERENCES production_orders(order_id),
    machine_id      VARCHAR2(20) REFERENCES machines(machine_id),
    start_time      TIMESTAMP NOT NULL,
    end_time        TIMESTAMP NOT NULL,
    status          VARCHAR2(20) DEFAULT 'SCHEDULED',
    created_at      TIMESTAMP DEFAULT SYSTIMESTAMP
);

CREATE TABLE material_inventory (
    material_id         VARCHAR2(20) PRIMARY KEY,
    material_name       VARCHAR2(100) NOT NULL,
    quantity_available  NUMBER(10) DEFAULT 0,
    reorder_level       NUMBER(10) DEFAULT 100,
    unit_of_measure     VARCHAR2(10),
    warehouse_location  VARCHAR2(50)
);

CREATE TABLE quality_checks (
    check_id        NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id        VARCHAR2(20) REFERENCES production_orders(order_id),
    inspector_id    VARCHAR2(20),
    check_type      VARCHAR2(50),
    result          VARCHAR2(20),
    defects_found   NUMBER(5) DEFAULT 0,
    notes           CLOB,
    checked_at      TIMESTAMP DEFAULT SYSTIMESTAMP
);

CREATE INDEX idx_orders_status ON production_orders(status);
CREATE INDEX idx_orders_due ON production_orders(due_date);
CREATE INDEX idx_schedule_time ON production_schedule(start_time, end_time);
CREATE INDEX idx_quality_order ON quality_checks(order_id);
