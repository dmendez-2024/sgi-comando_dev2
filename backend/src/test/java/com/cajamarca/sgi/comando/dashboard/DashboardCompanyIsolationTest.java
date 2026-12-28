package com.cajamarca.sgi.comando.dashboard;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.reporting.ReportingCoverageEvidenceService;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.time.Instant;
import static com.cajamarca.sgi.comando.operator.OperatorFixtures.as;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

/** A real company in the same region must remain inaccessible to company users. */
@QuarkusTest
class DashboardCompanyIsolationTest {
    @Inject EntityManager em;
    @Inject TenantContext tenant;
    @Inject ReportingCoverageEvidenceService coverageEvidence;
    final UUID peer = UUID.randomUUID(), point = UUID.randomUUID(), post = UUID.randomUUID(), incident = UUID.randomUUID();
    final UUID conversation = UUID.randomUUID();
    final UUID panic = UUID.randomUUID(), ownPanic = UUID.randomUUID();
    final UUID humanPlan = UUID.randomUUID();
    /** Inicio del historial de incidentes críticos antes de esta prueba; se restaura al terminar (la base de prueba es compartida). */
    Object historyFromBeforeTest;
    final List<UUID> humanShifts = new ArrayList<>();
    final List<UUID> criticalReports = new ArrayList<>(), criticalNotifications = new ArrayList<>(), criticalPanics = new ArrayList<>();
    final UUID own = UUID.randomUUID(), ownPoint = UUID.randomUUID(), ownPost = UUID.randomUUID();
    UUID coordinationPostId, supervisionRouteId, supervisionRoutePointId, supervisionAssignmentId, supervisionEvidenceId, supervisionEvaluationId;
    final UUID zone = UUID.randomUUID(), region = UUID.randomUUID(), client = UUID.randomUUID(), service = UUID.randomUUID();
    final String suffix = UUID.randomUUID().toString().substring(0,8);
    final String coordinator = "dash-coord-" + suffix, assistant = "dash-assist-" + suffix, president = "dash-admin-" + suffix;
    static final List<String> METRICS = List.of("suitability", "consignment-compliance", "operational-coverage",
        "supervision-route-compliance", "missed-reliefs", "confirmed-absences", "critical-incidents", "operational-risk-trend", "metrics", "personnel-rotation", "human-factor");

    @BeforeEach void fixture() {
        UUID country = tenant.instanceCountryId();
        // Las ventanas de estas pruebas son de 2001: el historial debe empezar antes, o el dashboard responde "no disponible".
        QuarkusTransaction.requiringNew().run(() -> {
            List<?> rows = em.createNativeQuery("select history_from from dashboard_critical_history_coverage where instance_country_id=:t")
                .setParameter("t", country).getResultList();
            historyFromBeforeTest = rows.isEmpty() ? null : rows.getFirst();
            insert("update dashboard_critical_history_coverage set history_from=?1 where instance_country_id=?2",
                java.sql.Timestamp.from(Instant.parse("2000-01-01T00:00:00Z")), country);
        });
        QuarkusTransaction.requiringNew().run(() -> {
            insert("insert into territory_zone(id,instance_country_id,code,name,status,created_at,updated_at) values(?1,?2,?3,?3,'ACTIVE',now(),now())", zone,country,"ISO-Z-"+suffix);
            insert("insert into territory_region(id,instance_country_id,zone_id,code,name,status,created_at,updated_at) values(?1,?2,?3,?4,?4,'ACTIVE',now(),now())", region,country,zone,"ISO-R-"+suffix);
            insert("insert into client(id,instance_country_id,code,name,commercial_status,source_system,created_at,updated_at) values(?1,?2,?3,?3,'ACTIVE','TEST',now(),now())", client,country,"ISO-C-"+suffix);
            insert("insert into service(id,instance_country_id,client_id,code,name,client_name,commercial_status,config_status,created_at,updated_at) values(?1,?2,?3,?4,?4,?4,'ACTIVE','TO_CONFIGURE',now(),now())", service,country,client,"ISO-S-"+suffix);
            for (UUID company : List.of(own, peer))
                insert("insert into company(id,instance_country_id,code,name,status,region_id,zone_id,created_at,updated_at) values(?1,?2,?3,?3,'ACTIVE',?4,?5,now(),now())", company,country,"ISO-"+company.toString().substring(0,8),region,zone);
            for (UUID pointId : List.of(ownPoint, point)) {
                insert("insert into point(id,instance_country_id,service_id,code,name,province,city,client_name,company_id,status,operational_assignment_status,created_at,updated_at) values(?1,?2,?3,?4,?4,'Guayas','Guayaquil','Test',?5,'ACTIVE','ASSIGNED',now(),now())", pointId,country,service,"ISO-"+pointId.toString().substring(0,8),pointId.equals(point)?peer:own);
                UUID postId=pointId.equals(point)?post:ownPost;
                insert("insert into post(id,instance_country_id,point_id,code,name,format,fhe,tier,config_status,created_at,updated_at) values(?1,?2,?3,?4,?4,'12H',1,'I','TO_CONFIGURE',now(),now())", postId,country,pointId,"ISO-"+postId.toString().substring(0,8));
                insert("insert into operator_panic_alarm(id,instance_country_id,assignment_id,employee_id,company_id,point_id,post_id,username,triggered_at,status,created_at,updated_at) values(?1,?2,?3,?4,?5,?6,?7,'test',now(),'NEW',now(),now())",pointId.equals(point)?panic:ownPanic,country,UUID.randomUUID(),UUID.randomUUID(),pointId.equals(point)?peer:own,pointId,postId);
            }
            String hash=io.quarkus.elytron.security.common.BcryptUtil.bcryptHash(com.cajamarca.sgi.comando.operator.OperatorFixtures.PASSWORD);
            for (String user : List.of(coordinator,assistant,president)) {
                String role=user.equals(president)?"PRESIDENTE":user.equals(coordinator)?"COORDINADOR_COMPANIA":"ASISTENTE_COORDINACION";
                insert("insert into app_user(id,username,password_hash,roles,display_name,instance_country_id,active) values(?1,?2,?3,?4,?2,?5,true)", UUID.randomUUID(),user,hash,role,country);
                if(!user.equals(president)) insert("insert into user_operational_scope(id,instance_country_id,username,scope_type,scope_id,created_at,updated_at) values(?1,?2,?3,'COMPANY',?4,now(),now())", UUID.randomUUID(),country,user,own);
            }
            em.createNativeQuery("""
                insert into incident_notification(id,instance_country_id,code,status,company_id,point_id,created_by,updated_by,payload_json,created_at,updated_at)
                values(:id,:t,:code,'DRAFT',:company,:point,'presidente','presidente','{"severity":"CRITICAL","title":"Foreign case"}',now(),now())
                """).setParameter("id", incident).setParameter("t", country).setParameter("code", "ISO-" + incident)
                .setParameter("company", peer).setParameter("point", point).executeUpdate();
            em.createNativeQuery("""
                insert into communication_conversation(id,instance_country_id,company_id,owner_username,employee_id,agent_name,created_at,updated_at)
                values(:id,:t,:company,:owner,:employee,'Foreign agent',now(),now())
                """).setParameter("id", conversation).setParameter("t", country).setParameter("company", peer)
                .setParameter("owner",coordinator).setParameter("employee", UUID.randomUUID()).executeUpdate();
        });
    }

