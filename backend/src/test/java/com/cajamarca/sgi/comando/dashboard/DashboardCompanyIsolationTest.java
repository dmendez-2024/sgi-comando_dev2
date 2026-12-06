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
    final List<UUID> humanShifts = new ArrayList<>();
    final List<UUID> criticalReports = new ArrayList<>(), criticalNotifications = new ArrayList<>(), criticalPanics = new ArrayList<>();
    final UUID own = UUID.randomUUID(), ownPoint = UUID.randomUUID(), ownPost = UUID.randomUUID();
    final UUID zone = UUID.randomUUID(), region = UUID.randomUUID(), client = UUID.randomUUID(), service = UUID.randomUUID();
    final String suffix = UUID.randomUUID().toString().substring(0,8);
    final String coordinator = "dash-coord-" + suffix, assistant = "dash-assist-" + suffix, president = "dash-admin-" + suffix;
    static final List<String> METRICS = List.of("suitability", "consignment-compliance", "operational-coverage",
        "supervision-route-compliance", "missed-reliefs", "confirmed-absences", "critical-incidents", "operational-risk-trend", "metrics", "personnel-rotation", "human-factor");

    @BeforeEach void fixture() {
        UUID country = tenant.instanceCountryId();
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
            for(UUID id:criticalNotifications)insert("delete from incident_notification where id=?1",id);
            for(UUID id:criticalReports)insert("delete from operator_operational_report where id=?1",id);
            for(UUID id:criticalPanics)insert("delete from operator_panic_alarm where id=?1",id);
            insert("delete from reporting_coverage_event where company_id in (?1,?2)",own,peer);
            insert("delete from operator_panic_alarm where id in (?1,?2)",panic,ownPanic);
            insert("delete from relief_event where post_id=?1",ownPost);
            insert("delete from operational_assignment where assignment_plan_id=?1",humanPlan);
            for(UUID shift:humanShifts)insert("delete from shift_occurrence where id=?1",shift);
            insert("delete from assignment_plan where id=?1",humanPlan);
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
    }

    private void insert(String sql,Object... parameters) {
        var query=em.createNativeQuery(sql);
        for(int index=0;index<parameters.length;index++)query.setParameter(index+1,parameters[index]);
        query.executeUpdate();
    }

    @Test void humanFactorUsesCurrentDemandActualEntriesAndEligibleCompanyPersonnel() {
        // Contractual staffing is required even when no current shift or plan exists.
        as(coordinator).get("/api/dashboard/human-factor").then().statusCode(200)
            .body("requiredPersonnel",is(1.0f)).body("workingPersonnel",is(0)).body("availablePersonnel",is(0)).body("balance",is(-1.0f));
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
            .body("requiredPersonnel",is(4.0f)).body("workingPersonnel",is(1)).body("availablePersonnel",is(3)).body("balance",is(-1.0f));
        as(assistant).queryParam("clientId",client).get("/api/dashboard/human-factor").then().statusCode(200)
            .body("requiredPersonnel",is(4.0f)).body("workingPersonnel",is(1)).body("availablePersonnel",is(3)).body("balance",is(-1.0f));
        as(coordinator).queryParam("clientId",UUID.randomUUID()).get("/api/dashboard/human-factor").then().statusCode(200)
            .body("requiredPersonnel",is(0)).body("availablePersonnel",is(0));
        QuarkusTransaction.requiringNew().run(()->insert("update employee_unavailability_snapshot set ends_at=now()-interval '1 second' where employee_id=?1",blocked));
        as(coordinator).get("/api/dashboard/human-factor").then().statusCode(200).body("availablePersonnel",is(4)).body("balance",is(0.0f));
        QuarkusTransaction.requiringNew().run(()->humanEmployee(UUID.randomUUID(),own,"AGENTE_SEGURIDAD","ACTIVE"));
        as(coordinator).get("/api/dashboard/human-factor").then().statusCode(200).body("availablePersonnel",is(5)).body("balance",is(1.0f));
        QuarkusTransaction.requiringNew().run(()->insert("update post set fhe=4.5 where id=?1",ownPost));
        as(coordinator).get("/api/dashboard/human-factor").then().statusCode(200)
            .body("requiredPersonnel",is(4.5f)).body("availablePersonnel",is(5)).body("balance",is(0.5f));
    }

    private void humanEmployee(UUID employee,UUID company,String role,String status) {
        insert("insert into employee_operational_snapshot(id,instance_country_id,employee_id,company_id,full_name,role_code,employment_status,updated_from_source_at,created_at,updated_at) values(?1,?2,?3,?4,'Human factor test',?5,?6,now(),now(),now())",UUID.randomUUID(),tenant.instanceCountryId(),employee,company,role,status);
    }

    @Test void suitabilityReportsCompliantPointsAndKeepsPerformanceSeparateFromCompatibility() {
        QuarkusTransaction.requiringNew().run(()->{
            insert("update point set company_id=?1 where id=?2",own,point);
            insert("update post set tier='IV' where id=?1",post);
            insert("insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at) values(?1,?2,?3,'2001-01-01','DRAFT',now(),now())",humanPlan,tenant.instanceCountryId(),own);
            scoredAssignment(ownPost,6.5,100);
            scoredAssignment(post,9.5,100);
        });
        suitabilityRequest().then().statusCode(200)
            .body("pointsMeetingIdMinimum",is(2)).body("idEvaluatedPoints",is(2)).body("idCoveragePct",is(100f))
            .body("pointsWithFullCompatibility",is(2)).body("icEvaluatedPoints",is(2)).body("icCoveragePct",is(100f));
        // A second assignment below the minimum makes this point fail, even if its other assignment passes.
        QuarkusTransaction.requiringNew().run(()->scoredAssignment(ownPost,6.4,100));
        suitabilityRequest().then().statusCode(200)
            .body("pointsMeetingIdMinimum",is(1)).body("idEvaluatedPoints",is(2)).body("idCoveragePct",is(50f))
            .body("icCoveragePct",is(100f));
        QuarkusTransaction.requiringNew().run(()->insert("update operational_assignment set compatibility_index=99.9 where shift_occurrence_id in (select id from shift_occurrence where post_id=?1)",post));
        suitabilityRequest().then().statusCode(200).body("idCoveragePct",is(50f))
            .body("pointsWithFullCompatibility",is(1)).body("icCoveragePct",is(50f));
        QuarkusTransaction.requiringNew().run(()->insert("update operational_assignment set id_score=0,compatibility_index=0 where assignment_plan_id=?1",humanPlan));
        suitabilityRequest().then().statusCode(200).body("idCoveragePct",is(0f)).body("icCoveragePct",is(0f));
        QuarkusTransaction.requiringNew().run(()->insert("update operational_assignment set id_score=null,compatibility_index=null where assignment_plan_id=?1",humanPlan));
        suitabilityRequest().then().statusCode(200).body("idEvaluatedPoints",is(0)).body("idCoveragePct",nullValue())
            .body("icEvaluatedPoints",is(0)).body("icCoveragePct",nullValue());
    }

    private io.restassured.response.Response suitabilityRequest() {
        return as(coordinator).queryParam("weekStart","2001-01-01").queryParam("companyId",own)
            .queryParam("clientId",client).get("/api/dashboard/suitability");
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
        as(coordinator).queryParam("weekStart","2001-01-01").get("/api/dashboard/metrics").then().statusCode(200).body("lateReliefs",is(1));
        absenceRequest("2001-01-01").then().statusCode(200).body("confirmedAbsences",is(0));
        QuarkusTransaction.requiringNew().run(()->{
            coverageEvidence.record(new ReportingCoverageEvidenceService.Evidence(missing[0],missing[1],start.plusSeconds(600),start,null,null,false,"INCIDENT_NOTIFICATION","confirmed-"+suffix,null));
            coverageEvidence.record(new ReportingCoverageEvidenceService.Evidence(missing[0],missing[1],start.plusSeconds(600),start,null,null,false,"APPROVED_SOURCE","duplicate-"+suffix,null));
            UUID[] foreign=absenceAssignment(post,start,end);
            coverageEvidence.record(new ReportingCoverageEvidenceService.Evidence(foreign[0],foreign[1],start.plusSeconds(600),start,null,null,false,"APPROVED_SOURCE","foreign-"+suffix,null));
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
        });
        absenceRequest("2001-01-01").then().statusCode(200).body("confirmedAbsences",is(1));
        absenceRequest(null).then().statusCode(200).body("confirmedAbsences",is(1));
    }

    private io.restassured.response.Response absenceRequest(String week) {
        var request=as(coordinator).queryParam("companyId",own).queryParam("clientId",client);
        if(week!=null)request.queryParam("weekStart",week);
        return request.get("/api/dashboard/confirmed-absences");
    }

    private UUID[] absenceAssignment(UUID targetPost,Instant start,Instant end) {
        UUID shift=UUID.randomUUID(), assignment=UUID.randomUUID();humanShifts.add(shift);
        insert("insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,created_at,updated_at) values(?1,?2,?3,?4,?5,true,now(),now())",shift,tenant.instanceCountryId(),targetPost,start,end);
        insert("insert into operational_assignment(id,instance_country_id,assignment_plan_id,shift_occurrence_id,employee_id,status,created_at,updated_at) values(?1,?2,?3,?4,?5,'ASSIGNED',now(),now())",assignment,tenant.instanceCountryId(),humanPlan,shift,UUID.randomUUID());
        return new UUID[]{shift,assignment};
    }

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
            criticalReport(point,post,"INCIDENT","CRITICAL","PENDING");
            acknowledged[0]=criticalPanic("ACKNOWLEDGED",false,false);
            criticalPanic("RESOLVED",true,false);
            criticalPanic("NEW",true,false);
            criticalPanic("NEW",false,true);
        });
        // Old unresolved cases remain visible, regardless of the selected historical week.
        for(String user:List.of(coordinator,assistant))
            as(user).queryParam("weekStart","2001-01-01").queryParam("clientId",client).get("/api/dashboard/critical-incidents")
                .then().statusCode(200).body("activePanicAlarms",is(2)).body("unresolvedCriticalIncidents",is(3)).body("reportedCriticalIncidents",is(5));
        as(president).queryParam("companyId",peer).get("/api/dashboard/critical-incidents").then().statusCode(200)
            .body("activePanicAlarms",is(1)).body("unresolvedCriticalIncidents",is(1)).body("reportedCriticalIncidents",is(2));
        as(coordinator).queryParam("clientId",UUID.randomUUID()).get("/api/dashboard/critical-incidents").then().statusCode(200).body("reportedCriticalIncidents",is(0));
        QuarkusTransaction.requiringNew().run(()->{
            insert("update operator_operational_report set status='FINALIZED',routing_status='FINALIZED' where id=?1",linked[0]);
            insert("update operator_panic_alarm set status='RESOLVED',resolved_at=now() where id=?1",acknowledged[0]);
        });
        as(coordinator).get("/api/dashboard/critical-incidents").then().statusCode(200)
            .body("activePanicAlarms",is(1)).body("unresolvedCriticalIncidents",is(2)).body("reportedCriticalIncidents",is(3));
    }

    private UUID criticalReport(UUID targetPoint,UUID targetPost,String type,String severity,String status) {
        UUID id=UUID.randomUUID();criticalReports.add(id);
        insert("insert into operator_operational_report(id,instance_country_id,employee_id,username,point_id,post_id,report_type,category,title,description,severity,status,occurred_at,source,created_at,updated_at) values(?1,?2,?3,'test',?4,?5,?6,'Test','Critical test','Test',?7,?8,'2001-01-02 05:00:00+00','SGI_COMANDO',now(),now())",id,tenant.instanceCountryId(),UUID.randomUUID(),targetPoint,targetPost,type,severity,status);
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
            insert("insert into assignment_plan(id,instance_country_id,company_id,week_start,status,created_at,updated_at) values(?1,?2,?3,'2001-01-01','DRAFT',now(),now())",humanPlan,tenant.instanceCountryId(),own);
            UUID[] daytime=absenceAssignment(ownPost,day,day.plusSeconds(3600));
            UUID[] nighttime=absenceAssignment(ownPost,night,night.plusSeconds(3600));
            insert("update operational_assignment set id_score=6.5,compatibility_index=100 where id=?1",daytime[1]);
            insert("update operational_assignment set id_score=5,compatibility_index=50 where id=?1",nighttime[1]);
            insert("insert into relief_event(id,instance_country_id,post_id,status,planned_at,executed_at,created_at,updated_at) values(?1,?2,?3,'PENDIENTE',?4,?5,now(),now())",UUID.randomUUID(),tenant.instanceCountryId(),ownPost,night,night.plusSeconds(10801));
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
                .get("/api/dashboard/metrics").then().statusCode(200).body("lateReliefs",is(daytime?0:1));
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

    @Test void allMetricsRejectAnExistingCompanyInTheSameRegion() {
        for (String user : List.of(coordinator, assistant)) {
            for (String metric : METRICS) {
                as(user).queryParam("companyId", peer).get("/api/dashboard/" + metric).then().statusCode(403);
                as(user).queryParam("companyId", peer).queryParam("clientId", UUID.randomUUID())
                    .get("/api/dashboard/" + metric).then().statusCode(403);
                Object implicit = as(user).get("/api/dashboard/" + metric).then().statusCode(200).extract().as(Object.class);
                Object explicit = as(user).queryParam("companyId", own).get("/api/dashboard/" + metric)
                    .then().statusCode(200).extract().as(Object.class);
                if (implicit instanceof Map<?, ?> map) map.remove("calculatedAt");
                if (explicit instanceof Map<?, ?> map) map.remove("calculatedAt");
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
