-- Ejecutar una vez, después de comprobar que no existen recetas duplicadas.
ALTER TABLE dispensaciones
    ADD COLUMN id_reserva BIGINT NULL,
    ADD CONSTRAINT uk_dispensacion_receta UNIQUE (id_receta);
