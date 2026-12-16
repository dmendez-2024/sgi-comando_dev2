-- Fotos livianas del historial de publicaciones.
-- FULL: snapshot_json guarda la foto completa de la semana (todas las versiones existentes quedan así).
-- DELTA: snapshot_json guarda solo lo que cambió respecto de la versión anterior; la foto completa se arma
-- desde la última FULL aplicando los cambios en orden (AssignmentPublicationService.historicalSnapshot).
ALTER TABLE assignment_publication
    ADD COLUMN snapshot_kind varchar(8) NOT NULL DEFAULT 'FULL'
    CONSTRAINT ck_assignment_publication_snapshot_kind CHECK (snapshot_kind IN ('FULL','DELTA'));
