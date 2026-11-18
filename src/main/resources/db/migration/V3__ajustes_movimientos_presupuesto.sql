CREATE SEQUENCE IF NOT EXISTS operacion_presupuesto_seq
    START WITH 1
    INCREMENT BY 1;

ALTER TABLE movimientos_presupuesto
    ALTER COLUMN sobre_id SET NOT NULL;