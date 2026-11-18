ALTER TABLE movimientos_presupuesto
    ADD COLUMN movimiento_id BIGINT;

ALTER TABLE movimientos_presupuesto
    ADD CONSTRAINT fk_movimientos_presupuesto_movimiento
    FOREIGN KEY (movimiento_id)
    REFERENCES movimientos (id);

CREATE INDEX idx_movimientos_presupuesto_movimiento_id
    ON movimientos_presupuesto (movimiento_id);