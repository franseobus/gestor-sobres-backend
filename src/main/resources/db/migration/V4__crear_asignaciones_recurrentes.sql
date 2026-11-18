
CREATE TABLE asignaciones_recurrentes (
    id BIGSERIAL PRIMARY KEY,

    usuario_id BIGINT NOT NULL,
    sobre_id BIGINT NOT NULL,

    nombre VARCHAR(100) NOT NULL,
    importe NUMERIC(12, 2) NOT NULL,
    prioridad INTEGER NOT NULL DEFAULT 100,

    activo BOOLEAN NOT NULL DEFAULT TRUE,
    ultima_ejecucion DATE,

    fecha_creacion TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_asignaciones_recurrentes_usuario
        FOREIGN KEY (usuario_id)
        REFERENCES usuarios(id),

    CONSTRAINT fk_asignaciones_recurrentes_sobre
        FOREIGN KEY (sobre_id)
        REFERENCES sobres(id),

    CONSTRAINT chk_asignaciones_recurrentes_importe
        CHECK (importe > 0),

    CONSTRAINT chk_asignaciones_recurrentes_prioridad
        CHECK (prioridad > 0)
);

CREATE INDEX idx_asignaciones_recurrentes_usuario_activo_prioridad
    ON asignaciones_recurrentes (
        usuario_id,
        activo,
        prioridad,
        id
    );
