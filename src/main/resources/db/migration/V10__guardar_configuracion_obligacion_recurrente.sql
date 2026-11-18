
ALTER TABLE gastos_recurrentes_ejecuciones
    ADD COLUMN nombre VARCHAR(100),
    ADD COLUMN importe NUMERIC(12, 2),
    ADD COLUMN sobre_id BIGINT,
    ADD COLUMN fecha_cancelacion TIMESTAMP;

ALTER TABLE gastos_recurrentes_ejecuciones
    ADD CONSTRAINT fk_gasto_ejecucion_sobre
    FOREIGN KEY (sobre_id) REFERENCES sobres(id);

ALTER TABLE gastos_recurrentes_ejecuciones
    ADD CONSTRAINT chk_gasto_ejecucion_importe
    CHECK (importe IS NULL OR importe > 0);

ALTER TABLE gastos_recurrentes_ejecuciones
    DROP CONSTRAINT chk_gasto_ejecucion_estado;

ALTER TABLE gastos_recurrentes_ejecuciones
    ADD CONSTRAINT chk_gasto_ejecucion_estado
    CHECK (estado IN ('PENDIENTE', 'EJECUTADO', 'CANCELADO'));
