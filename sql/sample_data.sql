-- Sample master data for the demo: machines, routings, bills of materials and stock.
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

INSERT INTO product_routing (product_id, machine_type, minutes_per_unit) VALUES ('FG-100', 'CNC', 0.50);
INSERT INTO product_routing (product_id, machine_type, minutes_per_unit) VALUES ('FG-200', 'PRESS', 0.80);
INSERT INTO product_routing (product_id, machine_type, minutes_per_unit) VALUES ('FG-300', 'CNC', 1.20);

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
