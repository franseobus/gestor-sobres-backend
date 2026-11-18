CREATE TABLE usuarios (
    id BIGSERIAL PRIMARY KEY,
    nombre VARCHAR(100) NOT NULL,
    email VARCHAR(150) NOT NULL UNIQUE,
    contrasena VARCHAR(255) NOT NULL,
    fecha_creacion TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE sobres (
    id BIGSERIAL PRIMARY KEY,
    usuario_id BIGINT NOT NULL,
    nombre VARCHAR(100) NOT NULL,
    descripcion VARCHAR(255),
    icono VARCHAR(50),
    color VARCHAR(50),
    activo BOOLEAN NOT NULL DEFAULT TRUE,
    fecha_creacion TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_sobre_usuario
        FOREIGN KEY (usuario_id)
        REFERENCES usuarios(id)
);

CREATE TABLE movimientos (
    id BIGSERIAL PRIMARY KEY,
    usuario_id BIGINT NOT NULL,
    sobre_id BIGINT,
    tipo VARCHAR(20) NOT NULL,
    importe NUMERIC(12,2) NOT NULL,
    concepto VARCHAR(255) NOT NULL,
    fecha DATE NOT NULL,
    fecha_creacion TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_movimiento_usuario
        FOREIGN KEY (usuario_id)
        REFERENCES usuarios(id),

    CONSTRAINT fk_movimiento_sobre
        FOREIGN KEY (sobre_id)
        REFERENCES sobres(id),

    CONSTRAINT chk_movimiento_tipo
        CHECK (tipo IN ('INGRESO', 'GASTO')),

    CONSTRAINT chk_movimiento_importe
        CHECK (importe > 0)
);

CREATE TABLE movimientos_presupuesto (
    id BIGSERIAL PRIMARY KEY,
    operacion_id BIGINT NOT NULL,
    usuario_id BIGINT NOT NULL,
    sobre_id BIGINT NOT NULL,
    importe NUMERIC(12,2) NOT NULL,
    concepto VARCHAR(255),
    fecha DATE NOT NULL,

    CONSTRAINT fk_presupuesto_usuario
        FOREIGN KEY (usuario_id)
        REFERENCES usuarios(id),

    CONSTRAINT fk_presupuesto_sobre
        FOREIGN KEY (sobre_id)
        REFERENCES sobres(id),

    CONSTRAINT chk_presupuesto_importe
        CHECK (importe <> 0)
);

CREATE TABLE ingresos_recurrentes (
    id BIGSERIAL PRIMARY KEY,
    usuario_id BIGINT NOT NULL,
    nombre VARCHAR(100) NOT NULL,
    importe NUMERIC(12,2) NOT NULL,
    dia_mes SMALLINT NOT NULL,
    activo BOOLEAN NOT NULL DEFAULT TRUE,
    ultima_ejecucion DATE,
    fecha_creacion TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_ingreso_recurrente_usuario
        FOREIGN KEY (usuario_id)
        REFERENCES usuarios(id),

    CONSTRAINT chk_ingreso_recurrente_importe
        CHECK (importe > 0),

    CONSTRAINT chk_ingreso_recurrente_dia
        CHECK (dia_mes BETWEEN 1 AND 31)
);

CREATE TABLE gastos_recurrentes (
    id BIGSERIAL PRIMARY KEY,
    usuario_id BIGINT NOT NULL,
    sobre_id BIGINT NOT NULL,
    nombre VARCHAR(100) NOT NULL,
    importe NUMERIC(12,2) NOT NULL,
    dia_mes SMALLINT NOT NULL,
    activo BOOLEAN NOT NULL DEFAULT TRUE,
    ultima_ejecucion DATE,
    fecha_creacion TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_gasto_recurrente_usuario
        FOREIGN KEY (usuario_id)
        REFERENCES usuarios(id),

    CONSTRAINT fk_gasto_recurrente_sobre
        FOREIGN KEY (sobre_id)
        REFERENCES sobres(id),

    CONSTRAINT chk_gasto_recurrente_importe
        CHECK (importe > 0),

    CONSTRAINT chk_gasto_recurrente_dia
        CHECK (dia_mes BETWEEN 1 AND 31)
);