package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.interconnections.InterconnectionIds;

import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.time.Instant;

/**
 * API de lectura para SGI: Client Command Center (SGI_CCC), CR-SGI_COM-0001. Nueve consultas GET, sin escritura, cada
 * una con su propia interconexión de CORE ({@code SGI_CCC_SGI_COM_0001_v001} a {@code SGI_CCC_SGI_COM_0009_v001}). El acceso lo controla {@link ClientApiGuard} con el token M2M
 * de IDENT (no la sesión de un usuario de Comando), por eso el recurso es {@code @PermitAll}.
 *
 * <p>Los parámetros llegan como texto y se validan aquí para responder {@code 400 INVALID_PARAMETER} con el campo,
 * en el formato de error del contrato.</p>
 */
@Path("/api/v1/client")
@Produces(MediaType.APPLICATION_JSON)
@PermitAll
public class ClientApiResource {
    /** Interconexión de CORE de cada servicio (IF01–IF09 del CR). */
    static final String IF01 = InterconnectionIds.CCC_OPERATIONAL_ITEMS, IF02 = InterconnectionIds.CCC_POINTS,
        IF03 = InterconnectionIds.CCC_STAFFING, IF04 = InterconnectionIds.CCC_ORDERS,
        IF05 = InterconnectionIds.CCC_LOGBOOK_RECORDS, IF06 = InterconnectionIds.CCC_SECURITY_COMPONENTS,
        IF07 = InterconnectionIds.CCC_LIVE_VIDEO, IF08 = InterconnectionIds.CCC_EVIDENCE_URL,
        IF09 = InterconnectionIds.CCC_SITE_PLAN;

    @Inject ClientApiGuard guard;
    @Inject ClientReportQueries reports;
    @Inject ClientPointQueries points;
    @Inject ClientStaffingQueries staffing;
    @Inject ClientPositionDrawQueries positionDraws;
    @Inject ClientOrderQueries orders;
    @Inject ClientPatrolMapQueries patrolMap;
    @Inject ClientConsignmentExecutionQueries executions;
    @Inject ClientLogbookQueries logbook;
    @Inject ClientDeviceQueries devices;
    @Inject ClientVideoQueries video;
    @Inject ClientEvidenceQueries evidence;

    /** IF01 Novedades aprobadas. */
    @GET @Path("/operational-items")
    public Response operationalItems(@Context HttpHeaders headers, @QueryParam("clientId") String clientId,
                                     @QueryParam("pointId") String pointId, @QueryParam("type") String type,
                                     @QueryParam("status") String status, @QueryParam("from") String from,
                                     @QueryParam("to") String to, @QueryParam("includeOpen") String includeOpen,
                                     @QueryParam("page") String page, @QueryParam("size") String size) {
        return guard.run(IF01, headers, pointId, clientId, r -> reports.items(r,
            ClientParams.uuid("clientId", clientId), ClientParams.uuid("pointId", pointId),
            ClientParams.oneOf("type", type, ClientReportQueries.TYPES),
            ClientParams.oneOf("status", status, ClientReportQueries.STATUSES),
            ClientParams.optionalRange(from, to), ClientParams.bool("includeOpen", includeOpen, false),
            ClientParams.paging(page, size)));
    }

    /** IF02 Puntos del alcance con puestos, plano y responsables. */
    @GET @Path("/points")
    public Response points(@Context HttpHeaders headers, @QueryParam("clientId") String clientId,
                           @QueryParam("pointId") String pointId, @QueryParam("page") String page,
                           @QueryParam("size") String size) {
        return guard.run(IF02, headers, pointId, clientId, r -> points.points(r,
            ClientParams.uuid("clientId", clientId), ClientParams.uuid("pointId", pointId), ClientParams.paging(page, size)));
    }

    /** IF03 Dotación del turno vigente. */
    @GET @Path("/staffing")
    public Response staffing(@Context HttpHeaders headers, @QueryParam("pointId") String pointId,
                             @QueryParam("at") String at, @QueryParam("page") String page, @QueryParam("size") String size) {
        return guard.run(IF03, headers, pointId, null, r -> {
            Instant when = ClientParams.instant("at", at);
            return staffing.staffing(r, ClientParams.uuid("pointId", pointId), when == null ? r.now() : when,
                ClientParams.paging(page, size));
        });
    }

