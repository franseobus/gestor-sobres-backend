ALTER TABLE notificaciones
    ADD COLUMN ejecucion_gasto_id BIGINT,
    ADD COLUMN intento_gasto_id BIGINT,
    ADD COLUMN ejecucion_ingreso_id BIGINT,
    ADD COLUMN intento_ingreso_id BIGINT;


UPDATE notificaciones
SET ejecucion_gasto_id = ejecucion_id,
    intento_gasto_id = intento_id;


ALTER TABLE notificaciones
    ADD CONSTRAINT fk_notificacion_ejecucion_gasto
        FOREIGN KEY (ejecucion_gasto_id)
        REFERENCES gastos_recurrentes_ejecuciones(id),

    ADD CONSTRAINT fk_notificacion_intento_gasto
        FOREIGN KEY (intento_gasto_id)
        REFERENCES gastos_recurrentes_ejecuciones_intentos(id),

    ADD CONSTRAINT fk_notificacion_ejecucion_ingreso
        FOREIGN KEY (ejecucion_ingreso_id)
        REFERENCES ingresos_recurrentes_ejecuciones(id),

    ADD CONSTRAINT fk_notificacion_intento_ingreso
        FOREIGN KEY (intento_ingreso_id)
        REFERENCES ingresos_recurrentes_ejecuciones_intentos(id);


ALTER TABLE notificaciones
    ADD CONSTRAINT chk_notificacion_origen
    CHECK (
        (
            ejecucion_gasto_id IS NOT NULL
            AND intento_gasto_id IS NOT NULL
            AND ejecucion_ingreso_id IS NULL
            AND intento_ingreso_id IS NULL
        )
        OR
        (
            ejecucion_gasto_id IS NULL
            AND intento_gasto_id IS NULL
            AND ejecucion_ingreso_id IS NOT NULL
            AND intento_ingreso_id IS NOT NULL
        )
    );


CREATE UNIQUE INDEX uk_notificacion_intento_gasto
    ON notificaciones (intento_gasto_id)
    WHERE intento_gasto_id IS NOT NULL;

CREATE UNIQUE INDEX uk_notificacion_intento_ingreso
    ON notificaciones (intento_ingreso_id)
    WHERE intento_ingreso_id IS NOT NULL;


ALTER TABLE notificaciones
    DROP CONSTRAINT fk_notificaciones_ejecucion,
    DROP CONSTRAINT fk_notificaciones_intento,
    DROP CONSTRAINT uk_notificaciones_intento;

ALTER TABLE notificaciones
    DROP COLUMN ejecucion_id,
    DROP COLUMN intento_id;


CREATE INDEX idx_notificacion_ejecucion_gasto
    ON notificaciones (ejecucion_gasto_id);

CREATE INDEX idx_notificacion_ejecucion_ingreso
    ON notificaciones (ejecucion_ingreso_id);
