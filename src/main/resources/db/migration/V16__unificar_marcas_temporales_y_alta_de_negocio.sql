-- Conservar el día civil que ya utilizaban las reglas de vigencia de V15.
ALTER TABLE ingresos_recurrentes ADD COLUMN fecha_alta_negocio DATE;
ALTER TABLE gastos_recurrentes ADD COLUMN fecha_alta_negocio DATE;

UPDATE ingresos_recurrentes SET fecha_alta_negocio = fecha_creacion::date;
UPDATE gastos_recurrentes SET fecha_alta_negocio = fecha_creacion::date;

ALTER TABLE ingresos_recurrentes ALTER COLUMN fecha_alta_negocio SET NOT NULL;
ALTER TABLE gastos_recurrentes ALTER COLUMN fecha_alta_negocio SET NOT NULL;

-- Convención para las marcas sin zona. PostgreSQL resuelve solapamientos y saltos de hora.
ALTER TABLE usuarios
    ALTER COLUMN fecha_creacion DROP DEFAULT,
    ALTER COLUMN fecha_creacion TYPE TIMESTAMPTZ USING fecha_creacion AT TIME ZONE 'Europe/Madrid',
    ALTER COLUMN fecha_creacion SET DEFAULT clock_timestamp();

ALTER TABLE sobres
    ALTER COLUMN fecha_creacion DROP DEFAULT,
    ALTER COLUMN fecha_creacion TYPE TIMESTAMPTZ USING fecha_creacion AT TIME ZONE 'Europe/Madrid',
    ALTER COLUMN fecha_creacion SET DEFAULT clock_timestamp();

ALTER TABLE movimientos
    ALTER COLUMN fecha_creacion DROP DEFAULT,
    ALTER COLUMN fecha_creacion TYPE TIMESTAMPTZ USING fecha_creacion AT TIME ZONE 'Europe/Madrid',
    ALTER COLUMN fecha_creacion SET DEFAULT clock_timestamp();

ALTER TABLE ingresos_recurrentes
    ALTER COLUMN fecha_creacion DROP DEFAULT,
    ALTER COLUMN fecha_creacion TYPE TIMESTAMPTZ USING fecha_creacion AT TIME ZONE 'Europe/Madrid',
    ALTER COLUMN fecha_creacion SET DEFAULT clock_timestamp();

ALTER TABLE gastos_recurrentes
    ALTER COLUMN fecha_creacion DROP DEFAULT,
    ALTER COLUMN fecha_creacion TYPE TIMESTAMPTZ USING fecha_creacion AT TIME ZONE 'Europe/Madrid',
    ALTER COLUMN fecha_creacion SET DEFAULT clock_timestamp();

ALTER TABLE notificaciones
    ALTER COLUMN fecha_creacion DROP DEFAULT,
    ALTER COLUMN fecha_creacion TYPE TIMESTAMPTZ USING fecha_creacion AT TIME ZONE 'Europe/Madrid',
    ALTER COLUMN fecha_creacion SET DEFAULT clock_timestamp(),
    ALTER COLUMN fecha_lectura TYPE TIMESTAMPTZ USING fecha_lectura AT TIME ZONE 'Europe/Madrid';

ALTER TABLE gastos_recurrentes_ejecuciones
    ALTER COLUMN fecha_ultimo_intento TYPE TIMESTAMPTZ USING fecha_ultimo_intento AT TIME ZONE 'Europe/Madrid',
    ALTER COLUMN fecha_ejecucion TYPE TIMESTAMPTZ USING fecha_ejecucion AT TIME ZONE 'Europe/Madrid',
    ALTER COLUMN fecha_cancelacion TYPE TIMESTAMPTZ USING fecha_cancelacion AT TIME ZONE 'Europe/Madrid';

ALTER TABLE ingresos_recurrentes_ejecuciones
    ALTER COLUMN fecha_ultimo_intento TYPE TIMESTAMPTZ USING fecha_ultimo_intento AT TIME ZONE 'Europe/Madrid',
    ALTER COLUMN fecha_ejecucion TYPE TIMESTAMPTZ USING fecha_ejecucion AT TIME ZONE 'Europe/Madrid';

ALTER TABLE gastos_recurrentes_ejecuciones_intentos
    ALTER COLUMN fecha_intento TYPE TIMESTAMPTZ USING fecha_intento AT TIME ZONE 'Europe/Madrid';

ALTER TABLE ingresos_recurrentes_ejecuciones_intentos
    ALTER COLUMN fecha_intento TYPE TIMESTAMPTZ USING fecha_intento AT TIME ZONE 'Europe/Madrid';

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM ingresos_recurrentes
        WHERE fecha_alta_negocio <> (fecha_creacion AT TIME ZONE 'Europe/Madrid')::date)
        OR EXISTS (SELECT 1 FROM gastos_recurrentes
        WHERE fecha_alta_negocio <> (fecha_creacion AT TIME ZONE 'Europe/Madrid')::date) THEN
        RAISE EXCEPTION 'V16: la conversión no conserva el día civil de alta';
    END IF;
END $$;
