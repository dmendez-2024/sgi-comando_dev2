package com.cajamarca.sgi.comando.cmstc;

import com.cajamarca.sgi.comando.cmstc.CmStcTranslator.Source;
import com.cajamarca.sgi.comando.visint.VisintExceptionResource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import java.time.Instant;
import java.util.*;

/**
 * Novedades para el STC nuevo (CM_STC): incidentes, hallazgos y vulnerabilidades. Solo lee. Cada incidente emitido en Comando ya tiene
 * su informe (IncidentNotificationResource.ensureOperationalReport), así que leer solo los informes no duplica.
 */
@ApplicationScoped
public class CmStcReportReader {
    static final String PREFIX = "INFORME:";

    @Inject EntityManager em;

    /**
     * La subcategoría la escribe el teléfono y nadie la valida: solo se envía si está en el catálogo de SGI, que es el que conoce el STC.
     * El correo del usuario de un cliente (SGI_CCC) no se envía como agente.
     */
    private static final String SQL = """
        select r.id::text,r.report_type,r.category,case when sc.id is not null then r.subcategory end,ict.name,r.title,r.description,r.status,r.created_at,
               coalesce((select max(d.created_at) from operator_operational_report_decision d where d.report_id=r.id
                          and d.instance_country_id=r.instance_country_id and d.resulting_status=r.status),r.created_at),
               p.client_name,p.city,p.name,po.name,
               coalesce(nullif(btrim(e.full_name),''),nullif(btrim(r.reporter_name),''),case when r.username not like '%@%' then r.username end),
               nullif(i.nc,''),
               (select case when""" + " " + VisintExceptionResource.IS_RELIEF + """
                          then (select 'RELEVO:'||s.assignment_id from operator_relief_submission s where s.id=t.group_id and s.instance_country_id=t.instance_country_id)
                        when t.patrol_execution_id is not null then 'PATRULLA:'||t.patrol_execution_id
                        when v.standard_target_type='LOGBOOK_FIELD' then 'BITACORA:'||t.group_id
                        when t.target_type='CONSIGNMENT_EVIDENCE' then (select 'CONSIGNA:'||cc.id from consignment_compliance cc
                          join consignment_evidence ce on ce.consignment_id=cc.consignment_id and ce.instance_country_id=cc.instance_country_id
                         where cc.instance_country_id=t.instance_country_id and cc.assignment_id=t.group_id and ce.id=t.target_id
                         order by cc.confirmed_at desc limit 1) end
                  from visual_review v join task_execution t on t.id=v.task_execution_id and t.instance_country_id=v.instance_country_id
                 where v.instance_country_id=r.instance_country_id and v.id::text=i.review limit 1)
          from operator_operational_report r
          join point p on p.id=r.point_id and p.instance_country_id=r.instance_country_id
          left join post po on po.id=r.post_id and po.instance_country_id=r.instance_country_id
          left join employee_operational_snapshot e on e.employee_id=r.employee_id and e.instance_country_id=r.instance_country_id
          left join lateral (select n.incident_type_catalog_id,cast(n.payload_json as jsonb)->>'nonComplianceId' nc,cast(n.payload_json as jsonb)->>'visintReviewId' review
                               from incident_notification n where n.operational_report_id=r.id and n.instance_country_id=r.instance_country_id limit 1) i on true
          left join lateral (select s.id from incident_subcategory_catalog s join incident_category_catalog c on c.id=s.category_id and c.instance_country_id=s.instance_country_id
                              where s.instance_country_id=r.instance_country_id and c.name=r.category and s.name=r.subcategory limit 1) sc on true
          left join incident_type_catalog ict on ict.id=i.incident_type_catalog_id and ict.subcategory_id=sc.id
         where r.instance_country_id=:tenant""";

    public List<Source> since(UUID tenant, Instant from) {
        return read(em.createNativeQuery(SQL + " and r.created_at>=:from order by r.created_at").setParameter("tenant", tenant).setParameter("from", from));
    }

    /** Los casos indicados por el id con que se enviaron; se ignoran los de otras fuentes. */
    public List<Source> byExternalId(UUID tenant, Collection<String> externalIds) {
        List<UUID> ids = externalIds.stream().filter(x -> x.startsWith(PREFIX)).map(x -> UUID.fromString(x.substring(PREFIX.length()))).toList();
        return ids.isEmpty() ? List.of() : read(em.createNativeQuery(SQL + " and r.id in (:ids)").setParameter("tenant", tenant).setParameter("ids", ids));
    }

    @SuppressWarnings("unchecked")
    private static List<Source> read(Query query) {
        return ((List<Object[]>) query.getResultList()).stream().map(x -> {
            String origin = origin(str(x[15]), str(x[16])), point = str(x[12]), city = str(x[11]);
            // El contrato del STC no tiene campo para el Punto: va al final de la descripción.
            String description = str(x[6]) + "\nPunto: " + point + (city == null || city.isBlank() ? "" : " · " + city);
            return new Source(PREFIX + x[0], str(x[1]), str(x[2]), str(x[5]), description, str(x[10]), str(x[13]), str(x[14]), origin != null, origin,
                instant(x[8]), str(x[3]), str(x[4]), null, null, null, null, null, null, str(x[7]), instant(x[9]));
        }).toList();
    }

    /** Consigna de la que salió el incidente, con el mismo id con que se envía al STC; null si se registró aparte. */
    static String origin(String nonCompliance, String review) {
        if (nonCompliance == null || nonCompliance.isBlank()) return review;
        String[] p = nonCompliance.split(":");
        if (p.length < 2) return review;
        return switch (p[0]) {
            case "RELEVO" -> "RELEVO:" + p[1];
            case "CONSIGNA" -> "CONSIGNA:" + p[1];
            case "PATRULLA" -> "PATRULLA_OMITIDA:" + p[1];
            case "PATRULLA_INCOMPLETA" -> "PATRULLA:" + p[1];
            default -> review;
        };
    }

    private static String str(Object v) { return v == null ? null : v.toString(); }
    private static Instant instant(Object v) {
        return switch (v) {
            case null -> null;
            case Instant i -> i;
            case java.sql.Timestamp t -> t.toInstant();
            case java.time.OffsetDateTime o -> o.toInstant();
            default -> Instant.parse(v.toString());
        };
    }
}