    @AfterEach void cleanup() {
        QuarkusTransaction.requiringNew().run(() -> {
            // Notificaciones creadas por las pruebas sobre los puestos del caso (p. ej. el incidente abierto de TPR):
            // deben salir antes de borrar los puestos que referencian.
            insert("delete from incident_notification where post_id in (?1,?2)",post,ownPost);
            for(UUID id:criticalNotifications)insert("delete from incident_notification where id=?1",id);
            for(UUID id:criticalReports)insert("delete from operator_operational_report where id=?1",id);
            for(UUID id:criticalPanics)insert("delete from operator_panic_alarm where id=?1",id);
            insert("delete from reporting_coverage_event where company_id in (?1,?2)",own,peer);
            insert("delete from operator_panic_alarm where id in (?1,?2)",panic,ownPanic);
            insert("delete from relief_event where post_id=?1",ownPost);
            // Antes de las asignaciones: la evidencia de supervisión referencia una de ellas (clave foránea).
            if(supervisionEvaluationId!=null)insert("delete from supervisor_evaluation where id=?1",supervisionEvaluationId);
            if(supervisionEvidenceId!=null)insert("delete from evidence_object where id=?1",supervisionEvidenceId);
            insert("delete from operational_assignment where assignment_plan_id=?1",humanPlan);
            for(UUID shift:humanShifts)insert("delete from shift_occurrence where id=?1",shift);
            insert("delete from assignment_plan where id=?1",humanPlan);
            if(supervisionRoutePointId!=null)insert("delete from supervision_route_point where id=?1",supervisionRoutePointId);
            if(supervisionRouteId!=null)insert("delete from supervision_route where id=?1",supervisionRouteId);
            if(coordinationPostId!=null)insert("delete from coordination_post where id=?1",coordinationPostId);
            insert("delete from employee_unavailability_snapshot where source_ref=?1","HF-"+suffix);
            insert("delete from employee_operational_snapshot where company_id in (?1,?2)",own,peer);
            em.createNativeQuery("delete from communication_conversation where id=:id").setParameter("id", conversation).executeUpdate();
            em.createNativeQuery("delete from incident_notification where id=:id").setParameter("id", incident).executeUpdate();
            em.createNativeQuery("delete from post where id=:id").setParameter("id", post).executeUpdate();
            em.createNativeQuery("delete from point where id=:id").setParameter("id", point).executeUpdate();
            em.createNativeQuery("delete from company where id=:id").setParameter("id", peer).executeUpdate();
            insert("delete from post where id=?1",ownPost);
            insert("delete from point where id=?1",ownPoint);
            insert("delete from company where id=?1",own);
            insert("delete from service where id=?1",service);
            insert("delete from client where id=?1",client);
            insert("delete from territory_region where id=?1",region);
            insert("delete from territory_zone where id=?1",zone);
            for(String user:List.of(coordinator,assistant,president)) {
                insert("delete from user_operational_scope where username=?1",user);
                insert("delete from app_user where username=?1",user);
            }
        });
        if (historyFromBeforeTest != null) QuarkusTransaction.requiringNew().run(() ->
            insert("update dashboard_critical_history_coverage set history_from=?1 where instance_country_id=?2",
                historyFromBeforeTest, tenant.instanceCountryId()));
    }

    private void insert(String sql,Object... parameters) {
        var query=em.createNativeQuery(sql);
        for(int index=0;index<parameters.length;index++)query.setParameter(index+1,parameters[index]);
        query.executeUpdate();
    }

    @Test void humanFactorUsesCurrentDemandActualEntriesAndEligibleCompanyPersonnel() {
        // Contractual staffing is required even when no current shift or plan exists.
        as(coordinator).get("/api/dashboard/human-factor").then().statusCode(200)
            .body("requiredPersonnel",is(1.0f)).body("workingPersonnel",is(0)).body("assignedPersonnel",is(0)).body("balance",is(-1.0f));
        UUID worker=UUID.randomUUID(), planned=UUID.randomUUID(), blocked=UUID.randomUUID();
        QuarkusTransaction.requiringNew().run(()->{
            insert("update post set fhe=4 where id=?1",ownPost);
            insert("insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at) values(?1,?2,?3,date_trunc('week',now() at time zone 'America/Guayaquil')::date,'PUBLISHED',now(),now())",humanPlan,tenant.instanceCountryId(),own);
            for(UUID employee:List.of(worker,planned,UUID.randomUUID(),blocked))humanEmployee(employee,own,"AGENTE_SEGURIDAD","ACTIVE");
            humanEmployee(UUID.randomUUID(),own,"AGENTE_SEGURIDAD","INACTIVE");
            humanEmployee(UUID.randomUUID(),own,"COORDINADOR_COMPANIA","ACTIVE");
            humanEmployee(UUID.randomUUID(),peer,"AGENTE_SEGURIDAD","ACTIVE");
            insert("insert into employee_unavailability_snapshot(id,instance_country_id,employee_id,type,starts_at,ends_at,source_ref,source_status,updated_from_source_at,created_at,updated_at) values(?1,?2,?3,'VACATION',now()-interval '1 day',now()+interval '1 day',?4,'ACTIVE',now(),now(),now())",UUID.randomUUID(),tenant.instanceCountryId(),blocked,"HF-"+suffix);
            for(int index=0;index<3;index++) {
                UUID shift=UUID.randomUUID();humanShifts.add(shift);
                insert("insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,created_at,updated_at) values(?1,?2,?3,now()-interval '1 minute',now()+interval '1 hour',true,now(),now())",shift,tenant.instanceCountryId(),ownPost);
                if(index<3) {
                    UUID assignment=UUID.randomUUID();
                    insert("insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,status,created_at,updated_at) values(?1,?2,?3,?4,?5,'ASSIGNED',now(),now())",assignment,tenant.instanceCountryId(),humanPlan,shift,index<2?worker:planned);
                    if(index<2)insert("insert into relief_event(id,instance_country_id,post_id,shift_occurrence_id,incoming_employee_id,status,planned_at,executed_at,created_at,updated_at) values(?1,?2,?3,?4,?5,'PENDIENTE',now()-interval '1 minute',now()-interval '30 seconds',now(),now())",UUID.randomUUID(),tenant.instanceCountryId(),ownPost,shift,worker);
                }
            }
        });
        as(coordinator).get("/api/dashboard/human-factor").then().statusCode(200)
            .body("requiredPersonnel",is(4.0f)).body("workingPersonnel",is(1)).body("assignedPersonnel",is(3)).body("balance",is(-1.0f));
        // Filtro de cliente: FHE se compara a nivel de compañía, no de cliente; el indicador es N/A.
        as(assistant).queryParam("clientId",client).get("/api/dashboard/human-factor").then().statusCode(200)
            .body("available",is(false));
        as(coordinator).queryParam("clientId",UUID.randomUUID()).get("/api/dashboard/human-factor").then().statusCode(200)
            .body("available",is(false));
        QuarkusTransaction.requiringNew().run(()->insert("update employee_unavailability_snapshot set ends_at=now()-interval '1 second' where employee_id=?1",blocked));
        as(coordinator).get("/api/dashboard/human-factor").then().statusCode(200).body("assignedPersonnel",is(4)).body("balance",is(0.0f));
        QuarkusTransaction.requiringNew().run(()->humanEmployee(UUID.randomUUID(),own,"AGENTE_SEGURIDAD","ACTIVE"));
        as(coordinator).get("/api/dashboard/human-factor").then().statusCode(200).body("assignedPersonnel",is(5)).body("balance",is(1.0f));
        QuarkusTransaction.requiringNew().run(()->insert("update post set fhe=4.5 where id=?1",ownPost));
        as(coordinator).get("/api/dashboard/human-factor").then().statusCode(200)
            .body("requiredPersonnel",is(4.5f)).body("assignedPersonnel",is(5)).body("balance",is(0.5f));
        // Tabla por persona: mismo conjunto que la tarjeta. Un trabajando, cuatro asignados (propia compañía, sin el de la compañía par).
        as(coordinator).get("/api/dashboard/human-factor/personnel").then().statusCode(200)
            .body("available",is(true)).body("items.size()",is(5))
            .body("items.findAll{it.status=='WORKING'}.size()",is(1)).body("items.findAll{it.status=='ASSIGNED'}.size()",is(4));
        as(assistant).queryParam("clientId",client).get("/api/dashboard/human-factor/personnel").then().statusCode(200)
            .body("available",is(false)).body("items.size()",is(0));
        // Tabla: mismo personal que la lista, con nombre y estado de cada persona.
        as(coordinator).get("/api/dashboard/human-factor/table").then().statusCode(200)
            .body("available",is(true)).body("items.size()",is(5))
            .body("items.findAll{it.status=='WORKING'}.size()",is(1)).body("items.findAll{it.status=='ASSIGNED'}.size()",is(4))
            .body("items.every{it.name=='Human factor test'}",is(true));
        as(assistant).queryParam("clientId",client).get("/api/dashboard/human-factor/table").then().statusCode(200)
            .body("available",is(false)).body("items.size()",is(0));
    }

    private void humanEmployee(UUID employee,UUID company,String role,String status) {
        insert("insert into employee_operational_snapshot(id,instance_country_id,employee_id,company_id,full_name,role_code,employment_status,updated_from_source_at,created_at,updated_at) values(?1,?2,?3,?4,'Human factor test',?5,?6,now(),now(),now())",UUID.randomUUID(),tenant.instanceCountryId(),employee,company,role,status);
    }

