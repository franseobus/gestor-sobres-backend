CREATE INDEX idx_movimientos_usuario_sobre_fecha
    ON movimientos (usuario_id, sobre_id, fecha);

CREATE INDEX idx_presupuesto_usuario_sobre_fecha
    ON movimientos_presupuesto (usuario_id, sobre_id, fecha);
