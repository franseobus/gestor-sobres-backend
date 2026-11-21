CREATE TABLE b1_intento (valor text CHECK (length(valor) < 5));
INSERT INTO b1_intento (valor) VALUES ('B1_FLYWAY_FILA');
