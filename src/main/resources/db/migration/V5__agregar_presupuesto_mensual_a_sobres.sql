ALTER TABLE sobres
ADD COLUMN presupuesto_mensual NUMERIC(12, 2)
NOT NULL DEFAULT 0;

ALTER TABLE sobres
ADD CONSTRAINT chk_sobres_presupuesto_mensual
CHECK (presupuesto_mensual >= 0);