    @Test void suitabilityReportsCompliantPointsAndKeepsPerformanceSeparateFromCompatibility() {
        QuarkusTransaction.requiringNew().run(()->{
            insert("update point set company_id=?1 where id=?2",own,point);
            insert("update post set tier='IV' where id=?1",post);
            configureOperationalStatus();
            insert("insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at) values(?1,?2,?3,'2001-01-01','DRAFT',now(),now())",humanPlan,tenant.instanceCountryId(),own);
            scoredAssignment(ownPost,6.5,100);
            scoredAssignment(post,9.5,100);
        });
        // Los puestos sin relevo siguen en el denominador y no son incumplimiento.
        suitabilityRequest().then().statusCode(200)
            .body("pointsBelowIdMinimum",is(0)).body("pointsMeetingIdMinimum",is(2)).body("idEvaluatedPoints",is(2)).body("idCoveragePct",is(100f));
        // Un agente que efectivamente cubrió con ID 6,4 (bajo el mínimo de TIER I) hace que ese puesto sea insuficiente.
        QuarkusTransaction.requiringNew().run(()->insert("insert into relief_event(id,instance_country_id,post_id,incoming_employee_id,incoming_id_score,status,planned_at,executed_at,created_at,updated_at) values(?1,?2,?3,?4,6.4,'PENDIENTE','2001-01-02 05:00:00+00','2001-01-02 05:05:00+00',now(),now())",UUID.randomUUID(),tenant.instanceCountryId(),ownPost,UUID.randomUUID()));
        suitabilityRequest().then().statusCode(200)
            .body("pointsBelowIdMinimum",is(1)).body("idEvaluatedPoints",is(2)).body("idCoveragePct",is(50f));
        // Un relevo sin ID evaluable no es incumplimiento.
        QuarkusTransaction.requiringNew().run(()->insert("update relief_event set incoming_id_score=null where post_id=?1",ownPost));
        suitabilityRequest().then().statusCode(200).body("pointsBelowIdMinimum",is(0)).body("idCoveragePct",is(100f));
    }

    /** IC del relevo (Word, pregunta 03: habilidades vigentes al momento del relevo): el índice guardado al ejecutar el
     * relevo, con las habilidades del agente que entró, reemplaza al de la asignación. Sin valor guardado (relevos
     * anteriores) cuenta como 0, es decir, insuficiente. */
    @Test void suitabilityUsesIncomingCompatibilityAtReliefTimeAndTreatsMissingValueAsZero() {
        UUID incoming = UUID.randomUUID();
        UUID shift = UUID.randomUUID(); humanShifts.add(shift);
        QuarkusTransaction.requiringNew().run(()->{
            insert("update point set company_id=?1 where id=?2",own,ownPoint);
            configureOperationalStatus();
            insert("insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at) values(?1,?2,?3,'2001-01-01','PUBLISHED',now(),now())",humanPlan,tenant.instanceCountryId(),own);
            insert("insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,created_at,updated_at) values(?1,?2,?3,'2001-01-02 05:00:00+00','2001-01-02 17:00:00+00',true,now(),now())",shift,tenant.instanceCountryId(),ownPost);
            insert("insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,id_score,compatibility_index,status,created_at,updated_at) values(?1,?2,?3,?4,?5,9.5,100,'ASSIGNED',now(),now())",UUID.randomUUID(),tenant.instanceCountryId(),humanPlan,shift,incoming);
            insert("insert into relief_event(id,instance_country_id,post_id,shift_occurrence_id,incoming_employee_id,incoming_id_score,incoming_compatibility_index,status,planned_at,executed_at,created_at,updated_at) values(?1,?2,?3,?4,?5,9.5,80,'PENDIENTE','2001-01-02 05:00:00+00','2001-01-02 05:05:00+00',now(),now())",UUID.randomUUID(),tenant.instanceCountryId(),ownPost,shift,incoming);
        });
        suitabilityRequest().then().statusCode(200)
            .body("icEvaluatedPoints",is(1)).body("pointsWithFullCompatibility",is(0)).body("icCoveragePct",is(0f));
        // Sin IC guardado en el relevo no se usa el de la asignación: cuenta como 0 (insuficiente).
        QuarkusTransaction.requiringNew().run(()->insert("update relief_event set incoming_compatibility_index=null where shift_occurrence_id=?1",shift));
        suitabilityRequest().then().statusCode(200)
            .body("icEvaluatedPoints",is(1)).body("pointsWithFullCompatibility",is(0)).body("icCoveragePct",is(0f));
    }

    private io.restassured.response.Response suitabilityRequest() {
        return as(coordinator).queryParam("weekStart","2001-01-01").queryParam("companyId",own)
            .queryParam("clientId",client).get("/api/dashboard/suitability");
    }

    /** Puestos sin cobertura y su población exigen servicio y puesto activos y configurados (y punto sin asignación pendiente). */
    private void configureOperationalStatus() {
        insert("update service set commercial_status='ACTIVE',config_status='CONFIGURED' where id=?1",service);
        insert("update post set commercial_status='ACTIVE',config_status='CONFIGURED' where id in (?1,?2)",ownPost,post);
    }

    private void scoredAssignment(UUID targetPost,double id,double ic) {
        UUID shift=UUID.randomUUID();humanShifts.add(shift);
        insert("insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,created_at,updated_at) values(?1,?2,?3,'2001-01-02 05:00:00+00','2001-01-02 06:00:00+00',true,now(),now())",shift,tenant.instanceCountryId(),targetPost);
        insert("insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,id_score,compatibility_index,status,created_at,updated_at) values(?1,?2,?3,?4,?5,?6,'ASSIGNED',now(),now())",UUID.randomUUID(),tenant.instanceCountryId(),humanPlan,shift,id,ic);
    }

