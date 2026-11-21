-- Acreditar el titular de una ejecución sin cambiar ninguna de sus referencias históricas.
ALTER TABLE gastos_recurrentes_ejecuciones ADD COLUMN usuario_id BIGINT;
ALTER TABLE ingresos_recurrentes_ejecuciones ADD COLUMN usuario_id BIGINT;

UPDATE gastos_recurrentes_ejecuciones e SET usuario_id = g.usuario_id
FROM gastos_recurrentes g WHERE g.id = e.gasto_recurrente_id;

UPDATE ingresos_recurrentes_ejecuciones e SET usuario_id = i.usuario_id
FROM ingresos_recurrentes i WHERE i.id = e.ingreso_recurrente_id;

ALTER TABLE gastos_recurrentes_ejecuciones ALTER COLUMN usuario_id SET NOT NULL;
ALTER TABLE ingresos_recurrentes_ejecuciones ALTER COLUMN usuario_id SET NOT NULL;

-- Los escritores que aportan la configuración solamente conservan su contrato de INSERT.
CREATE FUNCTION completar_titular_ejecucion_gasto() RETURNS trigger
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    SELECT usuario_id INTO NEW.usuario_id FROM gastos_recurrentes WHERE id = NEW.gasto_recurrente_id;
    IF NOT FOUND AND NEW.gasto_recurrente_id IS NOT NULL THEN
        RAISE foreign_key_violation USING CONSTRAINT = 'fk_gasto_ejecucion_gasto',
            MESSAGE = 'La configuración de gasto recurrente no existe';
    END IF;
    RETURN NEW;
END;
$$;

CREATE FUNCTION completar_titular_ejecucion_ingreso() RETURNS trigger
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    SELECT usuario_id INTO NEW.usuario_id FROM ingresos_recurrentes WHERE id = NEW.ingreso_recurrente_id;
    IF NOT FOUND AND NEW.ingreso_recurrente_id IS NOT NULL THEN
        RAISE foreign_key_violation USING CONSTRAINT = 'fk_ingreso_ejecucion_ingreso',
            MESSAGE = 'La configuración de ingreso recurrente no existe';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER completar_titular_ejecucion_gasto
    BEFORE INSERT ON gastos_recurrentes_ejecuciones
    FOR EACH ROW WHEN (NEW.usuario_id IS NULL)
    EXECUTE FUNCTION completar_titular_ejecucion_gasto();

CREATE TRIGGER completar_titular_ejecucion_ingreso
    BEFORE INSERT ON ingresos_recurrentes_ejecuciones
    FOR EACH ROW WHEN (NEW.usuario_id IS NULL)
    EXECUTE FUNCTION completar_titular_ejecucion_ingreso();

ALTER TABLE sobres ADD CONSTRAINT uk_sobre_usuario_id UNIQUE (usuario_id, id);
ALTER TABLE movimientos ADD CONSTRAINT uk_movimiento_usuario_id UNIQUE (usuario_id, id);
ALTER TABLE gastos_recurrentes ADD CONSTRAINT uk_gasto_recurrente_usuario_id UNIQUE (usuario_id, id);
ALTER TABLE ingresos_recurrentes ADD CONSTRAINT uk_ingreso_recurrente_usuario_id UNIQUE (usuario_id, id);
ALTER TABLE gastos_recurrentes_ejecuciones ADD CONSTRAINT uk_gasto_ejecucion_usuario_id UNIQUE (usuario_id, id);
ALTER TABLE ingresos_recurrentes_ejecuciones ADD CONSTRAINT uk_ingreso_ejecucion_usuario_id UNIQUE (usuario_id, id);
ALTER TABLE gastos_recurrentes_ejecuciones_intentos ADD CONSTRAINT uk_gasto_intento_ejecucion_id UNIQUE (ejecucion_id, id);
ALTER TABLE ingresos_recurrentes_ejecuciones_intentos ADD CONSTRAINT uk_ingreso_intento_ejecucion_id UNIQUE (ejecucion_id, id);

ALTER TABLE sobres
    ADD CONSTRAINT chk_sobre_importes_sin_nan CHECK (
        presupuesto_mensual <> 'NaN'::numeric AND importe_asignado_periodo <> 'NaN'::numeric
    ) NOT VALID;

