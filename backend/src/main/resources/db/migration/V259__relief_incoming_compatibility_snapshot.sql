-- Índice de compatibilidad del agente que entra, calculado al ejecutar el relevo (criterio del Word, pregunta 03:
-- habilidades vigentes al momento del relevo). Los relevos anteriores quedan nulos y la consulta usa el IC de la asignación.
ALTER TABLE relief_event
    ADD COLUMN incoming_compatibility_index numeric(5,2);