    @Test void absencesRequireExplicitConfirmationAndAreNotInferredFromReliefs() {
        Instant start=Instant.parse("2001-01-02T05:00:00Z"), end=start.plusSeconds(12*3600);
        final UUID[] missing=new UUID[2], late=new UUID[2];
        QuarkusTransaction.requiringNew().run(()->{
            insert("insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at) values(?1,?2,?3,'2001-01-01','PUBLISHED',now(),now())",humanPlan,tenant.instanceCountryId(),own);
            UUID[] first=absenceAssignment(ownPost,start,end);missing[0]=first[0];missing[1]=first[1];
            UUID[] second=absenceAssignment(ownPost,start,end);late[0]=second[0];late[1]=second[1];
            insert("insert into relief_event(id,instance_country_id,post_id,shift_occurrence_id,incoming_employee_id,status,planned_at,executed_at,created_at,updated_at) values(?1,?2,?3,?4,?5,'PENDIENTE',?6,?7,now(),now())",UUID.randomUUID(),tenant.instanceCountryId(),ownPost,late[0],UUID.randomUUID(),start,start.plusSeconds(3*3600));
            // A draft or a programmed coverage gap is not a confirmed absence.
            insert("update incident_notification set company_id=?1,point_id=?2,payload_json=?3 where id=?4",own,ownPoint,"{\"incidentType\":\"Inasistencia efectiva\",\"absenceMode\":\"EFFECTIVE\"}",incident);
            coverageEvidence.record(new ReportingCoverageEvidenceService.Evidence(missing[0],missing[1],null,start,null,null,false,"PROGRAMMED","scheduled-"+suffix,null));
        });
        as(coordinator).queryParam("weekStart","2001-01-01").get("/api/dashboard/missed-reliefs").then().statusCode(200).body("missedShifts",is(1));
        // Relevo ejecutado a T+3 h: fuera de la regla de tardío (T-10 a T+120). Cuenta como no realizado (missedShifts), no como tardío.
        as(coordinator).queryParam("weekStart","2001-01-01").get("/api/dashboard/metrics").then().statusCode(200).body("lateReliefs",is(0));
        absenceRequest("2001-01-01").then().statusCode(200).body("confirmedAbsences",is(0));
        QuarkusTransaction.requiringNew().run(()->{
            // Regla vigente (14/12/2026): la inasistencia se confirma con un incidente FINALIZADO de Consola sobre el turno,
            // con el agente ausente en collaboratorIds. La evidencia de cobertura sola ya no la confirma.
            insert("update incident_notification set status='FINALIZED',post_id=?1,payload_json=?2 where id=?3",ownPost,confirmedAbsencePayload(missing[0],missing[1]),incident);
            coverageEvidence.record(new ReportingCoverageEvidenceService.Evidence(missing[0],missing[1],start.plusSeconds(600),start,null,null,false,"INCIDENT_NOTIFICATION",incident.toString(),null));
            coverageEvidence.record(new ReportingCoverageEvidenceService.Evidence(missing[0],missing[1],start.plusSeconds(600),start,null,null,false,"APPROVED_SOURCE","duplicate-"+suffix,null));
            // Un segundo incidente sobre el mismo turno y agente no duplica la inasistencia.
            confirmedAbsenceNotification(own,ownPoint,ownPost,missing[0],missing[1]);
            UUID[] foreign=absenceAssignment(post,start,end);
            coverageEvidence.record(new ReportingCoverageEvidenceService.Evidence(foreign[0],foreign[1],start.plusSeconds(600),start,null,null,false,"APPROVED_SOURCE","foreign-"+suffix,null));
            confirmedAbsenceNotification(peer,point,post,foreign[0],foreign[1]);
        });
        absenceRequest("2001-01-01").then().statusCode(200).body("confirmedAbsences",is(1));
        as(president).queryParam("weekStart","2001-01-01").queryParam("companyId",peer).get("/api/dashboard/confirmed-absences").then().statusCode(200).body("confirmedAbsences",is(1));
        as(coordinator).queryParam("weekStart","2001-01-01").queryParam("clientId",UUID.randomUUID()).get("/api/dashboard/confirmed-absences").then().statusCode(200).body("confirmedAbsences",is(0));
        absenceRequest("2001-01-08").then().statusCode(200).body("confirmedAbsences",is(0));
        QuarkusTransaction.requiringNew().run(()->{
            UUID replacement=UUID.randomUUID();
            insert("insert into relief_event(id,instance_country_id,post_id,shift_occurrence_id,incoming_employee_id,status,planned_at,executed_at,created_at,updated_at) values(?1,?2,?3,?4,?5,'PENDIENTE',?6,?7,now(),now())",replacement,tenant.instanceCountryId(),ownPost,missing[0],UUID.randomUUID(),start,start.plusSeconds(4*3600));
            coverageEvidence.closeByRelief(missing[0],replacement,start.plusSeconds(4*3600));
            Instant now=Instant.now();
            UUID[] ongoing=absenceAssignment(ownPost,now.minusSeconds(1800),now.plusSeconds(7200));
            coverageEvidence.record(new ReportingCoverageEvidenceService.Evidence(ongoing[0],ongoing[1],now.minusSeconds(600),now.minusSeconds(1800),null,null,false,"INCIDENT_NOTIFICATION","ongoing-"+suffix,null));
            confirmedAbsenceNotification(own,ownPoint,ownPost,ongoing[0],ongoing[1]);
        });
        absenceRequest("2001-01-01").then().statusCode(200).body("confirmedAbsences",is(1));
        absenceRequest(null).then().statusCode(200).body("confirmedAbsences",is(1));
    }

    /** Contenido del incidente de Consola que confirma una inasistencia efectiva: turno objetivo y agente ausente (el asignado). */
    private String confirmedAbsencePayload(UUID shift,UUID assignment) {
        Object employee=em.createNativeQuery("select employee_id from operational_assignment where id=?1").setParameter(1,assignment).getSingleResult();
        return "{\"incidentType\":\"Inasistencia efectiva\",\"absenceMode\":\"EFFECTIVE\",\"targetShiftId\":\""+shift+"\",\"collaboratorIds\":[\""+employee+"\"]}";
    }

    /** Incidente FINALIZADO de inasistencia efectiva. La limpieza lo borra por puesto (post u ownPost). */
    private UUID confirmedAbsenceNotification(UUID company,UUID targetPoint,UUID targetPost,UUID shift,UUID assignment) {
        UUID id=UUID.randomUUID();
        insert("insert into incident_notification(id,instance_country_id,code,status,company_id,point_id,post_id,created_by,updated_by,payload_json,created_at,updated_at) values(?1,?2,?3,'FINALIZED',?4,?5,?6,'test','test',?7,now(),now())",
            id,tenant.instanceCountryId(),"ABS-"+id.toString().substring(0,8),company,targetPoint,targetPost,confirmedAbsencePayload(shift,assignment));
        return id;
    }

    private io.restassured.response.Response absenceRequest(String week) {
        var request=as(coordinator).queryParam("companyId",own).queryParam("clientId",client);
        if(week!=null)request.queryParam("weekStart",week);
        return request.get("/api/dashboard/confirmed-absences");
    }

    /** TPR de faltos: se mide desde T-10 hasta la hora de ejecución del relevo del reemplazo. Un relevo a T-5 (a tiempo,
     * antes del inicio) resuelve el falto con 5 minutos y no queda abierto. */
    @Test void absenceTprMeasuresFromTMinus10ToAnEarlyReplacementRelief() {
        Instant start = Instant.parse("2001-01-02T05:00:00Z");
        UUID[] assignment = new UUID[2];
        UUID relief = UUID.randomUUID();
        QuarkusTransaction.requiringNew().run(()->{
            insert("insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at) values(?1,?2,?3,'2001-01-01','PUBLISHED',now(),now())",humanPlan,tenant.instanceCountryId(),own);
            UUID[] shift = absenceAssignment(ownPost,start,start.plusSeconds(12*3600));
            assignment[0] = shift[0]; assignment[1] = shift[1];
            insert("update incident_notification set company_id=?1,point_id=?2,post_id=?3,status='FINALIZED',payload_json=?4 where id=?5",own,ownPoint,ownPost,
                "{\"incidentType\":\"Inasistencia efectiva\",\"absenceMode\":\"EFFECTIVE\",\"targetShiftId\":\""+shift[0]+"\"}",incident);
            coverageEvidence.record(new ReportingCoverageEvidenceService.Evidence(shift[0],shift[1],start,start,null,null,false,"INCIDENT_NOTIFICATION",incident.toString(),null));
            insert("insert into relief_event(id,instance_country_id,post_id,shift_occurrence_id,incoming_employee_id,status,planned_at,executed_at,created_at,updated_at) values(?1,?2,?3,?4,?5,'PENDIENTE',?6,?7,now(),now())",relief,tenant.instanceCountryId(),ownPost,shift[0],UUID.randomUUID(),start,start.minusSeconds(5*60));
        });
        QuarkusTransaction.requiringNew().run(()->coverageEvidence.closeByRelief(assignment[0],relief,start.minusSeconds(5*60)));
        absenceRequest("2001-01-01").then().statusCode(200)
            .body("tprMinutes",is(5.0f)).body("resolvedCases",is(1)).body("openCases",is(0));
    }

    /** TPR de faltos incluyendo abiertos: un falto sin relevo cuenta desde T-10 hasta el fin de la ventana (lunes 22/01 00:00 Guayaquil). */
    @Test void absenceTprIncludesOpenCasesUpToTheEndOfTheWindow() {
        Instant start = Instant.parse("2001-01-16T05:00:00Z");
        UUID openIncident = UUID.randomUUID();
        QuarkusTransaction.requiringNew().run(()->{
            insert("insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at) values(?1,?2,?3,'2001-01-15','PUBLISHED',now(),now())",humanPlan,tenant.instanceCountryId(),own);
            UUID[] shift = absenceAssignment(ownPost,start,start.plusSeconds(12*3600));
            insert("insert into incident_notification(id,instance_country_id,code,status,company_id,point_id,post_id,created_by,updated_by,payload_json,created_at,updated_at) values(?1,?2,?3,'FINALIZED',?4,?5,?6,'test','test',?7,now(),now())",
                openIncident,tenant.instanceCountryId(),"OPEN-"+openIncident.toString().substring(0,8),own,ownPoint,ownPost,
                "{\"incidentType\":\"Inasistencia efectiva\",\"absenceMode\":\"EFFECTIVE\",\"targetShiftId\":\""+shift[0]+"\"}");
            coverageEvidence.record(new ReportingCoverageEvidenceService.Evidence(shift[0],shift[1],start,start,null,null,false,"INCIDENT_NOTIFICATION",openIncident.toString(),null));
        });
        // T = 16/01 05:00Z, T-10 = 04:50Z; fin de la ventana = 22/01 05:00Z (00:00 de Guayaquil). Diferencia: 8.650 min.
        absenceRequest("2001-01-15").then().statusCode(200)
            .body("tprMinutes",is(8650.0f)).body("resolvedCases",is(0)).body("openCases",is(1));
    }

