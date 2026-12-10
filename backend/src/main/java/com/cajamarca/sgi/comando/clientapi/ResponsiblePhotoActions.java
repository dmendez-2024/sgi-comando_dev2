package com.cajamarca.sgi.comando.clientapi;

import com.cajamarca.sgi.comando.assignments.EmployeeOperationalSnapshot;
import com.cajamarca.sgi.comando.interconnections.InterconnectionException;
import com.cajamarca.sgi.comando.rrhh.DhoEmployeePhotoAdapter;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.Response;
import java.util.UUID;
import java.util.stream.Stream;
import org.jboss.logging.Logger;

/**
 * Foto (DHO) de una persona del Punto, solo si el Punto está en el alcance del usuario del CCC: un responsable
 * (coordinador, supervisor o monitor), el monitorista asignado al usuario (IF19) o un Agente con turno en un puesto del
 * Punto entre 12 h antes y 12 h después de ahora (los que lista IF03 en "Agentes en el punto").
 */
@ApplicationScoped
class ResponsiblePhotoActions {
    private static final Logger LOG = Logger.getLogger(ResponsiblePhotoActions.class);

    @Inject ClientPointQueries points;
    @Inject DhoEmployeePhotoAdapter dho;
    @Inject ClientMonitorDispatcher monitors;
    @Inject jakarta.persistence.EntityManager em;

    Response photo(ClientRequest r, UUID point, UUID employee) {
        var p = points.points(r, null, point, new ClientParams.Paging(0, 1)).items().stream()
                .filter(it -> point.equals(it.id())).findFirst().orElseThrow(ClientApiException::notFound);
        var a = p.responsibles();
        boolean assignedMonitor = p.client() != null && employee.equals(monitors.current(r, p.client().id()));
        boolean responsible = a != null && Stream.of(a.coordinator(), a.supervisor(), a.monitor())
                .anyMatch(person -> person != null && employee.equals(person.employeeId()));
        if (!responsible && !assignedMonitor && !agentOfPoint(r, point, employee)) throw ClientApiException.notFound();

        EmployeeOperationalSnapshot snapshot = EmployeeOperationalSnapshot.find(
                "instanceCountryId=?1 and employeeId=?2", r.tenant(), employee).firstResult();
        if (snapshot == null || snapshot.personaId == null || snapshot.personaId <= 0) throw noPhoto();

        DhoEmployeePhotoAdapter.EmployeePhoto photo;
        try {
            photo = dho.fetch(snapshot.personaId);
        } catch (InterconnectionException e) {
            LOG.warnf("[SGI-CLT-API] foto de responsable no disponible employeeId=%s code=%s", employee, e.code());
            throw ClientApiException.unavailable("No fue posible obtener la fotografía desde DHO.", 60);
        }
        if (photo == null) throw noPhoto();
        return Response.ok(photo.bytes(), photo.contentType())
                .header("X-Correlation-Id", r.correlationId())
                .header("X-Contract-Version", "v1")
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=300")
                .header("X-Content-Type-Options", "nosniff")
                .build();
    }

    /** Agente con una asignación publicada en un puesto del Punto en un turno de las 12 h anteriores o siguientes. */
    private boolean agentOfPoint(ClientRequest r, UUID point, UUID employee) {
        return !em.createNativeQuery("""
            select 1 from operational_assignment a
            join shift_occurrence s on s.id=a.shift_occurrence_id and s.instance_country_id=a.instance_country_id
            join post po on po.id=s.post_id and po.instance_country_id=a.instance_country_id
            join assignment_plan pl on pl.id=a.assignment_plan_id and pl.instance_country_id=a.instance_country_id
            where a.instance_country_id=:t and po.point_id=:point and coalesce(a.actual_employee_id,a.employee_id)=:employee
              and a.status<>'REMOVED' and pl.status in ('PUBLISHED','CLOSED')
              and s.starts_at<:until and s.ends_at>:from
            """).setParameter("t", r.tenant()).setParameter("point", point).setParameter("employee", employee)
            .setParameter("from", r.now().minus(java.time.Duration.ofHours(12)))
            .setParameter("until", r.now().plus(java.time.Duration.ofHours(12))).setMaxResults(1).getResultList().isEmpty();
    }

    private static ClientApiException noPhoto() {
        return new ClientApiException(404, "PHOTO_NOT_FOUND", "La persona no tiene fotografía registrada.");
    }
}