ALTER TABLE movimientos
    ADD CONSTRAINT fk_movimiento_sobre_titular FOREIGN KEY (usuario_id, sobre_id)
        REFERENCES sobres (usuario_id, id) NOT VALID,
    ADD CONSTRAINT fk_movimiento_gasto_titular FOREIGN KEY (usuario_id, gasto_recurrente_id)
        REFERENCES gastos_recurrentes (usuario_id, id) ON DELETE RESTRICT NOT VALID,
    ADD CONSTRAINT fk_movimiento_ingreso_titular FOREIGN KEY (usuario_id, ingreso_recurrente_id)
        REFERENCES ingresos_recurrentes (usuario_id, id) ON DELETE RESTRICT NOT VALID,
    ADD CONSTRAINT chk_movimiento_importe_sin_nan CHECK (importe <> 'NaN'::numeric) NOT VALID,
    ADD CONSTRAINT chk_movimiento_tipo_origen_recurrente CHECK (
        (gasto_recurrente_id IS NULL OR tipo = 'GASTO')
        AND (ingreso_recurrente_id IS NULL OR tipo = 'INGRESO')
    ) NOT VALID;

ALTER TABLE movimientos_presupuesto
    ADD CONSTRAINT fk_presupuesto_sobre_titular FOREIGN KEY (usuario_id, sobre_id)
        REFERENCES sobres (usuario_id, id) NOT VALID,
    ADD CONSTRAINT fk_presupuesto_movimiento_titular FOREIGN KEY (usuario_id, movimiento_id)
        REFERENCES movimientos (usuario_id, id) NOT VALID,
    ADD CONSTRAINT chk_presupuesto_importe_sin_nan CHECK (importe <> 'NaN'::numeric) NOT VALID,
    ADD CONSTRAINT chk_presupuesto_signo_tipo CHECK (
        (tipo <> 'ASIGNACION' OR importe > 0) AND (tipo <> 'RETIRADA' OR importe < 0)
    ) NOT VALID;

ALTER TABLE gastos_recurrentes
    ADD CONSTRAINT fk_gasto_recurrente_sobre_titular FOREIGN KEY (usuario_id, sobre_id)
        REFERENCES sobres (usuario_id, id) NOT VALID,
    ADD CONSTRAINT chk_gasto_recurrente_importe_sin_nan CHECK (importe <> 'NaN'::numeric) NOT VALID;

ALTER TABLE ingresos_recurrentes
    ADD CONSTRAINT chk_ingreso_recurrente_importe_sin_nan CHECK (importe <> 'NaN'::numeric) NOT VALID;

-- MATCH SIMPLE conserva referencias opcionales. El titular se acredita también contra la configuración.
ALTER TABLE gastos_recurrentes_ejecuciones
    ADD CONSTRAINT fk_gasto_ejecucion_configuracion_titular FOREIGN KEY (usuario_id, gasto_recurrente_id)
        REFERENCES gastos_recurrentes (usuario_id, id) NOT VALID,
    ADD CONSTRAINT fk_gasto_ejecucion_sobre_titular FOREIGN KEY (usuario_id, sobre_id)
        REFERENCES sobres (usuario_id, id) NOT VALID,
    ADD CONSTRAINT fk_gasto_ejecucion_movimiento_titular FOREIGN KEY (usuario_id, movimiento_id)
        REFERENCES movimientos (usuario_id, id) NOT VALID,
    ADD CONSTRAINT chk_gasto_ejecucion_importe_sin_nan CHECK (importe IS NULL OR importe <> 'NaN'::numeric) NOT VALID;

ALTER TABLE ingresos_recurrentes_ejecuciones
    ADD CONSTRAINT fk_ingreso_ejecucion_configuracion_titular FOREIGN KEY (usuario_id, ingreso_recurrente_id)
        REFERENCES ingresos_recurrentes (usuario_id, id) ON DELETE RESTRICT NOT VALID,
    ADD CONSTRAINT fk_ingreso_ejecucion_movimiento_titular FOREIGN KEY (usuario_id, movimiento_id)
        REFERENCES movimientos (usuario_id, id) NOT VALID,
    ADD CONSTRAINT chk_ingreso_ejecucion_importe_sin_nan CHECK (importe IS NULL OR importe <> 'NaN'::numeric) NOT VALID;