    private UUID[] absenceAssignment(UUID targetPost,Instant start,Instant end) {
        UUID shift=UUID.randomUUID(), assignment=UUID.randomUUID();humanShifts.add(shift);
        insert("insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,created_at,updated_at) values(?1,?2,?3,?4,?5,true,now(),now())",shift,tenant.instanceCountryId(),targetPost,start,end);
        insert("insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,status,created_at,updated_at) values(?1,?2,?3,?4,?5,'ASSIGNED',now(),now())",assignment,tenant.instanceCountryId(),humanPlan,shift,UUID.randomUUID());
        return new UUID[]{shift,assignment};
    }

    /** Regla documentada (DASHBOARD_INDICADORES, «Incidentes críticos abiertos»): reportados = saldo abierto al inicio del
     * período + casos nuevos del período; abiertos = los de ese conjunto que siguen abiertos al corte. Cuentan pánicos y
     * reportes INCIDENT con severidad CRITICAL o HIGH. Un borrador no cuenta (V262, decisión del usuario 26/12/2026). */
    @Test void criticalCasesIncludeActivePanicsAndDeduplicateLinkedReportsWithoutRevivingClosedCases() {
        UUID[] linked=new UUID[1], acknowledged=new UUID[1];
        QuarkusTransaction.requiringNew().run(()->{
            linked[0]=criticalReport(ownPoint,ownPost,"INCIDENT","CRITICAL","PENDING");
            criticalNotification(linked[0],"FINALIZED","CRITICAL");
            criticalReport(ownPoint,ownPost,"INCIDENT","CRITICAL","APPROVED");
            UUID closed=criticalReport(ownPoint,ownPost,"INCIDENT","CRITICAL","FINALIZED");
            criticalNotification(closed,"FINALIZED","CRITICAL");
            UUID discarded=criticalReport(ownPoint,ownPost,"INCIDENT","CRITICAL","DISCARDED");
            criticalNotification(discarded,"FINALIZED","CRITICAL");
            UUID downgraded=criticalReport(ownPoint,ownPost,"INCIDENT","HIGH","PENDING");
            criticalNotification(downgraded,"FINALIZED","CRITICAL");
            criticalReport(ownPoint,ownPost,"FINDING","CRITICAL","PENDING");
            criticalNotification(null,"FINALIZED","CRITICAL");
            criticalNotification(null,"DRAFT","CRITICAL");
            criticalNotification(null,"FINALIZED","HIGH");
            // Compañía par: reporte crítico de hoy, para que entre en su período actual.
            criticalReport(point,post,"INCIDENT","CRITICAL","PENDING",Instant.now());
            acknowledged[0]=criticalPanic("ACKNOWLEDGED",false,false);
            criticalPanic("RESOLVED",true,false);
            criticalPanic("NEW",true,false);
            criticalPanic("NEW",false,true);
        });
        // Semana 2001 (cuando ocurrieron los casos). Reportados = 10: 5 reportes INCIDENT (CRITICAL o HIGH, abiertos o cerrados)
        // + 2 notificaciones sin reporte vinculado (FINALIZED CRITICAL y FINALIZED HIGH) + 3 pánicos. No cuentan el borrador,
        // el hallazgo, las notificaciones vinculadas a un reporte, el pánico futuro ni el pánico propio de hoy (otro período).
        // Abiertos: 5 incidentes (PENDING, APPROVED, HIGH y las 2 notificaciones) y 1 pánico (ACKNOWLEDGED).
        for(String user:List.of(coordinator,assistant))
            as(user).queryParam("weekStart","2001-01-01").queryParam("clientId",client).get("/api/dashboard/critical-incidents")
                .then().statusCode(200).body("activePanicAlarms",is(1)).body("unresolvedCriticalIncidents",is(5)).body("reportedCriticalIncidents",is(10));
        // Compañía par, período actual: su pánico y su reporte crítico de hoy. Su notificación en borrador no cuenta.
        as(president).queryParam("companyId",peer).get("/api/dashboard/critical-incidents").then().statusCode(200)
            .body("activePanicAlarms",is(1)).body("unresolvedCriticalIncidents",is(1)).body("reportedCriticalIncidents",is(2));
        as(coordinator).queryParam("clientId",UUID.randomUUID()).get("/api/dashboard/critical-incidents").then().statusCode(200).body("reportedCriticalIncidents",is(0));
        QuarkusTransaction.requiringNew().run(()->{
            insert("update operator_operational_report set status='FINALIZED',routing_status='FINALIZED' where id=?1",linked[0]);
            insert("update operator_panic_alarm set status='RESOLVED',resolved_at=now() where id=?1",acknowledged[0]);
        });
        // Cerrar un caso lo saca de abiertos, no de reportados: siguen 10 reportados, con 4 incidentes abiertos y ningún pánico.
        as(coordinator).queryParam("weekStart","2001-01-01").get("/api/dashboard/critical-incidents").then().statusCode(200)
            .body("activePanicAlarms",is(0)).body("unresolvedCriticalIncidents",is(4)).body("reportedCriticalIncidents",is(10));
        // Falta de un supervisor o de un monitor (V263): se reporta, pero finalizada no queda abierta porque no crea novedad.
        QuarkusTransaction.requiringNew().run(()->{
            criticalNotification(null,"FINALIZED","CRITICAL");
            insert("update incident_notification set point_id=null,payload_json=?2 where id=?1",criticalNotifications.getLast(),
                "{\"severity\":\"CRITICAL\",\"coordinationPostId\":\""+UUID.randomUUID()+"\"}");
        });
        as(coordinator).queryParam("weekStart","2001-01-01").get("/api/dashboard/critical-incidents").then().statusCode(200)
            .body("activePanicAlarms",is(0)).body("unresolvedCriticalIncidents",is(4)).body("reportedCriticalIncidents",is(11));
    }

    private UUID criticalReport(UUID targetPoint,UUID targetPost,String type,String severity,String status) {
        UUID id=UUID.randomUUID();criticalReports.add(id);
        insert("insert into operator_operational_report(id,instance_country_id,employee_id,username,point_id,post_id,report_type,category,title,description,severity,status,occurred_at,source,created_at,updated_at) values(?1,?2,?3,'test',?4,?5,?6,'Test','Critical test','Test',?7,?8,'2001-01-02 05:00:00+00','SGI_COMANDO',now(),now())",id,tenant.instanceCountryId(),UUID.randomUUID(),targetPoint,targetPost,type,severity,status);
        return id;
    }

    private UUID criticalReport(UUID targetPoint,UUID targetPost,String type,String severity,String status,Instant occurredAt) {
        UUID id=UUID.randomUUID();criticalReports.add(id);
        insert("insert into operator_operational_report(id,instance_country_id,employee_id,username,point_id,post_id,report_type,category,title,description,severity,status,occurred_at,source,created_at,updated_at) values(?1,?2,?3,'test',?4,?5,?6,'Test','Critical test','Test',?7,?8,?9,'SGI_COMANDO',now(),now())",id,tenant.instanceCountryId(),UUID.randomUUID(),targetPoint,targetPost,type,severity,status,occurredAt);
        return id;
    }

    private void criticalNotification(UUID report,String status,String severity) {
        UUID id=UUID.randomUUID();criticalNotifications.add(id);
        insert("insert into incident_notification(id,instance_country_id,code,status,company_id,point_id,operational_report_id,created_by,updated_by,payload_json,created_at,updated_at) values(?1,?2,?3,?4,?5,?6,?7,'test','test',?8,'2001-01-02 05:00:00+00',now())",id,tenant.instanceCountryId(),"CRT-"+id,status,own,ownPoint,report,"{\"severity\":\""+severity+"\"}");
    }

    private UUID criticalPanic(String status,boolean resolved,boolean future) {
        UUID id=UUID.randomUUID();criticalPanics.add(id);
        insert("insert into operator_panic_alarm(id,instance_country_id,assignment_id,employee_id,company_id,point_id,post_id,username,triggered_at,status,resolved_at,created_at,updated_at) values(?1,?2,?3,?4,?5,?6,?7,'test',?8,?9,?10,now(),now())",id,tenant.instanceCountryId(),UUID.randomUUID(),UUID.randomUUID(),own,ownPoint,ownPost,future?Instant.now().plusSeconds(86400):Instant.parse("2001-01-02T05:00:00Z"),status,resolved?Instant.now():null);
        return id;
    }

