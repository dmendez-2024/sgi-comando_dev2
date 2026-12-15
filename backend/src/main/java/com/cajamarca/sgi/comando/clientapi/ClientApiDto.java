package com.cajamarca.sgi.comando.clientapi;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Mensajes del contrato de las interconexiones {@code SGI_CCC_SGI_COM_0001_v001} a {@code _0009_v001} (v1), con los nombres y el orden del OpenAPI que entrega el
 * CCC ({@code sitc/contracts/SGI_CCC_SGI_COM_0001_v001.openapi.yaml}). Los campos "(dato nuevo)" del contrato que
 * Comando todavía no tiene salen como null o lista vacía (contrato, regla 10).
 */
public final class ClientApiDto {
    private ClientApiDto() {}

    /** Página del contrato: {@code page}, {@code size}, {@code total}, {@code configurationVersion} e {@code items}. */
    public interface Paged {
        List<?> items();
    }

    // ---------- comunes ----------
    public record ErrorBody(String code, String message, String correlationId, List<FieldError> fields) {}
    public record FieldError(String field, String message) {}
    public record Ref(UUID id, String code, String name) {}
    public record PersonRef(UUID employeeId, String name) {}
    /**
     * IF16: monitorista asignado al usuario en el cliente hasta {@code until} (fin de su turno). {@code monitor} nulo si no
     * hay ningún monitorista de turno. {@code source}: POINT_MONITOR (monitorista del Punto) o COMPANY (de la Compañía).
     * {@code activeUsers}: usuarios del CCC que ese monitorista atiende ahora, contando a este.
     */
    public record MonitorAssignment(UUID clientId, PersonRef monitor, String source, Instant assignedAt, Instant until,
                                    int activeUsers) {}
    public record PlanPosition(double x, double y) {}
    public record GeoPosition(double latitude, double longitude) {}
    public record EvidenceRef(UUID evidenceId, String contentType, Instant capturedAt) {}

    // ---------- IF01 Novedades ----------
    public record OperationalItemPage(int page, int size, long total, String configurationVersion, List<OperationalItem> items)
        implements Paged {}
    public record OperationalItem(UUID id, UUID clientId, UUID pointId, UUID postId, String postName, String type,
                                  String category, String subcategory, String title, String description, String severity,
                                  String status, Routing routing, Instant occurredAt, Instant approvedAt, Instant finalizedAt,
                                  Instant updatedAt, Reporter reporter, PlanPosition planPosition, UUID linkedComponentId,
                                  List<TimelineStep> timeline, List<EvidenceRef> evidence) {}
    public record Routing(String target, String status, String referenceId, Instant startedAt, Instant endedAt) {}
    public record Reporter(String name, String source) {}
    public record TimelineStep(Instant at, String action, String actorName) {}

    // ---------- IF02 Puntos ----------
    public record PointPage(int page, int size, long total, String configurationVersion, Context context, ScopeInfo scope,
                            List<ClientPoint> items) implements Paged {}
    public record Context(UUID instanceCountryId, String countryCode, String timeZone) {}
    public record ScopeInfo(String type, UUID id, String label) {}
    public record ClientPoint(UUID id, String code, String name, String status, String province, String city, String pointType,
                              Ref client, Ref service, Ref company, Location location, List<PostSummary> posts,
                              SitePlanSummary sitePlan, Responsibles responsibles) {}
    public record Location(Double latitude, Double longitude, String source) {}
    public record PostSummary(UUID id, String code, String name, String postType, String format, String status,
                              GeoPosition geo, PlanPosition planPosition, List<ShiftTemplate> shifts) {}
    public record ShiftTemplate(String code, String name, String startTime, String endTime, Integer dayMask) {}
    public record SitePlanSummary(UUID packageId, int revisionNo, Integer widthPx, Integer heightPx, String planSha256,
                                  Instant publishedAt) {}
    public record Responsibles(PersonRef coordinator, PersonRef supervisor, PersonRef monitor) {}