ALTER TABLE gastos_recurrentes_ejecuciones_intentos
    ADD CONSTRAINT chk_gasto_ejecucion_intento_resultado CHECK (resultado IN ('FALLIDO', 'EJECUTADO')) NOT VALID;

ALTER TABLE notificaciones
    ADD CONSTRAINT fk_notificacion_ejecucion_gasto_titular FOREIGN KEY (usuario_id, ejecucion_gasto_id)
        REFERENCES gastos_recurrentes_ejecuciones (usuario_id, id) NOT VALID,
    ADD CONSTRAINT fk_notificacion_ejecucion_ingreso_titular FOREIGN KEY (usuario_id, ejecucion_ingreso_id)
        REFERENCES ingresos_recurrentes_ejecuciones (usuario_id, id) NOT VALID,
    ADD CONSTRAINT fk_notificacion_intento_gasto_ejecucion FOREIGN KEY (ejecucion_gasto_id, intento_gasto_id)
        REFERENCES gastos_recurrentes_ejecuciones_intentos (ejecucion_id, id) NOT VALID,
    ADD CONSTRAINT fk_notificacion_intento_ingreso_ejecucion FOREIGN KEY (ejecucion_ingreso_id, intento_ingreso_id)
        REFERENCES ingresos_recurrentes_ejecuciones_intentos (ejecucion_id, id) NOT VALID;

-- La validación se completa en la misma transacción. Una infracción previa aborta V18.
ALTER TABLE sobres VALIDATE CONSTRAINT chk_sobre_importes_sin_nan;

ALTER TABLE movimientos
    VALIDATE CONSTRAINT fk_movimiento_sobre_titular,
    VALIDATE CONSTRAINT fk_movimiento_gasto_titular,
    VALIDATE CONSTRAINT fk_movimiento_ingreso_titular,
    VALIDATE CONSTRAINT chk_movimiento_importe_sin_nan,
    VALIDATE CONSTRAINT chk_movimiento_tipo_origen_recurrente;

ALTER TABLE movimientos_presupuesto
    VALIDATE CONSTRAINT fk_presupuesto_sobre_titular,
    VALIDATE CONSTRAINT fk_presupuesto_movimiento_titular,
    VALIDATE CONSTRAINT chk_presupuesto_importe_sin_nan,
    VALIDATE CONSTRAINT chk_presupuesto_signo_tipo;

ALTER TABLE gastos_recurrentes
    VALIDATE CONSTRAINT fk_gasto_recurrente_sobre_titular,
    VALIDATE CONSTRAINT chk_gasto_recurrente_importe_sin_nan;

ALTER TABLE ingresos_recurrentes VALIDATE CONSTRAINT chk_ingreso_recurrente_importe_sin_nan;

ALTER TABLE gastos_recurrentes_ejecuciones
    VALIDATE CONSTRAINT fk_gasto_ejecucion_configuracion_titular,
    VALIDATE CONSTRAINT fk_gasto_ejecucion_sobre_titular,
    VALIDATE CONSTRAINT fk_gasto_ejecucion_movimiento_titular,
    VALIDATE CONSTRAINT chk_gasto_ejecucion_importe_sin_nan;

ALTER TABLE ingresos_recurrentes_ejecuciones
    VALIDATE CONSTRAINT fk_ingreso_ejecucion_configuracion_titular,
    VALIDATE CONSTRAINT fk_ingreso_ejecucion_movimiento_titular,
    VALIDATE CONSTRAINT chk_ingreso_ejecucion_importe_sin_nan;

ALTER TABLE gastos_recurrentes_ejecuciones_intentos VALIDATE CONSTRAINT chk_gasto_ejecucion_intento_resultado;

ALTER TABLE notificaciones
    VALIDATE CONSTRAINT fk_notificacion_ejecucion_gasto_titular,
    VALIDATE CONSTRAINT fk_notificacion_ejecucion_ingreso_titular,
    VALIDATE CONSTRAINT fk_notificacion_intento_gasto_ejecucion,
    VALIDATE CONSTRAINT fk_notificacion_intento_ingreso_ejecucion;