    @Test void shiftSelectionFiltersCoverageScoresReliefsAndKeepsCompanyScope() {
        Instant day=Instant.parse("2001-01-02T12:00:00Z"), night=Instant.parse("2001-01-03T00:00:00Z");
        QuarkusTransaction.requiringNew().run(()->{
            configureOperationalStatus();
            insert("insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at) values(?1,?2,?3,'2001-01-01','DRAFT',now(),now())",humanPlan,tenant.instanceCountryId(),own);
            UUID[] daytime=absenceAssignment(ownPost,day,day.plusSeconds(3600));
            UUID[] nighttime=absenceAssignment(ownPost,night,night.plusSeconds(3600));
            insert("update operational_assignment set id_score=6.5,compatibility_index=100 where id=?1",daytime[1]);
            insert("update operational_assignment set id_score=5,compatibility_index=50 where id=?1",nighttime[1]);
            insert("insert into relief_event(id,instance_country_id,post_id,incoming_employee_id,incoming_id_score,status,planned_at,executed_at,created_at,updated_at) values(?1,?2,?3,?4,5,'PENDIENTE',?5,?6,now(),now())",UUID.randomUUID(),tenant.instanceCountryId(),ownPost,UUID.randomUUID(),night,night.plusSeconds(10801));
        });
        for(String start:List.of(day.toString(),night.toString())) {
            boolean daytime=start.equals(day.toString());
            as(coordinator).queryParam("weekStart","2001-01-01").queryParam("view","shift").queryParam("shiftStart",start)
                .get("/api/dashboard/operational-coverage").then().statusCode(200).body("evaluatedShifts",is(1))
                .body("previousEvaluatedPoints",is(daytime?0:1));
            as(coordinator).queryParam("weekStart","2001-01-01").queryParam("view","shift").queryParam("shiftStart",start)
                .get("/api/dashboard/suitability").then().statusCode(200).body("idEvaluatedPoints",is(1))
                .body("idCoveragePct",is(daytime?100f:0f));
            as(coordinator).queryParam("weekStart","2001-01-01").queryParam("view","shift").queryParam("shiftStart",start)
                .get("/api/dashboard/metrics").then().statusCode(200).body("lateReliefs",is(0)); // Ningún relevo está dentro de T-10 a T+120.
            for(String endpoint:List.of("consignment-compliance","supervision-route-compliance","confirmed-absences","personnel-rotation"))
                as(coordinator).queryParam("weekStart","2001-01-01").queryParam("view","shift").queryParam("shiftStart",start)
                    .get("/api/dashboard/"+endpoint).then().statusCode(200);
        }
        as(coordinator).queryParam("weekStart","2001-01-01").queryParam("view","week")
            .get("/api/dashboard/operational-coverage").then().statusCode(200).body("evaluatedShifts",is(2));
        as(coordinator).queryParam("view","shift").queryParam("shiftStart",day.toString()).queryParam("companyId",peer)
            .get("/api/dashboard/operational-coverage").then().statusCode(403);
        as(coordinator).queryParam("view","shift").get("/api/dashboard/metrics").then().statusCode(400);
        as(coordinator).queryParam("view","shift").queryParam("shiftStart","2001-01-02T05:00:00Z")
            .get("/api/dashboard/operational-coverage").then().statusCode(400);
    }

    /** QA01 (KPI01), criterio de la Consola (decisión del usuario, 23/12/2026): una ejecución en T+120+1s, antes
     * del corte, cubre el turno y lo saca del conteo de sin cobertura. */
    @Test void operationalCoverageCountsALateReliefAfterTPlus120AsCovered() {
        Instant now = Instant.now();
        Instant shiftStart = now.minusSeconds(3*3600);
        UUID shiftOnTime=UUID.randomUUID(), shiftLate=UUID.randomUUID();
        humanShifts.add(shiftOnTime); humanShifts.add(shiftLate);
        QuarkusTransaction.requiringNew().run(()->{
            configureOperationalStatus();
            insert("insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,created_at,updated_at) values(?1,?2,?3,?4,?5,true,now(),now())",shiftOnTime,tenant.instanceCountryId(),ownPost,shiftStart,shiftStart.plusSeconds(3600));
            insert("insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,created_at,updated_at) values(?1,?2,?3,?4,?5,true,now(),now())",shiftLate,tenant.instanceCountryId(),ownPost,shiftStart,shiftStart.plusSeconds(3600));
            insert("insert into relief_event(id,instance_country_id,post_id,shift_occurrence_id,status,planned_at,executed_at,created_at,updated_at) values(?1,?2,?3,?4,'PENDIENTE',?5,?6,now(),now())",UUID.randomUUID(),tenant.instanceCountryId(),ownPost,shiftOnTime,shiftStart,shiftStart.plusSeconds(120*60));
            insert("insert into relief_event(id,instance_country_id,post_id,shift_occurrence_id,status,planned_at,executed_at,created_at,updated_at) values(?1,?2,?3,?4,'PENDIENTE',?5,?6,now(),now())",UUID.randomUUID(),tenant.instanceCountryId(),ownPost,shiftLate,shiftStart,shiftStart.plusSeconds(120*60+1));
        });
        as(coordinator).get("/api/dashboard/operational-coverage").then().statusCode(200)
            .body("evaluatedShifts",is(2)).body("uncoveredShifts",is(0));
    }

    /** Respuesta de Gerencia (Rubén, pregunta 05): tardío = relevo ejecutado después de T-10 y hasta T+120.
     * El denominador son todos los exigibles al corte. 4 exigibles con 2 ejecutados tarde y 2 pendientes = 50%. */
    @Test void lateReliefCountsOnlyExecutedLateReliefsOverAllDueReliefs() {
        Instant t = Instant.now().minusSeconds(15*60);
        QuarkusTransaction.requiringNew().run(()->{
            publishedKpi05Plan();
            eligibleShift(t,t.plusSeconds(5*60));
            eligibleShift(t,t.plusSeconds(6*60));
            eligibleShift(t,null);
            eligibleShift(t,null);
        });
        as(coordinator).get("/api/dashboard/metrics").then().statusCode(200)
            .body("requiredReliefs",is(4)).body("lateReliefs",is(2)).body("lateReliefPct",is(50.0f));
    }

    /** Respuesta de Gerencia: un pendiente que ya pasó T-10 y no se ejecuta no sube el porcentaje.
     * 2 tardíos sobre 5 exigibles con un pendiente = 40%. */
    @Test void pendingReliefDoesNotRaisePercentageUntilExecutedLate() {
        Instant t = Instant.now().minusSeconds(15*60);
        Instant t2 = Instant.now().minusSeconds(5*60);
        QuarkusTransaction.requiringNew().run(()->{
            publishedKpi05Plan();
            eligibleShift(t,t.plusSeconds(5*60));
            eligibleShift(t,t.plusSeconds(6*60));
            eligibleShift(t,null);
            eligibleShift(t,null);
            eligibleShift(t2,null);
        });
        as(coordinator).get("/api/dashboard/metrics").then().statusCode(200)
            .body("requiredReliefs",is(5)).body("lateReliefs",is(2)).body("lateReliefPct",is(40.0f));
    }

    /** Respuesta de Gerencia: el mismo relevo pendiente, al ejecutarse después de T-10, sube a 60%. */
    @Test void extraReliefExecutedLateRaisesTheShareToSixtyPercent() {
        Instant t = Instant.now().minusSeconds(15*60);
        Instant t2 = Instant.now().minusSeconds(5*60);
        QuarkusTransaction.requiringNew().run(()->{
            publishedKpi05Plan();
            eligibleShift(t,t.plusSeconds(5*60));
            eligibleShift(t,t.plusSeconds(6*60));
            eligibleShift(t,null);
            eligibleShift(t,null);
            eligibleShift(t2,t2.plusSeconds(60));
        });
        as(coordinator).get("/api/dashboard/metrics").then().statusCode(200)
            .body("requiredReliefs",is(5)).body("lateReliefs",is(3)).body("lateReliefPct",is(60.0f));
    }

    /** Borde: un relevo ejecutado exactamente en T-10 es a tiempo, no tardío (igual que la Consola). */
    @Test void reliefExecutedExactlyAtTMinus10IsOnTime() {
        Instant t = Instant.now().minusSeconds(5*60);
        QuarkusTransaction.requiringNew().run(()->{
            publishedKpi05Plan();
            eligibleShift(t,t.minusSeconds(10*60));
        });
        as(coordinator).get("/api/dashboard/metrics").then().statusCode(200)
            .body("requiredReliefs",is(1)).body("lateReliefs",is(0));
    }

