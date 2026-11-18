ALTER TABLE movimientos
    ADD COLUMN ingreso_recurrente_id BIGINT
        REFERENCES ingresos_recurrentes(id)
        ON DELETE RESTRICT;

ALTER TABLE movimientos
    ADD COLUMN gasto_recurrente_id BIGINT
        REFERENCES gastos_recurrentes(id)
        ON DELETE RESTRICT;

ALTER TABLE movimientos
    ADD COLUMN periodo_recurrente DATE;


ALTER TABLE movimientos
    ADD CONSTRAINT chk_movimiento_recurrente_origen
    CHECK (
        (
            ingreso_recurrente_id IS NULL
            AND gasto_recurrente_id IS NULL
            AND periodo_recurrente IS NULL
        )
        OR
        (
            ingreso_recurrente_id IS NOT NULL
            AND gasto_recurrente_id IS NULL
            AND periodo_recurrente IS NOT NULL
            AND EXTRACT(DAY FROM periodo_recurrente) = 1
        )
        OR
        (
            ingreso_recurrente_id IS NULL
            AND gasto_recurrente_id IS NOT NULL
            AND periodo_recurrente IS NOT NULL
            AND EXTRACT(DAY FROM periodo_recurrente) = 1
        )
    );


CREATE UNIQUE INDEX uq_movimiento_ingreso_recurrente_mes
    ON movimientos (ingreso_recurrente_id, periodo_recurrente)
    WHERE ingreso_recurrente_id IS NOT NULL;

CREATE UNIQUE INDEX uq_movimiento_gasto_recurrente_mes
    ON movimientos (gasto_recurrente_id, periodo_recurrente)
    WHERE gasto_recurrente_id IS NOT NULL;



ALTER TABLE movimientos_presupuesto
    ALTER COLUMN sobre_id DROP NOT NULL;


ALTER TABLE movimientos_presupuesto
    ADD COLUMN tipo VARCHAR(20) NOT NULL
        DEFAULT 'ASIGNACION';

ALTER TABLE movimientos_presupuesto
    ADD CONSTRAINT chk_movimiento_presupuesto_tipo
    CHECK (
        tipo IN (
            'ASIGNACION',
            'RETIRADA',
            'TRANSFERENCIA'
        )
    );


ALTER TABLE movimientos_presupuesto
    ALTER COLUMN tipo DROP DEFAULT;