    // ---------- IF03 Dotación ----------
    public record StaffingPage(int page, int size, long total, String configurationVersion, Instant at, List<PointStaffing> items)
        implements Paged {}
    /** {@code assignedToday}: agentes asignados en los turnos que empiezan hoy (hora local de la Instancia País). */
    public record PointStaffing(UUID pointId, Shift shift, NextRelief nextRelief, int required, int assigned, int present,
                                List<StaffAssignment> assignments, List<Vacancy> vacancies, int assignedToday) {}
    /** Resultado definitivo del sorteo de puestos de un punto y relevo. Solo sorteos aplicados; el puesto inicial no se expone. */
    public record PositionDrawPage(int page, int size, long total, String configurationVersion, List<PositionDrawResult> items)
        implements Paged {}
    public record PositionDrawResult(UUID pointId, String relevoKey, Instant relevoStartsAt, Instant executedAt,
                                     List<PositionDrawAssignment> assignments) {}
    public record PositionDrawAssignment(UUID postId, String postName, UUID employeeId, String employeeName, Instant startsAt, String shiftName) {}
    public record Shift(String name, Instant startsAt, Instant endsAt) {}
    public record NextRelief(Instant at, String shiftName) {}
    public record StaffAssignment(UUID assignmentId, UUID postId, String postName, PersonRef employee, Instant startsAt,
                                  Instant endsAt, String status, String presence, Instant presentSince, String activity,
                                  Instant lastReportAt, String equipment) {}
    public record Vacancy(UUID postId, String postName, String reason, Instant replacementEta) {}

    // ---------- IF04 Consignas ----------
    public record OrderPage(int page, int size, long total, String configurationVersion, List<Order> items) implements Paged {}
    public record Order(String id, String type, UUID pointId, UUID clientId, UUID postId, String postName, String title,
                        Instant scheduledAt, Instant windowEndsAt, Instant executedAt, String compliance, String observation,
                        PersonRef responsible, Checkpoints checkpoints, Origin origin, List<EvidenceRef> evidence,
                        String code, String pointName, String clientName, String companyName, String city,
                        Instant startedAt, String executionStatus, String progress) {}
    public record Checkpoints(int total, int completed, List<CheckpointReading> readings) {}
    public record CheckpointReading(int sequence, String name, Instant at, String result) {}
    public record Origin(String type, String name) {}

    /**
     * IF04 {@code /orders/summary}: un elemento por Punto con órdenes en [from, to), sin paginar (a lo sumo un elemento por
     * Punto del alcance). {@code evaluated}: órdenes COMPLIED, PARTIAL o MISSED; {@code complied}: COMPLIED. Los relevos son
     * el último que empezó hasta {@code now} y el primero después, dentro del rango.
     */
    public record OrderSummaryPage(int page, int size, long total, String configurationVersion, Instant from, Instant to,
                                   Instant now, List<PointOrderSummary> items) implements Paged {}
    public record PointOrderSummary(UUID pointId, int evaluated, int complied, Instant lastReliefAt, Instant nextReliefAt) {}
    /** IF01 {@code /operational-items/summary}: novedades abiertas (APPROVED) por Punto, para la foto del CCC. */
    public record OperationalItemSummaryPage(int page, int size, long total, String configurationVersion,
                                             List<PointOperationalItemSummary> items) implements Paged {}
    /**
     * {@code open}: APPROVED; {@code critical}: de ellas, severidad CRITICAL o HIGH; {@code criticalIncidentsNotRouted}:
     * de las críticas, incidentes (ni FINDING ni VULNERABILITY) que no se enviaron a STC.
     */
    public record PointOperationalItemSummary(UUID pointId, int open, int critical, int criticalIncidentsNotRouted) {}

    /** IF04 · Consignas · Ejecuciones: solo las columnas de la tabla de Consignas · Ejecuciones de Comando. */
    public record ConsignmentExecutionPage(int page, int size, long total, String configurationVersion,
                                           List<ConsignmentExecution> items) implements Paged {}
    public record ConsignmentExecution(String id, String type, String code, String name, String company, UUID clientId,
                                       String client, String city, UUID pointId, String point, String post, String responsible,
                                       Instant start, Instant end, String status, String result, int progressCurrent,
                                       int progressTotal) {}

    // ---------- IF05 Bitácora ----------
    /** IF05 {@code /logbook-records/summary}: registros de Bitácora del rango contados por Punto, para la foto del CCC. */
    public record LogbookSummaryPage(int page, int size, long total, String configurationVersion, Instant from, Instant to,
                                     Instant since, List<PointLogbookSummary> items) implements Paged {}
    /** {@code inside}: registros del rango sin salida; {@code enteredSince}: registros del rango con ingreso desde {@code since}. */
    public record PointLogbookSummary(UUID pointId, int inside, int enteredSince) {}
    public record LogbookPage(int page, int size, long total, String configurationVersion, List<LogbookRecord> items)
        implements Paged {}
    public record LogbookRecord(UUID id, UUID pointId, UUID clientId, UUID postId, String postName, String objectType,
                                String status, Instant enteredAt, Instant exitedAt, String subjectName,
                                IdentityDocument document, String company, String responsible, String description,
                                String vehiclePlate, String reason, String authorizedBy, PersonRef registeredBy,
                                List<EvidenceRef> evidence) {}
    public record IdentityDocument(String type, String label, String number, boolean masked) {}