    /** Ventana: un relevo ejecutado después de T+120 no es tardío; queda como no realizado. */
    @Test void reliefExecutedAfterTPlus120IsNotLate() {
        Instant t = Instant.now().minusSeconds(130*60);
        QuarkusTransaction.requiringNew().run(()->{
            publishedKpi05Plan();
            eligibleShift(t,Instant.now().minusSeconds(5*60));
        });
        as(coordinator).get("/api/dashboard/metrics").then().statusCode(200)
            .body("requiredReliefs",is(1)).body("lateReliefs",is(0));
    }

    /** Plan publicado de la semana actual para KPI05 (compañía de la prueba). */
    private void publishedKpi05Plan() {
        insert("insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at) values(?1,?2,?3,date_trunc('week',now() at time zone 'America/Guayaquil')::date,'PUBLISHED',now(),now())",humanPlan,tenant.instanceCountryId(),own);
    }

    /** Turno exigible para KPI05 sobre ownPost/humanPlan. executedAt null = relevo pendiente (sin ejecutar);
     * si no, se registra el relevo ejecutado en esa hora. */
    private void eligibleShift(Instant shiftStart, Instant executedAt) {
        UUID shift=UUID.randomUUID(); humanShifts.add(shift);
        UUID assignment=UUID.randomUUID();
        insert("insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,created_at,updated_at) values(?1,?2,?3,?4,?5,true,now(),now())",shift,tenant.instanceCountryId(),ownPost,shiftStart,shiftStart.plusSeconds(12*3600));
        insert("insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,status,created_at,updated_at) values(?1,?2,?3,?4,?5,'ASSIGNED',now(),now())",assignment,tenant.instanceCountryId(),humanPlan,shift,UUID.randomUUID());
        if (executedAt != null) insert("insert into relief_event(id,instance_country_id,post_id,shift_occurrence_id,status,planned_at,executed_at,created_at,updated_at) values(?1,?2,?3,?4,'PENDIENTE',?5,?6,now(),now())",UUID.randomUUID(),tenant.instanceCountryId(),ownPost,shift,shiftStart,executedAt);
    }

    /** Documento de Gerencia, KPI08 regla 5 (criterio PROVISIONAL de Sistemas): en vista semana, el
     * campo "dos turnos" debe aparecer junto al de la semana completa, con la ventana real anclada
     * en el turno vigente al corte, y debe reaccionar por separado a una visita registrada después. */
    @Test void supervisionRouteComplianceAddsTheTwoShiftWindowAlongsideTheFullWeekNumber() {
        Instant anchor = com.cajamarca.sgi.comando.dashboard.DashboardResource.shiftStartAt(Instant.now());
        UUID shift = UUID.randomUUID(); humanShifts.add(shift);
        QuarkusTransaction.requiringNew().run(()->{
            insert("insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at) values(?1,?2,?3,date_trunc('week',now() at time zone 'America/Guayaquil')::date,'PUBLISHED',now(),now())",humanPlan,tenant.instanceCountryId(),own);
            route(shift, anchor, anchor.plusSeconds(12*3600));
        });
        var first = as(coordinator).get("/api/dashboard/supervision-route-compliance").then().statusCode(200)
            .body("missedPointVisits",is(1)).body("expectedPointVisits",is(1)).body("nonCompliancePct",is(100.0f))
            .body("twoShiftMissedPointVisits",is(1)).body("twoShiftExpectedPointVisits",is(1)).body("twoShiftNonCompliancePct",is(100.0f))
            .extract().jsonPath();
        assertEquals(anchor.minusSeconds(12*3600), Instant.parse(first.getString("twoShiftWindowFrom")));
        assertEquals(anchor.plusSeconds(12*3600), Instant.parse(first.getString("twoShiftWindowTo")));
        QuarkusTransaction.requiringNew().run(()->completedVisit(anchor.plusSeconds(600)));
        as(coordinator).get("/api/dashboard/supervision-route-compliance").then().statusCode(200)
            .body("missedPointVisits",is(0)).body("nonCompliancePct",is(0.0f))
            .body("twoShiftMissedPointVisits",is(0)).body("twoShiftNonCompliancePct",is(0.0f));
    }

    /** Documento de Gerencia, KPI07 regla 5 (criterio PROVISIONAL de Sistemas): igual que KPI08, el
     * campo "dos turnos" debe sumarse al de la semana completa (nunca reemplazarlo) y reaccionar por
     * separado al cerrarse un caso. El fixture base (@BeforeEach) ya trae un pánico abierto en
     * ownPost, que por estar en "ahora" cae dentro de la ventana de dos turnos como línea base. */
    @Test void criticalIncidentsAddTheTwoShiftWindowAlongsideTheFullWeekNumber() {
        Instant anchor = com.cajamarca.sgi.comando.dashboard.DashboardResource.shiftStartAt(Instant.now());
        var baseline = as(coordinator).get("/api/dashboard/critical-incidents").then().statusCode(200).extract().jsonPath();
        long baseReported = baseline.getLong("twoShiftReportedCriticalIncidents");
        long baseOpen = baseline.getLong("twoShiftOpenReportedCriticalIncidents");
        UUID[] reportId = new UUID[1];
        QuarkusTransaction.requiringNew().run(()->reportId[0]=criticalReport(ownPoint, ownPost, "INCIDENT", "CRITICAL", "PENDING", anchor));
        var withReport = as(coordinator).get("/api/dashboard/critical-incidents").then().statusCode(200)
            .body("twoShiftReportedCriticalIncidents", is((int)(baseReported + 1)))
            .body("twoShiftOpenReportedCriticalIncidents", is((int)(baseOpen + 1)))
            .extract().jsonPath();
        assertEquals(anchor.minusSeconds(12*3600), Instant.parse(withReport.getString("twoShiftWindowFrom")));
        assertEquals(anchor.plusSeconds(12*3600), Instant.parse(withReport.getString("twoShiftWindowTo")));
        QuarkusTransaction.requiringNew().run(()->insert("update operator_operational_report set status='FINALIZED',routing_status='FINALIZED' where id=?1",reportId[0]));
        as(coordinator).get("/api/dashboard/critical-incidents").then().statusCode(200)
            .body("twoShiftReportedCriticalIncidents", is((int)(baseReported + 1)))
            .body("twoShiftOpenReportedCriticalIncidents", is((int)baseOpen));
    }

    /** Documento de Gerencia, QA de HT/TPR (sección 5): minutos de retraso 5,10,15,20,25,30,45,60,61
     * deben caer en los baldes (0,10],(10,20],(20,30],(30,60],60+ como 2,2,2,2,1, y el TPR es el
     * promedio simple de esos 9 minutos (271/9≈30.11). Usa fechas históricas fijas: a diferencia de
     * KPI05/07/08 esta métrica solo mira relevos ya ejecutados, nunca "ahora", así que no hay riesgo
     * de que corra cerca de un límite de semana. */
    @Test void lateReliefHistogramBucketsDelaysAndAveragesOnlyResolvedCases() {
        QuarkusTransaction.requiringNew().run(()->{
            insert("insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at) values(?1,?2,?3,'2001-01-01','PUBLISHED',now(),now())",humanPlan,tenant.instanceCountryId(),own);
            int[] delays = {5,10,15,20,25,30,45,60,61};
            Instant base = Instant.parse("2001-01-02T05:00:00Z");
            for (int i=0;i<delays.length;i++) lateReliefShift(base.plusSeconds(i*3600L), delays[i]);
        });
        as(coordinator).queryParam("weekStart","2001-01-01").get("/api/dashboard/late-relief-histogram").then().statusCode(200)
            .body("from0to10",is(2)).body("from10to20",is(2)).body("from20to30",is(2)).body("from30to60",is(2)).body("over60",is(1))
            .body("total",is(9)).body("tprMinutes",both(greaterThan(30.11f)).and(lessThan(30.12f)));
    }

