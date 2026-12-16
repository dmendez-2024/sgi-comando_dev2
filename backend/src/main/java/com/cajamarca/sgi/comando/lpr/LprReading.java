package com.cajamarca.sgi.comando.lpr;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Una lectura de placa ya validada (diccionario de datos LPR, 33 campos). Las cajas van como JSON de texto, tal como
 * llegaron. {@code image} y {@code plateImage} son los JPEG ya decodificados del base64; {@code contentSha256}
 * identifica el contenido completo para distinguir una repetición de un id reutilizado con otros datos.
 */
record LprReading(
        String readingId, String licensePlate, Instant detectedAt, Instant sourceCreatedAt, Instant sourceUpdatedAt,
        Integer eventType, String objectDetection, String trackerId, String podName,
        long cameraId, String cameraLabel, String cameraExternalId, Long cameraGroupId, String cameraGroupExternalId,
        Long clientId, Long clientExternalId,
        String vehicleType, String carType, String carColor, String carBrand, String carModel,
        Integer direction, String directionLabel,
        BigDecimal confidence, int frameWidth, int frameHeight, String bboxCar, String bboxPlate, String bboxList,
        Boolean occlusion, Integer occlusionPlate, Integer countOcclusion,
        byte[] image, String imageSha256, byte[] plateImage, String plateImageSha256,
        String contentSha256) {
}
