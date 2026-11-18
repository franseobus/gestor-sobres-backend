DROP TABLE asignaciones_recurrentes;

ALTER TABLE sobres
ADD COLUMN prioridad INTEGER NOT NULL DEFAULT 2;

ALTER TABLE sobres
ADD CONSTRAINT chk_sobres_prioridad
CHECK (prioridad IN (1, 2, 3));