    // ---------- IF06 Seguridad electrónica ----------
    public record SecurityComponentPage(int page, int size, long total, String configurationVersion,
                                        List<SecurityComponent> items) implements Paged {}
    /** Sin ip, port, username, password_cipher, stream_url, rtsp_path ni observations (contrato, regla 4). */
    public record SecurityComponent(UUID id, UUID pointId, UUID clientId, String code, String name, String family,
                                    String componentType, String cameraKind, String brand, String location, String coverage,
                                    String adminStatus, Connectivity connectivity, GeoPosition geo,
                                    ComponentPlanPosition planPosition, boolean streamingEnabled, UUID linkedCameraId,
                                    Object openVulnerability, Object maintenance, Object lastEvent, Instant lastTestAt) {}
    public record Connectivity(String status, Instant since, Instant lastCheckedAt) {}
    public record ComponentPlanPosition(double x, double y, Double orientationDeg) {}

    // ---------- IF07 Video / IF08 Evidencias ----------
    public record VideoStreamPage(int page, int size, long total, String configurationVersion, List<VideoStream> items)
        implements Paged {}
    public record VideoStream(UUID componentId, UUID pointId, String code, String protocol, String liveUrl, String snapshotUrl,
                              Instant expiresAt) {}
    public record SignedMedia(UUID evidenceId, String url, String contentType, Long sizeBytes, String sha256, Instant expiresAt) {}

    // ---------- IF09 Plano ----------
    public record SitePlan(UUID pointId, UUID packageId, int revisionNo, String levelCode, String levelName, Integer widthPx,
                           Integer heightPx, String contentType, String imageUrl, String imageSha256, Instant expiresAt,
                           Instant publishedAt, Double metersPerPixel, Layers layers) {}
    public record Layers(List<double[]> perimeter, List<Anchor> anchors, List<PatrolRoute> patrolRoutes, List<Object> gates,
                         List<Object> cameras, List<Object> fences, List<double[]> lights, List<Object> panicButtons) {}
    public record Anchor(UUID postId, String name, double x, double y) {}
    public record PatrolRoute(UUID patrolDefinitionId, String name, List<RouteCheckpoint> checkpoints) {}
    public record RouteCheckpoint(UUID checkpointId, int sequence, String name, double x, double y) {}

    // IF04 · Mapa de patrullas del Punto (/points/{pointId}/patrol-map)
    public record PatrolMap(UUID pointId, Instant now, Instant from, int days, LastPatrol lastPatrol, PatrolHeat heat) {}
    public record LastPatrol(UUID executionId, String patrolName, UUID postId, String postName, PersonRef responsible,
                             Instant startedAt, Instant finishedAt, String result, int checkpointsTotal,
                             int checkpointsCompleted, Double kilometers, boolean trackSimplified, List<TrackSample> track,
                             List<PatrolMapCheckpoint> checkpoints, List<PlannedCheckpoint> plannedRoute) {}
    public record TrackSample(Instant at, double latitude, double longitude, Double accuracyM) {}
    /** {@code positionSource}: GPS (marcación del Hito), CONFIGURED (posición del Hito), PLAN (plano ATS) o NONE. */
    public record PatrolMapCheckpoint(int sequence, UUID checkpointId, String name, Instant at, String result, Double latitude,
                                      Double longitude, Double accuracyM, String positionSource, Double x, Double y) {}
    /**
     * Hito de la ruta planificada (la definición que usó la ejecución), en el orden configurado. {@code positionSource}:
     * CONFIGURED (latitud/longitud del Hito), PLAN ({@code x}/{@code y} normalizados en el plano ATS vigente) o NONE.
     */
    public record PlannedCheckpoint(int sequence, UUID checkpointId, String name, Double latitude, Double longitude,
                                    String positionSource, Double x, Double y) {}
    public record PatrolHeat(int patrols, int readings, int unplaced, List<HeatPoint> points) {}
    /** Calor: {@code positionSource} GPS/CONFIGURED/PLAN (marcaciones de un Hito) o TRACK (celda del recorrido GPS; weight = patrullas). */
    public record HeatPoint(Double latitude, Double longitude, Double x, Double y, String positionSource, int weight) {}
}
