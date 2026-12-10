-- El coordinador consulta Reportería OBSINT por Compañía, igual que Reportería Ad-Hoc.
-- Idempotente: vuelve a crear el chequeo con COMPANY incluido.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_obsint_managerial_report_scope') THEN
        ALTER TABLE obsint_managerial_report DROP CONSTRAINT ck_obsint_managerial_report_scope;
    END IF;
    ALTER TABLE obsint_managerial_report ADD CONSTRAINT ck_obsint_managerial_report_scope
        CHECK (scope_type IN ('INSTANCE', 'CLIENT', 'POINT', 'COMPANY'));
END $$;
