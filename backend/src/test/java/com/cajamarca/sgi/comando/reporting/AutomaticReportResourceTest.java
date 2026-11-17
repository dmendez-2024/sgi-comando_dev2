package com.cajamarca.sgi.comando.reporting;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.companies.Company;
import com.cajamarca.sgi.comando.security.AppUser;
import com.cajamarca.sgi.comando.territory.UserOperationalScope;
import io.quarkus.elytron.security.common.BcryptUtil;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import java.time.*;
import java.util.*;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
class AutomaticReportResourceTest {
    @Inject AutomaticReportingService service;
    @Inject ReportingSource source;
    @Inject TenantContext tenant;
    @Inject EntityManager em;
    private static final String PASSWORD="ReportingTestOnly!42";
    private final String suffix=UUID.randomUUID().toString().substring(0,8);
    private UUID own,other;
    private String president,coordinator,assistant;
    @BeforeEach void fixtures() {
        president="rep-president-"+suffix;coordinator="rep-coord-"+suffix;assistant="rep-assistant-"+suffix;
        QuarkusTransaction.requiringNew().run(()->{
            own=company("REP-A-"+suffix).id;other=company("REP-B-"+suffix).id;
            user(president,"PRESIDENTE");user(coordinator,"COORDINADOR_COMPANIA");user(assistant,"ASISTENTE_COORDINACION");
            UserOperationalScope s=new UserOperationalScope();s.instanceCountryId=tenant.instanceCountryId();s.username=coordinator;s.scopeType="COMPANY";s.scopeId=own;s.persist();
        });
    }
    private Company company(String code){Company c=new Company();c.instanceCountryId=tenant.instanceCountryId();c.code=code;c.name=code;c.status="ACTIVE";c.companyType="SECURITY";c.sourceSystem="CORE";c.sourceVersion="TEST";c.versionNumber=1;c.persist();return c;}
    private void user(String name,String role){AppUser u=new AppUser();u.id=UUID.randomUUID();u.instanceCountryId=tenant.instanceCountryId();u.username=name;u.passwordHash=BcryptUtil.bcryptHash(PASSWORD);u.roles=role;u.displayName=name;u.active=true;u.persist();}
    private io.restassured.specification.RequestSpecification as(String user){return given().auth().preemptive().basic(user,PASSWORD);}
    private UUID job(UUID company,String type,LocalDate day) {
        return QuarkusTransaction.requiringNew().call(()->{
            AutomaticReportJob existing=AutomaticReportJob.find("instanceCountryId=?1 and scopeKey=?2 and operationalDate=?3 and shiftType=?4",tenant.instanceCountryId(),company==null?"NATIONAL":company.toString(),day,type).firstResult();
            if(existing!=null)return existing.id;
            AutomaticReportJob j=new AutomaticReportJob();j.instanceCountryId=tenant.instanceCountryId();j.companyId=company;j.scopeKey=company==null?"NATIONAL":company.toString();
            j.reportCode=type.equals("WEEK")?"REP-S-NAC":company==null?"REP-T-NAC":"REP-T-CIA";j.operationalDate=day;j.shiftType=type;
            j.scheduledAt=new ReportingPeriod(day,type).scheduledAt();j.status="PENDING";j.nextAttemptAt=Instant.EPOCH;j.persist();return j.id;
        });
    }
    private UUID latest(UUID job){return QuarkusTransaction.requiringNew().call(()->AutomaticReport.<AutomaticReport>find("jobId=?1 order by reportVersion desc",job).firstResult().id);}
    @Test void immutablePdfAndServerSideScopeCoverEveryReadPath() {
        LocalDate day=LocalDate.of(2000,1,3);UUID ownJob=job(own,"NIGHT",day),otherJob=job(other,"NIGHT",day),nationalJob=job(null,"DAY",day);
        Instant cutoff=Instant.parse("2000-01-05T15:00:00Z");
        service.generate(ownJob,cutoff);service.generate(otherJob,cutoff);service.generate(nationalJob,cutoff);
        UUID id=latest(ownJob),otherId=latest(otherJob),nationalId=latest(nationalJob);
        as(assistant).get("/api/reports/operational/options").then().statusCode(403);
        as(coordinator).get("/api/reports/operational/options").then().statusCode(200).body("national",is(false));
        as(coordinator).get("/api/reports/operational?from=2000-01-03&to=2000-01-03").then().statusCode(200)
            .body("items.companyId",everyItem(is(own.toString())));
        for(UUID forbidden:List.of(otherId,nationalId))for(String path:List.of("","/pdf"))as(coordinator).get("/api/reports/operational/"+forbidden+path).then().statusCode(404);
        byte[] original=as(coordinator).get("/api/reports/operational/"+id+"/pdf").then().statusCode(200).header("Cache-Control",is("private, no-store")).extract().asByteArray();
        as(coordinator).get("/api/reports/operational/"+id).then().statusCode(200).body("companies.size()",is(1)).body("ndo.value",nullValue());
        service.generate(ownJob,cutoff.plusSeconds(901));
        assertEquals(id,latest(ownJob),"unchanged sources must not create another version");
        QuarkusTransaction.requiringNew().run(()->{Company c=Company.findById(own);c.sourceVersion="TEST-REVISION";});
        service.generate(ownJob,cutoff.plusSeconds(1802));UUID replacement=latest(ownJob);assertNotEquals(id,replacement);
        assertArrayEquals(original,as(coordinator).get("/api/reports/operational/"+id+"/pdf").then().statusCode(200).extract().asByteArray());
        as(president).get("/api/reports/operational?from=2000-01-03&to=2000-01-03&companyId="+own+"&history=true").then().statusCode(200).body("items.size()",is(2));
        assertThrows(RuntimeException.class,()->QuarkusTransaction.requiringNew().run(()->em.createNativeQuery("update automatic_report set snapshot_json='{}' where id=:id").setParameter("id",id).executeUpdate()));
    }
    @Test void mondayWeeklyJobWaitsForAllSundayNightReports() {
        UUID weekly=job(null,"WEEK",LocalDate.of(2000,1,10));service.generate(weekly,Instant.parse("2000-01-17T12:50:00Z"));
        QuarkusTransaction.requiringNew().run(()->{AutomaticReportJob j=AutomaticReportJob.findById(weekly);assertEquals("PENDING",j.status);assertTrue(j.lastError.startsWith("DEPENDENCIA_NOCTURNO"));assertEquals(0,AutomaticReport.count("jobId",weekly));});
    }
    @Test void invalidFiltersAndCrossCompanyFiltersDoNotLeakMetadata() {
        as(president).get("/api/reports/operational?from=2026-12-01&to=2026-11-01").then().statusCode(400);
        as(president).get("/api/reports/operational?type=UNKNOWN").then().statusCode(400);
        as(coordinator).get("/api/reports/operational?companyId="+other).then().statusCode(200).body("items.size()",is(0));
        as(coordinator).get("/api/reports/operational?scope=NATIONAL").then().statusCode(200).body("items.size()",is(0));
    }
    @Test void knownCardsReadActualShiftEventsWithoutTurningMissingSourcesIntoZero() {
        LocalDate day=LocalDate.of(1980,1,1).plusDays(Math.floorMod(suffix.hashCode(),5000));
        Instant start=day.atTime(6,0).atZone(ReportingPeriod.ZONE).toInstant(),end=start.plusSeconds(12*3600),cutoff=end.plusSeconds(60);
        UUID company=QuarkusTransaction.requiringNew().call(()->{
            Object[] row=(Object[])em.createNativeQuery("select po.id,p.company_id from post po join point p on p.id=po.point_id and p.instance_country_id=po.instance_country_id join company c on c.id=p.company_id where c.company_type='SECURITY' limit 1").getSingleResult();
            UUID shift=UUID.randomUUID();
            em.createNativeQuery("""
                insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required,local_date,shift_code,shift_name,created_at,updated_at)
                values (:id,:tenant,:post,:start,:end,true,:day,'D12','Diurno',:start,:start)
                """).setParameter("id",shift).setParameter("tenant",tenant.instanceCountryId()).setParameter("post",row[0]).setParameter("start",start).setParameter("end",end).setParameter("day",day).executeUpdate();
            em.createNativeQuery("""
                insert into relief_event(id,instance_country_id,post_id,shift_occurrence_id,status,planned_at,executed_at,created_at,updated_at)
                values (:id,:tenant,:post,:shift,'EXECUTED',:start,:executed,:start,:start)
                """).setParameter("id",UUID.randomUUID()).setParameter("tenant",tenant.instanceCountryId()).setParameter("post",row[0]).setParameter("shift",shift)
                .setParameter("start",start).setParameter("executed",start.plusSeconds(121*60)).executeUpdate();return (UUID)row[1];
        });
        QuarkusTransaction.requiringNew().run(()->{
            var snapshot=source.capture(new ReportingPeriod(day,"DAY"),company,cutoff);
            var cards=snapshot.path("companies").path(0).path("byType").path("DAY").path("metrics");
            assertEquals(1,cards.path(4).path("value").asInt());assertEquals(0,cards.path(0).path("value").asInt());
            assertTrue(cards.path(8).path("value").isNull());assertTrue(snapshot.path("ndo").path("value").isNull());
        });
    }
}
