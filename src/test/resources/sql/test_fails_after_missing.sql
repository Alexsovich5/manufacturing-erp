-- First statement refers to an object that does not exist (ignorable when dropping);
-- the second is a genuine error (duplicate column) that must still be reported.
DROP TABLE no_such_table CASCADE CONSTRAINTS;
CREATE TABLE broken_table (id NUMBER(10) PRIMARY KEY, id NUMBER(10));