    /** IF03 Resultado del sorteo de puestos: solo lectura, solo sorteos aplicados de los puntos del alcance. */
    @GET @Path("/staffing/position-draws")
    public Response positionDraws(@Context HttpHeaders headers, @QueryParam("pointId") String pointId,
                                  @QueryParam("from") String from, @QueryParam("to") String to,
                                  @QueryParam("page") String page, @QueryParam("size") String size) {
        return guard.run(IF03, headers, pointId, null, r -> positionDraws.draws(r, ClientParams.uuid("pointId", pointId),
            ClientParams.requiredRange(from, to), ClientParams.paging(page, size)));
    }

    /** IF04 Relevos, patrullas y consignas con su cumplimiento. */
    @GET @Path("/orders")
    public Response orders(@Context HttpHeaders headers, @QueryParam("pointId") String pointId,
                           @QueryParam("type") String type, @QueryParam("from") String from, @QueryParam("to") String to,
                           @QueryParam("page") String page, @QueryParam("size") String size) {
        return guard.run(IF04, headers, pointId, null, r -> orders.orders(r, ClientParams.uuid("pointId", pointId),
            ClientParams.oneOf("type", type, ClientOrderQueries.TYPES), ClientParams.requiredRange(from, to),
            ClientParams.paging(page, size)));
    }

    /**
     * IF04 Resumen de órdenes por Punto (evaluadas, cumplidas, relevo anterior y siguiente): los contadores del listado del
     * CCC sin descargar el detalle. Mismas órdenes que {@code /orders} y misma interconexión.
     */
    /**
     * IF01: novedades abiertas por Punto (misma interconexión que {@code /operational-items}). La foto del CCC solo
     * cuenta las abiertas; con este resumen no las descarga página a página.
     */
    @GET @Path("/operational-items/summary")
    public Response operationalItemsSummary(@Context HttpHeaders headers, @QueryParam("clientId") String clientId,
                                            @QueryParam("pointId") String pointId) {
        return guard.run(IF01, headers, pointId, clientId, r -> reports.summary(r,
            ClientParams.uuid("clientId", clientId), ClientParams.uuid("pointId", pointId)));
    }

    @GET @Path("/orders/summary")
    public Response ordersSummary(@Context HttpHeaders headers, @QueryParam("pointId") String pointId,
                                  @QueryParam("from") String from, @QueryParam("to") String to) {
        return guard.run(IF04, headers, pointId, null, r -> orders.summary(r, ClientParams.uuid("pointId", pointId),
            ClientParams.requiredRange(from, to)));
    }

    /**
     * IF04 Consignas · Ejecuciones: las mismas filas y columnas que la pantalla de Consignas de Comando (relevos,
     * patrullas y consignas ad-hoc), del más reciente al más antiguo. Misma interconexión que {@code /orders}.
     */
    @GET @Path("/consignment-executions")
    public Response consignmentExecutions(@Context HttpHeaders headers, @QueryParam("pointId") String pointId,
                                          @QueryParam("type") String type, @QueryParam("status") String status,
                                          @QueryParam("from") String from, @QueryParam("to") String to,
                                          @QueryParam("page") String page, @QueryParam("size") String size) {
        return guard.run(IF04, headers, pointId, null, r -> executions.executions(r, ClientParams.uuid("pointId", pointId),
            ClientParams.oneOf("type", type, ClientConsignmentExecutionQueries.TYPES),
            ClientParams.oneOf("status", status, ClientConsignmentExecutionQueries.STATUSES), ClientParams.requiredRange(from, to),
            ClientParams.paging(page, size)));
    }

