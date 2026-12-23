-- Manufacturing ERP database schema.
-- Restricted to SQL accepted by both Oracle Database 12c and H2 1.4.195 in MODE=Oracle.
-- Surrogate keys are taken from sequences (SELECT seq_x.NEXTVAL FROM dual) by the DAOs.

CREATE SEQUENCE seq_schedule START WITH 1 INCREMENT BY 1;
CREATE SEQUENCE seq_quality_check START WITH 1 INCREMENT BY 1;
CREATE SEQUENCE seq_movement START WITH 1 INCREMENT BY 1;
CREATE SEQUENCE seq_downtime START WITH 1 INCREMENT BY 1;

CREATE TABLE production_orders (
    order_id        VARCHAR2(20) PRIMARY KEY,
    product_id      VARCHAR2(20) NOT NULL,
    plant           VARCHAR2(4),
    quantity        NUMBER(10) NOT NULL,
    confirmed_qty   NUMBER(10) DEFAULT 0 NOT NULL,
    priority        NUMBER(2) DEFAULT 5,
    status          VARCHAR2(20) DEFAULT 'OPEN',
    due_date        DATE NOT NULL,
    source          VARCHAR2(10) DEFAULT 'LOCAL' NOT NULL,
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

-- One row per routing step; steps run in step_no order, each on its own machine type.
-- setup_minutes is charged when the machine last ran a different product.
CREATE TABLE product_routing (
    product_id          VARCHAR2(20) NOT NULL,
    step_no             NUMBER(3) DEFAULT 1 NOT NULL,
    machine_type        VARCHAR2(50) NOT NULL,
    setup_minutes       NUMBER(6,2) DEFAULT 0 NOT NULL,
    minutes_per_unit    NUMBER(6,2) NOT NULL,
    CONSTRAINT pk_product_routing PRIMARY KEY (product_id, step_no),
    CONSTRAINT ck_routing_step CHECK (step_no >= 1),
    CONSTRAINT ck_routing_minutes CHECK (setup_minutes >= 0 AND minutes_per_unit >= 0)
);

-- Weekly working windows per machine, in minutes from local midnight in schedule.timezone.
-- day_of_week: 1 = Monday ... 7 = Sunday. A machine with no rows works around the clock.
-- A shift that crosses midnight is two rows, one per day.
CREATE TABLE machine_shifts (
    machine_id          VARCHAR2(20) NOT NULL REFERENCES machines(machine_id),
    day_of_week         NUMBER(1) NOT NULL,
    start_minute        NUMBER(4) NOT NULL,
    end_minute          NUMBER(4) NOT NULL,
    CONSTRAINT pk_machine_shifts PRIMARY KEY (machine_id, day_of_week, start_minute),
    CONSTRAINT ck_shift_day CHECK (day_of_week BETWEEN 1 AND 7),
    CONSTRAINT ck_shift_minutes CHECK (start_minute >= 0 AND end_minute <= 1440 AND start_minute < end_minute)
);

-- Dated windows in which a machine does not work (maintenance, holidays).
CREATE TABLE machine_downtime (
    downtime_id         NUMBER(19) PRIMARY KEY,
    machine_id          VARCHAR2(20) NOT NULL REFERENCES machines(machine_id),
    start_time          TIMESTAMP NOT NULL,
    end_time            TIMESTAMP NOT NULL,
    reason              VARCHAR2(100),
    CONSTRAINT ck_downtime_window CHECK (end_time > start_time)
);

CREATE TABLE material_inventory (
    material_id         VARCHAR2(20) PRIMARY KEY,
    material_name       VARCHAR2(100) NOT NULL,
    quantity_available  NUMBER(10) DEFAULT 0,
    quantity_reserved   NUMBER(10) DEFAULT 0,
    reorder_level       NUMBER(10) DEFAULT 100,
    unit_of_measure     VARCHAR2(10),
    warehouse_location  VARCHAR2(50)
);

CREATE TABLE bill_of_materials (
    product_id      VARCHAR2(20) NOT NULL,
    material_id     VARCHAR2(20) NOT NULL REFERENCES material_inventory(material_id),
    qty_per_unit    NUMBER(10,3) NOT NULL,
    CONSTRAINT pk_bill_of_materials PRIMARY KEY (product_id, material_id)
);

CREATE TABLE inventory_movements (
    movement_id     NUMBER(19) PRIMARY KEY,
    material_id     VARCHAR2(20) NOT NULL REFERENCES material_inventory(material_id),
    movement_type   VARCHAR2(10) NOT NULL,
    quantity        NUMBER(10) NOT NULL,
    order_id        VARCHAR2(20),
    created_at      TIMESTAMP DEFAULT SYSTIMESTAMP,
    CONSTRAINT ck_movement_type CHECK (movement_type IN ('RECEIPT', 'ISSUE', 'RESERVE', 'RELEASE'))
);

CREATE TABLE production_schedule (
    schedule_id     NUMBER(19) PRIMARY KEY,
    order_id        VARCHAR2(20) REFERENCES production_orders(order_id),
    machine_id      VARCHAR2(20) REFERENCES machines(machine_id),
    step_no         NUMBER(3) DEFAULT 1 NOT NULL,
    segment_type    VARCHAR2(10) DEFAULT 'RUN' NOT NULL,
    start_time      TIMESTAMP NOT NULL,
    end_time        TIMESTAMP NOT NULL,
    status          VARCHAR2(20) DEFAULT 'SCHEDULED',
    created_at      TIMESTAMP DEFAULT SYSTIMESTAMP,
    CONSTRAINT ck_segment_type CHECK (segment_type IN ('SETUP', 'RUN'))
);

CREATE TABLE quality_checks (
    check_id        NUMBER(19) PRIMARY KEY,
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
CREATE INDEX idx_movements_material ON inventory_movements(material_id);
CREATE INDEX idx_downtime_machine ON machine_downtime(machine_id, start_time);
