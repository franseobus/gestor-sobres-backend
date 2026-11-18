
CREATE TABLE notificaciones (
    id BIGSERIAL PRIMARY KEY,

    usuario_id BIGINT NOT NULL,
    ejecucion_id BIGINT NOT NULL,
    intento_id BIGINT NOT NULL,

    tipo VARCHAR(40) NOT NULL,
    titulo VARCHAR(150) NOT NULL,
    mensaje VARCHAR(500) NOT NULL,

    leida BOOLEAN NOT NULL DEFAULT FALSE,

    fecha_creacion TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    fecha_lectura TIMESTAMP,

    CONSTRAINT fk_notificaciones_usuario
        FOREIGN KEY (usuario_id)
        REFERENCES usuarios(id),

    CONSTRAINT fk_notificaciones_ejecucion
        FOREIGN KEY (ejecucion_id)
        REFERENCES gastos_recurrentes_ejecuciones(id),

    CONSTRAINT fk_notificaciones_intento
        FOREIGN KEY (intento_id)
        REFERENCES gastos_recurrentes_ejecuciones_intentos(id),

    CONSTRAINT uk_notificaciones_intento
        UNIQUE (intento_id)
);

CREATE INDEX idx_notificaciones_usuario_fecha
    ON notificaciones (usuario_id, fecha_creacion DESC);

CREATE INDEX idx_notificaciones_usuario_leida
    ON notificaciones (usuario_id, leida);
