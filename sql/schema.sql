-- Manufacturing ERP database schema.
-- Restricted to SQL accepted by both Oracle Database 12c and H2 1.4.195 in MODE=Oracle.
-- Surrogate keys are taken from sequences (SELECT seq_x.NEXTVAL FROM dual) by the DAOs.

CREATE SEQUENCE seq_schedule START WITH 1 INCREMENT BY 1;
CREATE SEQUENCE seq_quality_check START WITH 1 INCREMENT BY 1;
CREATE SEQUENCE seq_movement START WITH 1 INCREMENT BY 1;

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

CREATE TABLE product_routing (
    product_id          VARCHAR2(20) PRIMARY KEY,
    machine_type        VARCHAR2(50) NOT NULL,
    minutes_per_unit    NUMBER(6,2) NOT NULL,
    bom_required        CHAR(1) DEFAULT 'Y' NOT NULL,
    CONSTRAINT ck_routing_bom_required CHECK (bom_required IN ('Y', 'N'))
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
    start_time      TIMESTAMP NOT NULL,
    end_time        TIMESTAMP NOT NULL,
    status          VARCHAR2(20) DEFAULT 'SCHEDULED',
    created_at      TIMESTAMP DEFAULT SYSTIMESTAMP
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
