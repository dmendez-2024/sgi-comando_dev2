-- Lecturas de placas (LPR) que un proveedor externo envía a SGI Comando (LPR_SGI_COM_0001_v001).
-- Una fila por lectura. Las imágenes (cuadro completo y recorte de la placa) van a MinIO; aquí solo su ubicación,
-- tamaño y sha256. La repetición de una lectura se detecta por (instancia, remitente, reading_id) y su contenido por
-- content_sha256. point_id y component_id quedan vacíos hasta que se asocie cada cámara a un punto.
CREATE TABLE lpr_reading (
    id                       uuid PRIMARY KEY,
    instance_country_id      uuid         NOT NULL,
    -- Remitente: sub y correo del token de IDENT con el que se envió.
    sender_subject           varchar(120) NOT NULL,
    sender_email             varchar(160),
    reading_id               varchar(40)  NOT NULL,
    content_sha256           char(64)     NOT NULL,
    correlation_id           varchar(80),
    received_at              timestamptz  NOT NULL,
    -- Identificación
    license_plate            varchar(16)  NOT NULL,
    detected_at              timestamptz  NOT NULL,
    source_created_at        timestamptz,
    source_updated_at        timestamptz,
    event_type               integer,
    object_detection         varchar(40),
    tracker_id               varchar(60),
    pod_name                 varchar(120),
    -- Cámara y cliente (identificadores del proveedor)
    camera_id                bigint       NOT NULL,
    camera_label             varchar(160),
    camera_external_id       varchar(120),
    camera_group_id          bigint,
    camera_group_external_id varchar(120),
    client_id                bigint,
    client_external_id       bigint,
    -- Vehículo
    vehicle_type             varchar(40),
    car_type                 varchar(40),
    car_color                varchar(40),
    car_brand                varchar(80),
    car_model                varchar(80),
    -- Dirección
    direction                integer,
    direction_label          varchar(120),
    -- Geometría y confianza
    confidence               numeric(6, 5) NOT NULL CHECK (confidence BETWEEN 0 AND 1),
    frame_width              integer      NOT NULL CHECK (frame_width > 0),
    frame_height             integer      NOT NULL CHECK (frame_height > 0),
    bbox_car                 jsonb        NOT NULL,
    bbox_plate               jsonb        NOT NULL,
    bbox_list                jsonb,
    occlusion                boolean,
    occlusion_plate          smallint CHECK (occlusion_plate IN (0, 1)),
    count_occlusion          integer CHECK (count_occlusion >= 0),
    -- Imágenes en MinIO
    image_bucket             varchar(63)  NOT NULL,
    image_key                varchar(300) NOT NULL,
    image_sha256             char(64)     NOT NULL,
    image_bytes              integer      NOT NULL,
    plate_image_key          varchar(300) NOT NULL,
    plate_image_sha256       char(64)     NOT NULL,
    plate_image_bytes        integer      NOT NULL,
    -- Asociación futura con la operación de Cajamarca
    point_id                 uuid,
    component_id             uuid,
    CONSTRAINT ux_lpr_reading_sender_reading UNIQUE (instance_country_id, sender_subject, reading_id)
);

CREATE INDEX ix_lpr_reading_plate ON lpr_reading (instance_country_id, license_plate, detected_at DESC);
CREATE INDEX ix_lpr_reading_camera ON lpr_reading (instance_country_id, camera_id, detected_at DESC);
CREATE INDEX ix_lpr_reading_detected ON lpr_reading (instance_country_id, detected_at DESC);