    private void lateReliefShift(Instant shiftStart, int delayMinutes) {
        UUID shift=UUID.randomUUID(); humanShifts.add(shift);
        UUID country=tenant.instanceCountryId();
        insert("insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,created_at,updated_at) values(?1,?2,?3,?4,?5,true,now(),now())",shift,country,ownPost,shiftStart,shiftStart.plusSeconds(12*3600));
        insert("insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,status,created_at,updated_at) values(?1,?2,?3,?4,?5,'ASSIGNED',now(),now())",UUID.randomUUID(),country,humanPlan,shift,UUID.randomUUID());
        Instant executedAt = shiftStart.plusSeconds((delayMinutes-10)*60L);
        insert("insert into relief_event(id,instance_country_id,post_id,shift_occurrence_id,status,planned_at,executed_at,created_at,updated_at) values(?1,?2,?3,?4,'PENDIENTE',?5,?6,now(),now())",UUID.randomUUID(),country,ownPost,shift,shiftStart,executedAt);
    }

    private void route(UUID shift, Instant startsAt, Instant endsAt) {
        coordinationPostId=UUID.randomUUID(); supervisionRouteId=UUID.randomUUID(); supervisionRoutePointId=UUID.randomUUID();
        UUID country=tenant.instanceCountryId();
        insert("insert into coordination_post(id,instance_country_id,company_id,code,name,post_type,format,rotation,shift_start_time,day_mask,status,updated_by_username,created_at,updated_at) values(?1,?2,?3,?4,'Test supervision','SUPERVISION','24/7','6-2','00:00:00',127,'ACTIVE','test',now(),now())",coordinationPostId,country,own,"TEST-"+coordinationPostId.toString().substring(0,8));
        insert("insert into supervision_route(id,instance_country_id,series_id,coordination_post_id,code,name,version_no,status,published_at,updated_by_username,created_at,updated_at) values(?1,?2,?1,?3,?4,'Test route',1,'ACTIVE',now(),'test',now(),now())",supervisionRouteId,country,coordinationPostId,"TEST-"+supervisionRouteId.toString().substring(0,8));
        insert("insert into supervision_route_point(id,instance_country_id,route_id,point_id,sort_order,point_code_snapshot,point_name_snapshot,created_at,updated_at) values(?1,?2,?3,?4,1,'TEST','Test point',now(),now())",supervisionRoutePointId,country,supervisionRouteId,ownPoint);
        insert("insert into shift_occurrence(id,instance_country_id,coordination_post_id,supervision_route_id,starts_at,ends_at,required,created_at,updated_at) values(?1,?2,?3,?4,?5,?6,true,now(),now())",shift,country,coordinationPostId,supervisionRouteId,startsAt,endsAt);
        supervisionAssignmentId=UUID.randomUUID();
        insert("insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,status,created_at,updated_at) values(?1,?2,?3,?4,?5,'PUBLISHED',now(),now())",supervisionAssignmentId,country,humanPlan,shift,UUID.randomUUID());
    }

    /** supervisor_assignment_id/agent_assignment_id solo exigen una fila real en operational_assignment
     * (FK NOT NULL); para esta prueba, que solo ejercita la ventana de dos turnos, reusar la misma
     * asignación del supervisor para ambos es suficiente, ya que el conteo no distingue al agente. */
    private void completedVisit(Instant capturedAt) {
        supervisionEvidenceId=UUID.randomUUID(); supervisionEvaluationId=UUID.randomUUID();
        UUID country=tenant.instanceCountryId(), supervisor=UUID.randomUUID(), agent=UUID.randomUUID();
        insert("insert into evidence_object(id,instance_country_id,client_evidence_id,upload_batch_id,event_id,assignment_id,employee_id,username,target_type,target_id,bucket,object_key,content_type,size_bytes,sha256,captured_at,source,status,received_at) values(?1,?2,?3,?4,?5,?6,?7,'test','SUPERVISOR_AGENT_PHOTO',?8,'test-evidence','test/photo.jpg','image/jpeg',1,?9,?10,'CAMERA','STORED',now())",supervisionEvidenceId,country,UUID.randomUUID(),supervisionEvaluationId,supervisionEvaluationId,supervisionAssignmentId,supervisor,ownPost,"a".repeat(64),capturedAt);
        insert("insert into supervisor_evaluation(id,instance_country_id,supervisor_assignment_id,agent_assignment_id,supervisor_employee_id,agent_employee_id,point_id,post_id,captured_at,vigilance_level,cleanliness_level,consignment_knowledge_level,situational_level,agent_photo_evidence_id,inventory_overall_state,status,correlation_id,created_by,created_at,payload_hash) values(?1,?2,?3,?4,?5,?6,?7,?8,?9,'LOW','LOW','LOW','LOW',?10,'COMPLETE','COMPLETED',?11,'test',now(),?12)",supervisionEvaluationId,country,supervisionAssignmentId,supervisionAssignmentId,supervisor,agent,ownPoint,ownPost,capturedAt,supervisionEvidenceId,UUID.randomUUID(),"b".repeat(64));
    }

    @Test void allMetricsRejectAnExistingCompanyInTheSameRegion() {
        for (String user : List.of(coordinator, assistant)) {
            for (String metric : METRICS) {
                as(user).queryParam("companyId", peer).get("/api/dashboard/" + metric).then().statusCode(403);
                as(user).queryParam("companyId", peer).queryParam("clientId", UUID.randomUUID())
                    .get("/api/dashboard/" + metric).then().statusCode(403);
                Object implicit = as(user).get("/api/dashboard/" + metric).then().statusCode(200).extract().as(Object.class);
                Object explicit = as(user).queryParam("companyId", own).get("/api/dashboard/" + metric)
                    .then().statusCode(200).extract().as(Object.class);
                // Marcas de tiempo de la propia petición (cambian entre dos llamadas): no son parte del alcance.
                for (String clock : List.of("calculatedAt", "cutoff", "previousCutoff")) {
                    if (implicit instanceof Map<?, ?> map) map.remove(clock);
                    if (explicit instanceof Map<?, ?> map) map.remove(clock);
                }
                assertEquals(explicit, implicit, user + ": unfiltered " + metric + " must use only the assigned company");
            }
        }
        for (String metric : METRICS)
            as(president).queryParam("companyId", peer).get("/api/dashboard/" + metric).then().statusCode(200);
        as(president).queryParam("companyId", peer).get("/api/dashboard/critical-incidents")
            .then().body("reportedCriticalIncidents", is(1));
    }

    @Test void filtersMapPendingCasesAndDetailsExcludeThePeer() {
        as(president).get("/api/dashboard/point-locations").then().statusCode(200).body("id", hasItem(point.toString()));
        as(president).get("/api/services/overview").then().statusCode(200).body("rows.pointId", hasItem(point.toString()));
        as(president).get("/api/notifications/pending").then().statusCode(200).body("items.id",hasItem("panic:"+panic));
        for (String user : List.of(coordinator, assistant)) {
            List<String> direct = em.createNativeQuery("select scope_id from user_operational_scope where instance_country_id=:t and username=:u and scope_type='COMPANY'")
                .setParameter("t", tenant.instanceCountryId()).setParameter("u", user).getResultList().stream().map(Object::toString).toList();
            List<String> visible = as(user).get("/api/companies").then().statusCode(200).extract().path("items.id");
            assertFalse(visible.isEmpty());
            assertTrue(direct.containsAll(visible), "Company filter must contain only directly assigned companies");
            as(user).get("/api/dashboard/point-locations").then().statusCode(200).body("id", hasItem(ownPoint.toString())).body("id", not(hasItem(point.toString())));
            as(user).queryParam("companyId", peer).get("/api/dashboard/point-locations").then().statusCode(403);
            as(user).get("/api/services/overview").then().statusCode(200).body("rows.pointId",hasItem(ownPoint.toString())).body("rows.pointId", not(hasItem(point.toString())));
            as(user).get("/api/notifications/pending").then().statusCode(200).body("items.id",hasItem("panic:"+ownPanic)).body("items.companyId", not(hasItem(peer.toString())));
            as(user).get("/api/console/novelties/catalog").then().statusCode(200).body("point", not(hasItem("ISO-" + point.toString().substring(0,8))));
            as(user).get("/api/companies/" + peer).then().statusCode(403);
            as(user).get("/api/v1/incidents/" + incident + "/evidences").then().statusCode(403);
            as(user).queryParam("companyId", peer).get("/api/communication/filters").then().statusCode(403);
        }
        as(coordinator).get("/api/communication/conversations/" + conversation).then().statusCode(403);
        as(coordinator).get("/api/communication/conversations/" + conversation + "/messages").then().statusCode(403);
    }
}
