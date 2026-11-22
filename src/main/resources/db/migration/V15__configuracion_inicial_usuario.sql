
ALTER TABLE usuarios
ADD COLUMN configuracion_inicial_completada BOOLEAN NOT NULL DEFAULT FALSE;

UPDATE usuarios
SET configuracion_inicial_completada = TRUE;
