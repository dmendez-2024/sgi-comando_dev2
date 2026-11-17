-- Las estimaciones entre hitos no aplican los límites de una serie GPS continua.
ALTER TABLE patrol_distance_measurement ALTER COLUMN max_accuracy_m DROP NOT NULL;
ALTER TABLE patrol_distance_measurement ALTER COLUMN max_gap_seconds DROP NOT NULL;
