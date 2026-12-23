-- Drops every object created by schema.sql, children before parents.
-- Oracle has no DROP ... IF EXISTS; SchemaLoader.reset ignores "object not found" errors.

DROP TABLE quality_checks CASCADE CONSTRAINTS;
DROP TABLE production_schedule CASCADE CONSTRAINTS;
DROP TABLE inventory_movements CASCADE CONSTRAINTS;
DROP TABLE bill_of_materials CASCADE CONSTRAINTS;
DROP TABLE product_routing CASCADE CONSTRAINTS;
DROP TABLE machine_downtime CASCADE CONSTRAINTS;
DROP TABLE machine_shifts CASCADE CONSTRAINTS;
DROP TABLE material_inventory CASCADE CONSTRAINTS;
DROP TABLE machines CASCADE CONSTRAINTS;
DROP TABLE production_orders CASCADE CONSTRAINTS;

DROP SEQUENCE seq_schedule;
DROP SEQUENCE seq_quality_check;
DROP SEQUENCE seq_movement;
DROP SEQUENCE seq_downtime;
