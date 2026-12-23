-- Sample master data for the demo: machines, shift calendars, downtime, routings, bills of
-- materials and stock.
-- Products FG-100, FG-200 and FG-300 match the material numbers (PLNBEZ) in the fake SAP
-- fixtures. RM-PAINT starts below its reorder level, and its stock does not cover an
-- FG-300 order of 250 units, so that order is skipped by the scheduler.

INSERT INTO machines (machine_id, machine_type, capacity_per_hour, status, location, last_maintenance)
    VALUES ('CNC-01', 'CNC', 120, 'OPERATIONAL', 'HALL-A', DATE '2017-01-16');
INSERT INTO machines (machine_id, machine_type, capacity_per_hour, status, location, last_maintenance)
    VALUES ('CNC-02', 'CNC', 100, 'OPERATIONAL', 'HALL-A', DATE '2017-02-06');
INSERT INTO machines (machine_id, machine_type, capacity_per_hour, status, location, last_maintenance)
    VALUES ('PRESS-01', 'PRESS', 80, 'OPERATIONAL', 'HALL-B', DATE '2017-01-23');
INSERT INTO machines (machine_id, machine_type, capacity_per_hour, status, location, last_maintenance)
    VALUES ('PRESS-02', 'PRESS', 80, 'MAINTENANCE', 'HALL-B', DATE '2017-02-27');

-- FG-100 is machined, then pressed; FG-200 is pressed; FG-300 is machined. Setup minutes
-- are charged when a machine last ran a different product.
INSERT INTO product_routing (product_id, step_no, machine_type, setup_minutes, minutes_per_unit)
    VALUES ('FG-100', 1, 'CNC', 30, 0.50);
INSERT INTO product_routing (product_id, step_no, machine_type, setup_minutes, minutes_per_unit)
    VALUES ('FG-100', 2, 'PRESS', 20, 0.20);
INSERT INTO product_routing (product_id, step_no, machine_type, setup_minutes, minutes_per_unit)
    VALUES ('FG-200', 1, 'PRESS', 25, 0.80);
INSERT INTO product_routing (product_id, step_no, machine_type, setup_minutes, minutes_per_unit)
    VALUES ('FG-300', 1, 'CNC', 45, 1.20);

-- Shift calendars (minutes from midnight in schedule.timezone, 1 = Monday): the CNC hall
-- runs two shifts, 06:00-22:00, the press hall one shift, 06:00-14:00, Monday to Friday.
INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) VALUES ('CNC-01', 1, 360, 1320);
INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) VALUES ('CNC-01', 2, 360, 1320);
INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) VALUES ('CNC-01', 3, 360, 1320);
INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) VALUES ('CNC-01', 4, 360, 1320);
INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) VALUES ('CNC-01', 5, 360, 1320);
INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) VALUES ('CNC-02', 1, 360, 1320);
INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) VALUES ('CNC-02', 2, 360, 1320);
INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) VALUES ('CNC-02', 3, 360, 1320);
INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) VALUES ('CNC-02', 4, 360, 1320);
INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) VALUES ('CNC-02', 5, 360, 1320);
INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) VALUES ('PRESS-01', 1, 360, 840);
INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) VALUES ('PRESS-01', 2, 360, 840);
INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) VALUES ('PRESS-01', 3, 360, 840);
INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) VALUES ('PRESS-01', 4, 360, 840);
INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) VALUES ('PRESS-01', 5, 360, 840);
INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) VALUES ('PRESS-02', 1, 360, 840);
INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) VALUES ('PRESS-02', 2, 360, 840);
INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) VALUES ('PRESS-02', 3, 360, 840);
INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) VALUES ('PRESS-02', 4, 360, 840);
INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) VALUES ('PRESS-02', 5, 360, 840);

-- CNC-01 is down for a spindle service on the first morning of the demo horizon, so the
-- first FG-100 order finishes earlier on CNC-02.
INSERT INTO machine_downtime (downtime_id, machine_id, start_time, end_time, reason)
    VALUES (seq_downtime.NEXTVAL, 'CNC-01', TIMESTAMP '2017-03-01 08:00:00', TIMESTAMP '2017-03-01 12:00:00',
            'Spindle service');

INSERT INTO material_inventory (material_id, material_name, quantity_available, quantity_reserved,
        reorder_level, unit_of_measure, warehouse_location)
    VALUES ('RM-STEEL', 'Steel bar 20 mm', 5000, 0, 1000, 'KG', 'WH-01');
INSERT INTO material_inventory (material_id, material_name, quantity_available, quantity_reserved,
        reorder_level, unit_of_measure, warehouse_location)
    VALUES ('RM-ALU', 'Aluminium sheet 2 mm', 2000, 0, 500, 'KG', 'WH-01');
INSERT INTO material_inventory (material_id, material_name, quantity_available, quantity_reserved,
        reorder_level, unit_of_measure, warehouse_location)
    VALUES ('RM-BOLT', 'Hex bolt M8', 10000, 0, 2000, 'PC', 'WH-02');
INSERT INTO material_inventory (material_id, material_name, quantity_available, quantity_reserved,
        reorder_level, unit_of_measure, warehouse_location)
    VALUES ('RM-PAINT', 'Primer paint', 80, 0, 100, 'L', 'WH-03');

INSERT INTO bill_of_materials (product_id, material_id, qty_per_unit) VALUES ('FG-100', 'RM-STEEL', 2.000);
INSERT INTO bill_of_materials (product_id, material_id, qty_per_unit) VALUES ('FG-200', 'RM-ALU', 1.500);
INSERT INTO bill_of_materials (product_id, material_id, qty_per_unit) VALUES ('FG-200', 'RM-BOLT', 4.000);
INSERT INTO bill_of_materials (product_id, material_id, qty_per_unit) VALUES ('FG-300', 'RM-STEEL', 1.000);
INSERT INTO bill_of_materials (product_id, material_id, qty_per_unit) VALUES ('FG-300', 'RM-PAINT', 0.500);
