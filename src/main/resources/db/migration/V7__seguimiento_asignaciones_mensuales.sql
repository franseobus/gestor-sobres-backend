ALTER TABLE sobres
ADD COLUMN periodo_asignacion VARCHAR(7);

ALTER TABLE sobres
ADD COLUMN importe_asignado_periodo NUMERIC(12, 2)
NOT NULL DEFAULT 0;

ALTER TABLE sobres
ADD CONSTRAINT chk_sobres_importe_asignado_periodo
CHECK (importe_asignado_periodo >= 0);