    /**
     * IF04 Mapa de patrullas del Punto: última patrulla cerrada (recorrido GPS e Hitos) y mapa de calor de las marcaciones
     * de Hitos de los últimos {@code days} días (15 por defecto, de 1 a 31). Misma interconexión que {@code /orders}.
     */
    @GET @Path("/points/{pointId}/patrol-map")
    public Response patrolMap(@Context HttpHeaders headers, @PathParam("pointId") String pointId, @QueryParam("days") String days) {
        return guard.run(IF04, headers, pointId, null, r -> patrolMap.patrolMap(r, ClientParams.requiredUuid("pointId", pointId),
            ClientParams.intBetween("days", days, ClientPatrolMapQueries.DEFAULT_DAYS, 1, ClientPatrolMapQueries.MAX_DAYS)));
    }

    /** IF05 Registros de Bitácora. */
    @GET @Path("/logbook-records")
    public Response logbookRecords(@Context HttpHeaders headers, @QueryParam("pointId") String pointId,
                                   @QueryParam("objectType") String objectType, @QueryParam("status") String status,
                                   @QueryParam("from") String from, @QueryParam("to") String to,
                                   @QueryParam("page") String page, @QueryParam("size") String size) {
        return guard.run(IF05, headers, pointId, null, r -> logbook.records(r, ClientParams.uuid("pointId", pointId),
            ClientParams.oneOf("objectType", objectType, ClientLogbookQueries.OBJECT_TYPES),
            ClientParams.oneOf("status", status, ClientLogbookQueries.STATUSES), ClientParams.requiredRange(from, to),
            ClientParams.paging(page, size)));
    }

    /**
     * IF05: los registros del rango contados por Punto (misma interconexión y mismos registros que
     * {@code /logbook-records}). La foto del CCC solo cuenta quién sigue dentro y quién ingresó hoy.
     */
    @GET @Path("/logbook-records/summary")
    public Response logbookRecordsSummary(@Context HttpHeaders headers, @QueryParam("pointId") String pointId,
                                          @QueryParam("from") String from, @QueryParam("to") String to,
                                          @QueryParam("since") String since) {
        return guard.run(IF05, headers, pointId, null, r -> logbook.summary(r, ClientParams.uuid("pointId", pointId),
            ClientParams.requiredRange(from, to), ClientParams.instant("since", since)));
    }

    /** IF06 Componentes de seguridad electrónica (sin IP ni credenciales). */
    @GET @Path("/security-components")
    public Response securityComponents(@Context HttpHeaders headers, @QueryParam("pointId") String pointId,
                                       @QueryParam("family") String family, @QueryParam("page") String page,
                                       @QueryParam("size") String size) {
        return guard.run(IF06, headers, pointId, null, r -> devices.components(r, ClientParams.uuid("pointId", pointId),
            ClientParams.oneOf("family", family, ClientDeviceQueries.FAMILIES), ClientParams.paging(page, size)));
    }

    /** IF07 URL firmadas de video en vivo. */
    @GET @Path("/video/live-urls")
    public Response liveUrls(@Context HttpHeaders headers, @QueryParam("pointId") String pointId,
                             @QueryParam("componentId") String componentId, @QueryParam("page") String page,
                             @QueryParam("size") String size) {
        return guard.run(IF07, headers, pointId, componentId, r -> video.liveUrls(r, ClientParams.uuid("pointId", pointId),
            ClientParams.uuid("componentId", componentId), ClientParams.paging(page, size)));
    }

    /** IF08 URL firmada de una evidencia. */
    @GET @Path("/evidence/{evidenceId}/url")
    public Response evidenceUrl(@Context HttpHeaders headers, @PathParam("evidenceId") String evidenceId) {
        return guard.run(IF08, headers, null, evidenceId, r -> evidence.evidenceUrl(r, ClientParams.requiredUuid("evidenceId", evidenceId)));
    }

    /** IF09 Plano ATS vigente del punto con sus capas. */
    @GET @Path("/points/{pointId}/site-plan")
    public Response sitePlan(@Context HttpHeaders headers, @PathParam("pointId") String pointId) {
        return guard.run(IF09, headers, pointId, null, r -> points.sitePlan(r, ClientParams.requiredUuid("pointId", pointId)));
    }
}
