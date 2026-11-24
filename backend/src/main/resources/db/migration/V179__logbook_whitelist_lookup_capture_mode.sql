ALTER TABLE logbook_protocol_field
    DROP CONSTRAINT IF EXISTS logbook_protocol_field_capture_mode_check;

ALTER TABLE logbook_protocol_field
    ADD CONSTRAINT logbook_protocol_field_capture_mode_check
    CHECK (capture_mode IN (
        'MANUAL', 'BUSQUEDA_MANUAL', 'CAMARA', 'MANUAL_CAMARA',
        'MANUAL_QR', 'QR', 'CODIGO_BARRAS', 'NFC'
    ));
