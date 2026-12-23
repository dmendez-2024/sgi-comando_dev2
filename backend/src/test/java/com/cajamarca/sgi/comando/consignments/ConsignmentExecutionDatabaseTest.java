package com.cajamarca.sgi.comando.consignments;

import com.cajamarca.sgi.comando.common.CountryZone;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.operation.ConsoleWindowResource;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotFoundException;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.cajamarca.sgi.comando.operator.OperatorFixtures.as;
import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;

@QuarkusTest
class ConsignmentExecutionDatabaseTest {
    @Inject EntityManager em;
    @Inject ObjectMapper mapper;
    final UUID tenant=UUID.randomUUID(),company=UUID.randomUUID(),otherCompany=UUID.randomUUID();
    final UUID point=UUID.randomUUID(),post=UUID.randomUUID(),employee=UUID.randomUUID(),reviewEmployee=UUID.randomUUID();
    final UUID protocol=UUID.randomUUID(),consignment=UUID.randomUUID(),assignment=UUID.randomUUID(),shift=UUID.randomUUID();
    final UUID plan=UUID.randomUUID(),patrol=UUID.randomUUID();

    ConsignmentExecutionResource resource(Set<UUID> companies){
        var resource=new ConsignmentExecutionResource();resource.em=em;resource.mapper=mapper;
        resource.countryZone=new CountryZone(){@Override public java.time.ZoneId zone(){return CountryZone.DEFAULT_ZONE;}};
        resource.tenant=new TenantContext(){@Override public UUID instanceCountryId(){return tenant;}};
        resource.scope=new OperationalScopeService(){@Override public Set<UUID> allowedCompanyIdsForCompanyRoles(){return companies;}};
        return resource;
    }
    ConsignmentExecutionResource.Filters filters(){
        var f=new ConsignmentExecutionResource.Filters();f.dateFrom="2026-11-25";f.dateTo="2026-11-25";return f;
    }
    void sql(String sql,Object... args){
        var q=em.createNativeQuery(sql);for(int i=0;i<args.length;i++)q.setParameter(i+1,args[i]);q.executeUpdate();
    }
    void fixtures(){
        // Cada prueba recrea tablas temporales con otros OID: sin sentencias preparadas del lado del servidor, el driver no reutiliza
        // planes de una prueba anterior (con más ejecuciones por sentencia, las consultas empezaban a leer tablas ya descartadas).
        em.unwrap(org.hibernate.Session.class).doWork(c->c.unwrap(org.postgresql.PGConnection.class).setPrepareThreshold(0));
        // Isolated tables shadow the real schema. No production or shared fixture rows are modified.
        for(String table:List.of("operator_consignment_review_request","consignment_compliance","consignment","consignment_protocol",
            "operational_assignment","shift_occurrence","post","point","coordination_post","company","employee_operational_snapshot",
            "operator_relief_submission","relief_event","operator_relief_evidence","operator_post_closure",
            "patrol_execution","patrol_plan","patrol_definition","patrol_protocol","patrol_checkpoint_execution","task_execution","patrol_checkpoint",
            "operator_relief_start","inventory_report","inventory_report_item","visual_review"))
            sql("create temp table "+table+" on commit drop as select * from public."+table+" with no data");
        try{
            // Definición vigente de la vista: incluye los relevos de puestos de Coordinación.
            String migration=Files.readString(Path.of("src/main/resources/db/migration/V207__consignment_review_responsible_name.sql"));
            int from=migration.indexOf("CREATE OR REPLACE VIEW");
            String view=migration.substring(from,migration.indexOf(";",from));
            sql(view.replace("CREATE OR REPLACE VIEW","CREATE TEMP VIEW"));
        }catch(java.io.IOException e){throw new RuntimeException(e);}
        sql("insert into company(id,instance_country_id,name,code) values (?1,?2,'Visible','VIS'),(?3,?2,'Oculta','HID')",company,tenant,otherCompany);
        sql("insert into point(id,instance_country_id,company_id,name,client_name,city) values (?1,?2,?3,'Punto','Cliente','Guayaquil')",point,tenant,company);
        sql("insert into post(id,instance_country_id,point_id,name) values (?1,?2,?3,'Puesto')",post,tenant,point);
        sql("insert into employee_operational_snapshot(employee_id,instance_country_id,full_name) values (?1,?2,'Agente')",employee,tenant);
        sql("insert into employee_operational_snapshot(employee_id,instance_country_id,full_name) values (?1,?2,'Juan Cajamarca Escolta')",reviewEmployee,tenant);
        sql("insert into shift_occurrence(id,instance_country_id,post_id) values (?1,?2,?3)",shift,tenant,post);
        sql("insert into operational_assignment(id,instance_country_id,shift_occurrence_id) values (?1,?2,?3)",assignment,tenant,shift);
        sql("insert into consignment_protocol(id,instance_country_id,code,name) values (?1,?2,'CP','Protocolo')",protocol,tenant);
        sql("insert into consignment(id,instance_country_id,code,title,instruction,priority) values (?1,?2,'CNS','Consigna','Instrucción','HIGH')",consignment,tenant);
        sql("""
            insert into consignment_compliance(id,instance_country_id,protocol_id,consignment_id,assignment_id,employee_id,username,result,executed_at,confirmed_at,photo_count)
            values (?1,?2,?3,?4,?5,?6,'agente','CUMPLIDA','2026-11-25 23:59:59-05','2026-11-27 12:00-05',0)
            """,UUID.randomUUID(),tenant,protocol,consignment,assignment,employee);
        sql("""
            insert into operator_consignment_review_request(id,instance_country_id,post_id,point_id,employee_id,title,instruction,username,priority,submitted_at,schedule,status,scope)
            values (?1,?2,?3,?4,?5,'Propuesta','Texto',?6,'Normal','2026-11-25 12:00-05','Todo el tiempo','PENDING','Punto')
            """,UUID.randomUUID(),tenant,post,point,reviewEmployee,reviewEmployee.toString());
        sql("insert into operator_post_closure(id,instance_country_id,post_id,employee_id,confirmed_at) values (?1,?2,?3,?4,'2026-11-25 00:00-05')",UUID.randomUUID(),tenant,post,employee);
        sql("insert into patrol_protocol(id,instance_country_id,code,name) values (?1,?2,'PP','Patrullas')",protocol,tenant);
        sql("insert into patrol_definition(id,instance_country_id,protocol_id,code,name) values (?1,?2,?3,'PAT','Patrulla')",patrol,tenant,protocol);
        sql("insert into patrol_plan(id,instance_country_id,patrol_definition_id,post_id) values (?1,?2,?3,?4)",plan,tenant,patrol,post);
        sql("insert into patrol_execution(id,instance_country_id,patrol_plan_id,employee_id,started_at,result) values (?1,?2,?3,?4,'2026-11-24 23:59:59-05','EN_CURSO')",UUID.randomUUID(),tenant,plan,employee);
        sql("insert into patrol_execution(id,instance_country_id,patrol_plan_id,employee_id,started_at,result) values (?1,?2,?3,?4,'2026-11-25 12:00-05','EN_CURSO')",UUID.randomUUID(),tenant,plan,employee);
        sql("""
            insert into relief_event(id,instance_country_id,post_id,executed_at)
            select md5('relief-'||n)::uuid,?1,?2,'2026-11-25 12:00-05'::timestamptz from generate_series(1,560) n
            """,tenant,post);
        sql("""
            insert into operator_relief_submission(id,instance_country_id,employee_id,received_at,username,context_json)
            select id,instance_country_id,?1,'2026-11-26 12:00-05'::timestamptz,'agente','{}' from relief_event
            """,employee);
    }

    @Test void paginatesAllSourcesCountsExportsAndUsesPrimaryDate(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));var f=filters();
            assertEquals(564,r.list(f,0,100).path("total").asInt());
            Set<String> ids=new HashSet<>();
            for(int page=0;page<6;page++){
                var result=r.list(f,page,100);assertEquals(564,result.path("total").asInt());
                for(var item:result.path("items"))assertTrue(ids.add(item.path("source").asText()+item.path("data").path(item.path("source").asText().equals("RELIEF")?"reliefId":"id").asText()));
            }
            assertEquals(564,ids.size());assertEquals(564,r.export(f,0,10000).size());
            Set<String> sources=new HashSet<>();for(var item:r.export(f,0,10000))sources.add(item.path("source").asText());
            assertEquals(Set.of("RELIEF","CLOSURE","COMPLIANCE","REVIEW","PATROL"),sources);
            var exported=r.export(f,0,10000);var firstPage=r.list(f,0,100).path("items");
            boolean reviewNamed=false;
            for(var item:exported)if("REVIEW".equals(item.path("source").asText())){
                assertEquals("Juan Cajamarca Escolta",item.path("data").path("submittedBy").asText());
                reviewNamed=true;
            }
            assertTrue(reviewNamed);
            for(int i=0;i<100;i++)assertEquals(exported.get(i),firstPage.get(i));
        });
    }

    @Test void summaryIgnoresTableDatesAndFiltersAndScopeIsAppliedBeforeCounting(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));var f=filters();
            assertEquals(2,r.summary(null,null).path("metrics").path("patrolRunning").asInt());
            assertEquals(1,r.summary(null,null).path("metrics").path("adhocActive").asInt());
            assertEquals(1,r.summary(null,null).path("postsWithRecords").asInt());
            f.type="PATROL";assertEquals(1,r.list(f,0,20).path("total").asInt());
            f.type="ALL";f.query="VISIBLE";assertEquals(564,r.list(f,0,20).path("total").asInt());
            f.query="%";assertEquals(0,r.list(f,0,20).path("total").asInt());
            f.query="";f.company="Oculta";assertEquals(0,r.list(f,0,20).path("total").asInt());
            assertEquals(0,resource(Set.of(otherCompany)).list(filters(),0,20).path("total").asInt());
            var first=r.list(filters(),0,20).path("items").get(0).path("data").path("id").asText();
            assertEquals("COMPLIANCE",r.detail("protocol-compliance-"+first).path("source").asText());
            assertThrows(NotFoundException.class,()->resource(Set.of(otherCompany)).detail("protocol-compliance-"+first));
            assertEquals(564,r.list(filters(),99,20).path("total").asInt());
            assertEquals(0,r.list(filters(),99,20).path("items").size());
        });
    }

    /** Las tarjetas usan los mismos filtros que el listado; las opciones de filtro salen solo del período. */
    @Test void summaryAppliesTheListFiltersButKeepsThePeriodCatalog(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));var f=filters();
            var all=r.summary(f);
            assertEquals(1,all.path("metrics").path("patrolRunning").asInt());
            assertEquals(1,all.path("metrics").path("adhocActive").asInt());
            assertEquals(1,all.path("postsWithRecords").asInt());
            f.type="RELIEF";var relief=r.summary(f);
            assertEquals(0,relief.path("metrics").path("patrolRunning").asInt());
            assertEquals(0,relief.path("metrics").path("adhocActive").asInt());
            assertEquals(all.path("catalog"),relief.path("catalog"),"Elegir un tipo no reduce las opciones de filtro");
            f.type="ALL";f.company="Oculta";var other=r.summary(f);
            assertEquals(0,other.path("postsWithRecords").asInt());
            assertEquals(0,other.path("metrics").path("patrolRunning").asInt());
            assertEquals(all.path("catalog"),other.path("catalog"));
            f.company="Visible";f.type="PATROL";f.status="OVERDUE";
            assertEquals(0,r.summary(f).path("metrics").path("reliefOverdue").asInt(),"Sin relevos si el tipo no es Relevo");
            f.type="ALL";f.status="ALL";f.query="no-existe";
            assertEquals(0,r.summary(f).path("postsWithRecords").asInt());
        });
    }

    /** Ventana operativa fija, para no depender de la hora en que corre la prueba. */
    static ConsoleWindowResource window(Instant start,Instant end){
        return new ConsoleWindowResource(){@Override public Window window(){
            return new Window(CountryZone.DEFAULT_ZONE.getId(),end.atZone(CountryZone.DEFAULT_ZONE).toLocalDate().toString(),start.plusSeconds(12*3600L),start,end);
        }};
    }

    /** Vista operativa: turno actual y el anterior, como la Consola. Lo abierto de antes no se arrastra, y las fechas no se usan. */
    @Test void operativeViewIsTheConsoleWindowInListCardsAndExport(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));
            // El fixture tiene una patrulla en curso del 24/11 23:59:59 y otra del 25/11 12:00.
            r.consoleWindow=window(Instant.parse("2026-11-25T00:00:00Z"),Instant.parse("2026-11-26T00:00:00Z")); // 24/11 19:00 a 25/11 19:00
            var f=new ConsignmentExecutionResource.Filters();f.operative=true;f.type="PATROL";
            assertEquals(2,r.list(f,0,20).path("total").asInt(),"Turno actual y el anterior, sin enviar fechas");
            var summary=r.summary(f);
            assertEquals(2,summary.path("metrics").path("patrolRunning").asInt());
            assertEquals("2026-11-25T00:00:00Z",summary.path("operativeWindow").path("start").asText());
            assertEquals("2026-11-26T00:00:00Z",summary.path("operativeWindow").path("end").asText());
            assertEquals(2,r.export(f,0,100).size());
            f.card="PATROL_RUNNING";assertEquals(2,r.list(f,0,20).path("total").asInt());f.card=null;

            r.consoleWindow=window(Instant.parse("2026-11-25T12:00:00Z"),Instant.parse("2026-11-26T12:00:00Z")); // 25/11 07:00 a 26/11 07:00
            assertEquals(1,r.list(f,0,20).path("total").asInt(),"La patrulla sin cerrar de un turno más viejo ya no se arrastra");
            assertEquals(1,r.summary(f).path("metrics").path("patrolRunning").asInt());
            f.dateFrom="2026-11-24";f.dateTo="2026-11-24";
            assertEquals(1,r.list(f,0,20).path("total").asInt(),"En la vista operativa las fechas no cuentan");
            f.operative=false;
            assertEquals(1,r.list(f,0,20).path("total").asInt());
            assertTrue(r.summary(f).path("operativeWindow").isMissingNode(),"Un período por fechas no trae ventana");
        });
    }

    /**
     * Relevos vencidos en la vista operativa: los del turno actual y el anterior, no todo lo que quedó sin relevo en el mes.
     * El relevo ya abierto (T−59) del turno siguiente se sigue listando en la hora previa al cambio de turno.
     */
    @Test void operativeOverdueReliefsAreThoseOfTheConsoleWindow(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();
            sql("create temp table assignment_plan on commit drop as select * from public.assignment_plan with no data");
            sql("create temp table assignment_publication on commit drop as select * from public.assignment_publication with no data");
            UUID published=UUID.randomUUID();
            sql("insert into assignment_plan(id,instance_country_id,company_id,status) values (?1,?2,?3,'PUBLISHED')",published,tenant,company);
            // Cambio de turno en 30 minutos: la ventana empezó hace 23 h 30 min.
            Instant now=Instant.now(),start=now.minusSeconds(1410*60L),end=now.plusSeconds(30*60L);
            Map<String,UUID> a=new LinkedHashMap<>();
            Map<String,Instant> starts=new LinkedHashMap<>();
            starts.put("current",now.minusSeconds(3*3600L));starts.put("previous",start);
            starts.put("older",start.minusSeconds(1));starts.put("lastWeek",now.minusSeconds(6*86400L));starts.put("next",end);
            starts.forEach((name,at)->{
                UUID sh=UUID.randomUUID(),id=UUID.randomUUID();a.put(name,id);
                sql("insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at) values (?1,?2,?3,?4,?5)",sh,tenant,post,at,at.plusSeconds(8*3600L));
                sql("insert into operational_assignment(id,instance_country_id,shift_occurrence_id,assignment_plan_id,employee_id,status) values (?1,?2,?3,?4,?5,'ASSIGNED')",id,tenant,sh,published,employee);
            });
            var r=resource(Set.of(company));r.consoleWindow=window(start,end);
            var f=new ConsignmentExecutionResource.Filters();f.operative=true;
            Set<String> overdue=new HashSet<>();
            for(var item:r.cardDetail("RELIEF_OVERDUE",f,0,20).path("items"))overdue.add(item.path("id").asText());
            assertEquals(Set.of("rel-"+a.get("current"),"rel-"+a.get("previous")),overdue);
            assertEquals(2,r.summary(f).path("metrics").path("reliefOverdue").asInt(),"La tarjeta cuenta lo mismo que su lista");
            f.type="RELIEF";
            Set<String> listed=new HashSet<>();
            for(var item:r.export(f,0,100))listed.add(item.path("data").path("assignmentId").asText());
            assertEquals(Set.of(a.get("current").toString(),a.get("previous").toString(),a.get("next").toString()),listed);

            // Los anteriores siguen en el período por fechas.
            var week=filters();
            week.dateFrom=now.minusSeconds(7*86400L).atZone(CountryZone.DEFAULT_ZONE).toLocalDate().toString();
            week.dateTo=now.atZone(CountryZone.DEFAULT_ZONE).toLocalDate().toString();
            assertEquals(4,r.summary(week).path("metrics").path("reliefOverdue").asInt());
        });
    }

    /**
     * La ventana empieza justo a la hora T del turno anterior y la bandeja fecha el relevo por su inicio (desde T−59): el de ese turno
     * iniciado minutos antes no se pierde. Tampoco la cobertura de un turno largo que empezó antes de la ventana y sigue abierto.
     */
    @Test void operativeViewKeepsReliefsStartedJustBeforeTheWindowAndOpenCoverage(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();
            sql("create temp table assignment_plan on commit drop as select * from public.assignment_plan with no data");
            sql("create temp table assignment_publication on commit drop as select * from public.assignment_publication with no data");
            UUID published=UUID.randomUUID();
            sql("insert into assignment_plan(id,instance_country_id,company_id,status) values (?1,?2,?3,'PUBLISHED')",published,tenant,company);
            Instant now=Instant.now(),start=now.minusSeconds(15*3600L),end=now.plusSeconds(9*3600L);
            record Case(Instant shift,Instant started,Instant sent){}
            Map<String,Case> cases=new LinkedHashMap<>();
            cases.put("unsent",new Case(start,start.minusSeconds(600),null));
            cases.put("late",new Case(start,start.minusSeconds(480),start.plusSeconds(300)));
            cases.put("onTime",new Case(start,start.minusSeconds(900),start.minusSeconds(300)));
            cases.put("olderShift",new Case(start.minusSeconds(12*3600L),start.minusSeconds(12*3600L+600),null));
            Map<String,String> ids=new LinkedHashMap<>();
            cases.forEach((name,c)->{
                UUID sh=UUID.randomUUID(),assignment=UUID.randomUUID(),started=UUID.randomUUID(),sent=UUID.randomUUID();
                sql("insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at) values (?1,?2,?3,?4,?5)",sh,tenant,post,c.shift(),c.shift().plusSeconds(12*3600L));
                sql("insert into operational_assignment(id,instance_country_id,shift_occurrence_id,assignment_plan_id,employee_id,status) values (?1,?2,?3,?4,?5,'ASSIGNED')",assignment,tenant,sh,published,employee);
                sql("""
                    insert into operator_relief_start(id,instance_country_id,assignment_id,post_id,shift_occurrence_id,employee_id,username,device_id,batch_id,correlation_id,started_at,received_at,payload_json)
                    values (?1,?2,?3,?4,?5,?6,'agente','test',?7,?8,?9,now(),'{}')
                    """,started,tenant,assignment,post,sh,employee,UUID.randomUUID(),UUID.randomUUID(),c.started());
                ids.put(name,"relief-"+started);
                if(c.sent()!=null){
                    sql("insert into relief_event(id,instance_country_id,post_id,executed_at) values (?1,?2,?3,?4)",sent,tenant,post,c.sent());
                    sql("insert into operator_relief_submission(id,instance_country_id,assignment_id,employee_id,received_at,username,context_json) values (?1,?2,?3,?4,?5,'agente','{}')",sent,tenant,assignment,employee,c.sent());
                    ids.put(name,"relief-"+sent);
                }
            });
            var r=resource(Set.of(company));r.consoleWindow=window(start,end);
            var f=new ConsignmentExecutionResource.Filters();f.operative=true;f.type="RELIEF";
            Set<String> listed=new HashSet<>();
            for(var item:r.list(f,0,20).path("items"))listed.add("relief-"+item.path("data").path("reliefId").asText());
            assertEquals(Set.of(ids.get("unsent"),ids.get("late")),listed);
            assertEquals(1,r.summary(f).path("metrics").path("reliefOverdue").asInt(),"La tarjeta cuenta el que no se envió, y la lista lo trae");
            f.status="OVERDUE";assertEquals(1,r.list(f,0,20).path("total").asInt());
            f.status="ALL";f.management="No efectuado";assertEquals(1,r.list(f,0,20).path("total").asInt());

            // Turno de 24 h sin agente: empezó antes de la ventana y sigue abierto.
            Instant longStart=start.minusSeconds(2*3600L);
            sql("insert into assignment_plan(id,instance_country_id,company_id,status,week_start) values (?1,?2,?3,'PUBLISHED',(date_trunc('week',cast(?4 as timestamptz) at time zone 'America/Guayaquil'))::date)",UUID.randomUUID(),tenant,company,longStart);
            sql("insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at,required) values (?1,?2,?3,?4,?5,true)",UUID.randomUUID(),tenant,post,longStart,longStart.plusSeconds(24*3600L));
            var all=new ConsignmentExecutionResource.Filters();all.operative=true;
            int coverage=0;
            for(var item:r.cardDetail("CRITICAL",all,0,100).path("items"))if("COBERTURA".equals(item.path("kind").asText()))coverage++;
            assertEquals(1,coverage,"La cobertura pendiente de un turno abierto no sale por antigüedad");
        });
    }

    /** El índice liviano debe tener exactamente las mismas filas y columnas de filtro que la vista V187. */
    /** Inicio de relevo de la asignación dada (las del fixture no tienen asignación; el test la fija donde la necesita). */
    void reliefStart(UUID id,UUID assignment,String startedAt){
        sql("""
            insert into operator_relief_start(id,instance_country_id,assignment_id,post_id,shift_occurrence_id,employee_id,username,
              device_id,batch_id,correlation_id,started_at,received_at,payload_json)
            values (?1,?2,?3,?4,?5,?6,'agente','test',?7,?8,cast(?9 as timestamptz),now(),'{}')
            """,id,tenant,assignment,post,shift,employee,UUID.randomUUID(),UUID.randomUUID(),startedAt);
    }

    @Test void lightIndexMatchesInboxViewRowForRow(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();
            // Un relevo solo iniciado y otro iniciado y completado: ambas ramas del relevo quedan cubiertas.
            UUID linked=UUID.randomUUID();
            reliefStart(UUID.randomUUID(),UUID.randomUUID(),"2026-11-25 06:00-05");
            reliefStart(UUID.randomUUID(),linked,"2026-11-25 05:00-05");
            sql("update operator_relief_submission set assignment_id=?1 where id=md5('relief-2')::uuid",linked);
            // El estado de ejecución de una patrulla terminada es COMPLETED, con independencia del resultado.
            String columns="id,instance_country_id,company_id,post_id,type,code,name,started_at,client,company,city,point,post,responsible";
            for(String[] pair:List.of(new String[]{"consignment_execution_inbox",ConsignmentExecutionResource.INDEX_SQL},
                                      new String[]{ConsignmentExecutionResource.INDEX_SQL,"consignment_execution_inbox"})){
                Number diff=(Number)em.createNativeQuery("select count(*) from (select "+columns+" from "+pair[0]
                    +" except all select "+columns+" from "+pair[1]+") d").getSingleResult();
                assertEquals(0,diff.longValue());
            }
            assertEquals(566L,((Number)em.createNativeQuery("select count(*) from "+ConsignmentExecutionResource.INDEX_SQL).getSingleResult()).longValue());
        });
    }

    @Test void coordinationReliefsAppearInInboxAndRespectCompanyScope(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));var f=filters();f.type="RELIEF";
            UUID coordinationPost=UUID.randomUUID(),monitorPost=UUID.randomUUID(),monitorShift=UUID.randomUUID();
            UUID finished=UUID.randomUUID(),started=UUID.randomUUID();
            sql("insert into coordination_post(id,instance_country_id,company_id,name,post_type) values (?1,?2,?3,'Supervisión Norte','SUPERVISION')",
                coordinationPost,tenant,company);
            sql("insert into coordination_post(id,instance_country_id,company_id,name,post_type) values (?1,?2,?3,'Monitoreo Central','MONITORING')",
                monitorPost,tenant,company);
            sql("insert into shift_occurrence(id,instance_country_id,coordination_post_id) values (?1,?2,?3)",monitorShift,tenant,monitorPost);
            sql("insert into relief_event(id,instance_country_id,coordination_post_id,executed_at) values (?1,?2,?3,'2026-11-25 08:00-05')",
                finished,tenant,coordinationPost);
            sql("insert into operator_relief_submission(id,instance_country_id,employee_id,received_at,username,context_json) values (?1,?2,?3,'2026-11-25 08:01-05','supervisor','{}')",
                finished,tenant,employee);
            sql("insert into operator_relief_start(id,instance_country_id,assignment_id,coordination_post_id,shift_occurrence_id,employee_id,username,device_id,batch_id,correlation_id,started_at,received_at,payload_json) values (?1,?2,?3,?4,?5,?6,'supervisor','test',?7,?8,'2026-11-25 09:00-05',now(),'{}')",
                started,tenant,UUID.randomUUID(),monitorPost,monitorShift,employee,UUID.randomUUID(),UUID.randomUUID());
            f.query="Coordinación";
            var page=r.list(f,0,100);
            assertEquals(2,page.path("total").asInt());
            assertEquals("Monitoreo Central",page.path("items").get(0).path("data").path("postName").asText());
            assertEquals("Supervisión Norte",page.path("items").get(1).path("data").path("postName").asText());
            assertEquals(0,resource(Set.of(otherCompany)).list(f,0,20).path("total").asInt());

            // CS01: Puestos con registros cuenta los puestos de coordinación y su detalle los lista (mismo total).
            var posts=filters();posts.query="Coordinación";
            assertEquals(2,r.summary(posts).path("postsWithRecords").asInt());
            var detail=r.cardDetail("POSTS",posts,0,20);
            assertEquals(2,detail.path("total").asInt(),"El detalle no puede perder los puestos de coordinación");
            assertEquals(2,detail.path("items").size());
        });
    }

    /** RELIEF_STARTED sin relevo completo: "En curso" con la hora de inicio; al llegar el relevo de esa asignación, se completa. */
    @Test void startedReliefIsInProgressUntilTheSubmissionOfItsAssignmentArrives(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));
            UUID start=UUID.randomUUID(),assignment=UUID.randomUUID();
            reliefStart(start,assignment,"2026-11-25 06:00-05");
            var f=filters();f.type="RELIEF";f.status="IN_PROGRESS";
            var page=r.list(f,0,5);
            assertEquals(1,page.path("total").asInt());
            var data=page.path("items").get(0).path("data");
            assertEquals("RELIEF",page.path("items").get(0).path("source").asText());
            assertEquals(start.toString(),data.path("reliefId").asText());
            assertTrue(data.path("receivedAt").isNull());
            assertFalse(data.path("startedAt").isNull());
            assertEquals("Agente",data.path("incomingEmployeeName").asText());
            assertEquals(1,r.summary("2026-11-25","2026-11-25").path("metrics").path("reliefRunning").asInt());
            assertEquals("RELIEF",r.detail("relief-"+start).path("source").asText());

            // El relevo completo de la misma asignación (aquí con otro id) reemplaza la fila "En curso".
            sql("update operator_relief_submission set assignment_id=?1 where id=md5('relief-7')::uuid",assignment);
            assertEquals(0,r.list(f,0,5).path("total").asInt());
            assertEquals(0,r.summary("2026-11-25","2026-11-25").path("metrics").path("reliefRunning").asInt());
            f.status="COMPLETED";
            List<String> withStart=new ArrayList<>();
            // hasNonNull: el cierre de puesto no trae startedAt y los relevos sin inicio lo traen en null.
            for(var item:r.export(f,0,10000))if(item.path("data").hasNonNull("startedAt"))withStart.add(item.path("data").path("reliefId").asText());
            assertEquals(1,withStart.size());
            // La fecha del relevo completo pasa a ser la del inicio (06:00), así que es el más antiguo del día entre los relevos.
            var all=r.export(f,0,10000);
            assertEquals(withStart.getFirst(),all.get(all.size()-2).path("data").path("reliefId").asText(),"Solo el cierre de las 00:00 queda después");
        });
    }

    /**
     * Relevos vencidos (CS03): turno con Agente y plan publicado cuya hora de inicio (T) ya pasó sin relevo registrado,
     * iniciado o no en el teléfono. Antes de T (por ejemplo a T−5) no vence aunque el relevo esté iniciado: es "En curso";
     * desde T el iniciado figura "Vencido" en el listado, el filtro y el detalle.
     */
    @Test void overdueReliefsAreTheConsoleUnregisteredReliefs(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();
            sql("create temp table assignment_plan on commit drop as select * from public.assignment_plan with no data");
            var r=resource(Set.of(company));
            var reliefs=new ConsignmentReliefResource();reliefs.em=em;reliefs.mapper=mapper;reliefs.tenant=r.tenant;
            reliefs.scope=new OperationalScopeService(){@Override public Set<UUID> allowedCompanyIdsForCompanyRoles(){return Set.of(company);}};
            UUID plan=UUID.randomUUID(),draft=UUID.randomUUID();
            sql("insert into assignment_plan(id,instance_country_id,company_id,status) values (?1,?2,?3,'PUBLISHED'),(?4,?2,?3,'DRAFT')",plan,tenant,company,draft);
            // Turno → asignación con Agente. Minutos desde el inicio del turno: −5 (empieza en 5 min, a tiempo) y 1, 180 (vencidos).
            Map<String,UUID> a=new LinkedHashMap<>();
            for(String[] spec:new String[][]{{"onTime","-5","ASSIGNED"},{"lateStarted","1","ASSIGNED"},{"neverStarted","180","ASSIGNED"},
                                             {"removed","180","REMOVED"},{"draftPlan","180","ASSIGNED"},{"finished","180","ASSIGNED"}}){
                UUID sh=UUID.randomUUID(),id=UUID.randomUUID();a.put(spec[0],id);
                // Turno de 12 horas: la regla de Relevo no registrado exige que el turno termine después de asignar al agente.
                sql("insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at) values (?1,?2,?3,now()-make_interval(mins=>?4),now()-make_interval(mins=>?4)+interval '12 hours')",sh,tenant,post,Integer.parseInt(spec[1]));
                sql("insert into operational_assignment(id,instance_country_id,shift_occurrence_id,assignment_plan_id,employee_id,status) values (?1,?2,?3,?4,?5,?6)",
                    id,tenant,sh,spec[0].equals("draftPlan")?draft:plan,employee,spec[2]);
            }
            sql("update operator_relief_submission set assignment_id=?1 where id=md5('relief-4')::uuid",a.get("finished"));
            UUID onTime=UUID.randomUUID(),late=UUID.randomUUID();
            reliefStart(onTime,a.get("onTime"),Instant.now().toString());
            reliefStart(late,a.get("lateStarted"),Instant.now().toString());
            sql("update operator_relief_start st set shift_occurrence_id=x.shift_occurrence_id from operational_assignment x where x.id=st.assignment_id");
            String today=java.time.LocalDate.now(CountryZone.DEFAULT_ZONE).toString();
            String yesterday=java.time.LocalDate.now(CountryZone.DEFAULT_ZONE).minusDays(1).toString();
            var metrics=r.summary(yesterday,today).path("metrics");
            assertEquals(1,metrics.path("reliefRunning").asInt());
            assertEquals(2,metrics.path("reliefOverdue").asInt(),"El iniciado 1 min después de T y el nunca iniciado");
            // El detalle dice el tramo como Consola: a T+1 «Tardío»; a T+180 (pasado T+120) «No efectuado». Los dos suman.
            var dates=filters();dates.dateFrom=yesterday;dates.dateTo=today;
            Map<String,String> tramo=new HashMap<>();
            for(var item:r.cardDetail("RELIEF_OVERDUE",dates,0,20).path("items"))tramo.put(item.path("id").asText(),item.path("detail").asText());
            assertEquals(2,tramo.size());
            assertTrue(tramo.get("rel-"+a.get("lateStarted")).contains(": Tardío,"),tramo.toString());
            assertTrue(tramo.get("rel-"+a.get("neverStarted")).contains(": No efectuado,"),tramo.toString());
            assertEquals(0,resource(Set.of(otherCompany)).summary(yesterday,today).path("metrics").path("reliefOverdue").asInt());
            assertEquals(0,r.summary("2026-01-01","2026-01-02").path("metrics").path("reliefOverdue").asInt(),"Fuera del período del turno");
            var f=filters();f.dateFrom=yesterday;f.dateTo=today;f.type="RELIEF";f.status="OVERDUE";
            var page=r.list(f,0,5);
            assertEquals(1,page.path("total").asInt(),"En el listado solo está el que el teléfono inició");
            assertEquals(late.toString(),page.path("items").get(0).path("data").path("reliefId").asText());
            assertEquals("OVERDUE",page.path("items").get(0).path("data").path("status").asText());
            f.status="IN_PROGRESS";
            assertEquals("IN_PROGRESS",r.list(f,0,5).path("items").get(0).path("data").path("status").asText());
            try{
                assertEquals("OVERDUE",reliefs.detail(late).path("status").asText());
                assertEquals("IN_PROGRESS",reliefs.detail(onTime).path("status").asText());
            }catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new RuntimeException(e);}
            // Al registrarse el relevo deja de estar vencido.
            sql("update operator_relief_submission set assignment_id=?1 where id=md5('relief-3')::uuid",a.get("lateStarted"));
            assertEquals(1,r.summary(yesterday,today).path("metrics").path("reliefOverdue").asInt());
        });
    }

    /** Lo normal: el RELIEF_SUBMITTED usa el mismo id del inicio. Un solo relevo, COMPLETED, con la hora del inicio. */
    @Test void submissionWithTheStartIdIsOneCompletedReliefWithTheStartTime(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));
            UUID assignment=UUID.randomUUID();
            UUID shared=(UUID)em.createNativeQuery("select md5('relief-9')::uuid").getSingleResult();
            reliefStart(shared,assignment,"2026-11-25 06:00-05");
            sql("update operator_relief_submission set assignment_id=?1 where id=?2",assignment,shared);
            var f=filters();f.type="RELIEF";f.query="REL-"+shared.toString().substring(0,8).toUpperCase();
            var page=r.list(f,0,5);
            assertEquals(1,page.path("total").asInt());
            var item=page.path("items").get(0);
            assertEquals("relief-"+shared,"relief-"+item.path("data").path("reliefId").asText());
            assertEquals(Instant.parse("2026-11-25T11:00:00Z"),Instant.parse(item.path("data").path("startedAt").asText()));
            assertFalse(item.path("data").path("receivedAt").isNull());
            f.query="";f.status="IN_PROGRESS";assertEquals(0,r.list(f,0,5).path("total").asInt());
            assertEquals(1,((Number)em.createNativeQuery("select count(*) from consignment_execution_inbox where id=?1")
                .setParameter(1,"relief-"+shared).getSingleResult()).intValue());
        });
    }

    /** Detalle de un relevo solo iniciado: sin fotos, inventario ni evento; 404 cuando ya tiene relevo completo o no existe. */
    @Test void reliefDetailWorksForAStartedOnlyRelief(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();
            var reliefs=new ConsignmentReliefResource();reliefs.em=em;reliefs.mapper=mapper;
            reliefs.tenant=new TenantContext(){@Override public UUID instanceCountryId(){return tenant;}};
            reliefs.scope=new OperationalScopeService(){@Override public Set<UUID> allowedCompanyIdsForCompanyRoles(){return Set.of(company);}};
            UUID start=UUID.randomUUID(),assignment=UUID.randomUUID();
            reliefStart(start,assignment,"2026-11-25 06:00-05");
            try{
                var detail=reliefs.detail(start);
                assertEquals("IN_PROGRESS",detail.path("status").asText());
                assertTrue(detail.path("receivedAt").isNull());
                assertEquals(Instant.parse("2026-11-25T11:00:00Z").toString(),detail.path("startedAt").asText());
                assertEquals(0,detail.path("photoCount").asInt());
                assertEquals(0,detail.path("inventoryReport").path("items").size());
                assertEquals("Agente",detail.path("incomingEmployeeName").asText());
                sql("update operator_relief_submission set assignment_id=?1 where id=md5('relief-8')::uuid",assignment);
                assertThrows(NotFoundException.class,()->reliefs.detail(start));
                assertThrows(NotFoundException.class,()->reliefs.detail(UUID.randomUUID()));
            }catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new RuntimeException(e);}
        });
    }

    /** La Consola decide hito por hito con este detalle: cada captura lleva su ejecución, su revisión y las fotos que se enviaron a VISINT. */
    @Test void patrolDetailCarriesTheReviewAndTheStandardImagesSentToVisint(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));
            sql("create temp table visual_review_standard on commit drop as select * from public.visual_review_standard with no data");
            sql("create temp table standard_reference_image on commit drop as select * from public.standard_reference_image with no data");
            String patrolId=(String)em.createNativeQuery("select 'patrol-execution-'||id from patrol_execution where started_at>='2026-11-25 00:00-05'").getSingleResult();
            UUID execution=UUID.fromString(patrolId.substring("patrol-execution-".length()));
            UUID reviewed=UUID.randomUUID(),plain=UUID.randomUUID(),current=UUID.randomUUID();
            sql("insert into patrol_checkpoint(id,instance_country_id,patrol_definition_id,sequence_no,name) values (?1,?3,?4,1,'Garita'),(?2,?3,?4,2,'Bodega')",reviewed,plain,tenant,patrol);
            sql("insert into standard_reference_image(id,instance_country_id,target_type,target_id,position) values (?1,?2,'PATROL_CHECKPOINT',?3,1)",current,tenant,reviewed);
            UUID first=UUID.randomUUID(),second=UUID.randomUUID(),unreviewed=UUID.randomUUID(),failed=UUID.randomUUID(),last=UUID.randomUUID();
            for(Object[] x:new Object[][]{{first,reviewed,1},{second,reviewed,2},{unreviewed,plain,1}})
                sql("insert into task_execution(id,instance_country_id,patrol_execution_id,target_type,target_id,capture_no,executed_at) values (?1,?2,?3,'PATROL_CHECKPOINT',?4,?5,'2026-11-25 12:05-05')",
                    x[0],tenant,execution,x[1],x[2]);
            sql("insert into visual_review(id,instance_country_id,task_execution_id,status) values (?1,?3,?4,'FAILED'),(?2,?3,?5,'FAILED')",failed,last,tenant,first,second);
            UUID sentA=UUID.randomUUID(),sentB=UUID.randomUUID();
            sql("insert into visual_review_standard(id,review_id,position,standard_image_id) values (?1,?3,2,?5),(?2,?3,1,?4)",UUID.randomUUID(),UUID.randomUUID(),last,sentA,sentB);

            var checkpoints=r.detail(patrolId).path("data").path("checkpointReviews");
            assertEquals(2,checkpoints.size());
            assertEquals(current.toString(),checkpoints.get(0).path("referenceId").asText(),"Consignas sigue con la foto estándar vigente");
            var captures=checkpoints.get(0).path("captures");
            assertEquals(List.of(first.toString(),second.toString()),List.of(captures.get(0).path("executionId").asText(),captures.get(1).path("executionId").asText()));
            assertEquals(last.toString(),captures.get(1).path("reviewId").asText());
            assertEquals(List.of(sentA.toString(),sentB.toString()),mapper.convertValue(captures.get(1).path("referenceIds"),List.class),"en el orden en que se enviaron");
            assertTrue(captures.get(0).path("referenceIds").isNull());
            var bodega=checkpoints.get(1).path("captures");
            assertEquals(1,bodega.size());
            assertTrue(bodega.get(0).path("reviewId").isNull(),"sin revisión de VISINT no hay nada que decidir");
        });
    }

    /** El resultado INCOMPLETA no debe convertir una patrulla ya finalizada en ejecución faltante. */
    @Test void patrolIncompleteIsCompletedAndFilterableWhileOtherStatusesMatchTheView(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));
            // Solo la patrulla del 25/11 (la del 24/11 sigue EN_CURSO).
            sql("update patrol_execution set result='INCOMPLETA',finished_at=started_at+interval '1 hour' where started_at>='2026-11-25 00:00-05'");
            var f=filters();f.type="PATROL";f.status="COMPLETED";
            var page=r.list(f,0,20);
            assertEquals(1,page.path("total").asInt());
            assertEquals("PATROL",page.path("items").get(0).path("source").asText());
            assertEquals("INCOMPLETA",page.path("items").get(0).path("data").path("result").asText());
            f.status="MISSING";assertEquals(0,r.list(f,0,20).path("total").asInt());
            f.status="IN_PROGRESS";f.dateFrom="2026-11-24";assertEquals(1,r.list(f,0,20).path("total").asInt());
            // La ejecución cerrada sigue COMPLETED aunque su resultado operativo cambie.
            sql("update patrol_execution set result='NO_EJECUTADA' where started_at>='2026-11-25 00:00-05'");
            f.status="COMPLETED";assertEquals(1,r.list(f,0,20).path("total").asInt());
            f.status="MISSING";assertEquals(0,r.list(f,0,20).path("total").asInt());
            sql("update patrol_execution set result='INCOMPLETA' where started_at>='2026-11-25 00:00-05'");
            Number diff=(Number)em.createNativeQuery("""
                select count(*) from consignment_execution_inbox v join """+ConsignmentExecutionResource.INDEX_SQL+"""
                on inbox_index.id=v.id
                where inbox_index.status is distinct from v.status
                """).getSingleResult();
            assertEquals(0,diff.longValue());
        });
    }

    String management(String id){
        List<?> rows=em.createNativeQuery("select management from "+ConsignmentExecutionResource.MANAGED_INDEX_SQL+" where id=?1").setParameter(1,id).getResultList();
        return rows.isEmpty()?null:(String)rows.getFirst();
    }
    /** Agrega al inventario del relevo un activo recibido en esa condición. */
    void inventory(String relief,String condition,String observation){
        UUID report=UUID.randomUUID();
        sql("insert into inventory_report(id,instance_country_id,relief_event_id) values (?1,?2,md5(?3)::uuid)",report,tenant,relief);
        sql("insert into inventory_report_item(id,instance_country_id,report_id,asset_code,asset_description,observed_condition,observation) values (?1,?2,?3,'ACT-1','Radio',?4,cast(?5 as text))",
            UUID.randomUUID(),tenant,report,condition,observation);
    }
    Map<String,Integer> managementCounts(ConsignmentExecutionResource r,ConsignmentExecutionResource.Filters f){
        Map<String,Integer> counts=new TreeMap<>();
        for(var item:r.export(f,0,10000))counts.merge(item.path("data").path("management").asText(),1,Integer::sum);
        return counts;
    }

    /** Estado de ejecución con los nombres de la pizarra, con las reglas de la Consola; filtra, viaja en el listado y en el detalle. */
    @Test void executionStateUsesTheConsoleTrayNames(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));var f=filters();
            // Propuesta por revisar: Pendiente. Cumplida, relevos y cierre sin observación: Efectuado. Patrulla sin cerrar: En curso.
            assertEquals(Map.of("Pendiente",1,"Efectuado",562,"En curso",1),managementCounts(r,f));

            // El texto libre no cambia el estado: comentario de la consigna, observaciones del cierre ni activo «Con novedad».
            sql("update consignment_compliance set comment='Puerta abierta'");
            sql("update operator_post_closure set observations='Lluvia'");
            inventory("relief-1","GOOD",null);inventory("relief-4","WITH_ISSUE","Auto sucio");
            assertEquals(Map.of("Pendiente",1,"Efectuado",562,"En curso",1),managementCounts(r,f));

            // «(con obs)»: relevo con un activo dañado o no encontrado.
            inventory("relief-1","DAMAGED","Falta radio");inventory("relief-5","MISSING","No está");
            f.management="Efectuado (con obs)";
            var withObs=r.list(f,0,20);
            assertEquals(2,withObs.path("total").asInt());
            for(var item:withObs.path("items"))assertEquals("Efectuado (con obs)",item.path("data").path("management").asText());
            UUID reliefWithObs=(UUID)em.createNativeQuery("select md5('relief-1')::uuid").getSingleResult();
            assertEquals("Efectuado (con obs)",r.detail("relief-"+reliefWithObs).path("data").path("management").asText());

            // Relevo enviado tarde (después de T−10): «Efectuado (con obs)», como la observación automática de la Consola; a tiempo, Efectuado.
            UUID lateShift=UUID.randomUUID(),onTimeShift=UUID.randomUUID(),lateAssignment=UUID.randomUUID(),onTimeAssignment=UUID.randomUUID();
            sql("insert into shift_occurrence(id,instance_country_id,post_id,starts_at) values (?1,?3,?4,'2026-11-25 06:00-05'),(?2,?3,?4,'2026-11-25 13:00-05')",lateShift,onTimeShift,tenant,post);
            sql("insert into operational_assignment(id,instance_country_id,shift_occurrence_id) values (?1,?3,?4),(?2,?3,?5)",lateAssignment,onTimeAssignment,tenant,lateShift,onTimeShift);
            sql("update operator_relief_submission set assignment_id=?1 where id=md5('relief-2')::uuid",lateAssignment);
            sql("update operator_relief_submission set assignment_id=?1 where id=md5('relief-3')::uuid",onTimeAssignment);
            assertEquals("Efectuado (con obs)",management((String)em.createNativeQuery("select 'relief-'||md5('relief-2')::uuid").getSingleResult()));
            assertEquals("Efectuado",management((String)em.createNativeQuery("select 'relief-'||md5('relief-3')::uuid").getSingleResult()));

            // Relevo iniciado y no enviado: En curso antes de T; Tardío de T a T+120; No efectuado después.
            for(String[] spec:new String[][]{{"-30","En curso"},{"1","Tardío"},{"180","No efectuado"}}){
                UUID sh=UUID.randomUUID(),start=UUID.randomUUID(),assignment=UUID.randomUUID();
                sql("insert into shift_occurrence(id,instance_country_id,post_id,starts_at) values (?1,?2,?3,now()-make_interval(mins=>?4))",sh,tenant,post,Integer.parseInt(spec[0]));
                sql("""
                    insert into operator_relief_start(id,instance_country_id,assignment_id,post_id,shift_occurrence_id,employee_id,username,device_id,batch_id,correlation_id,started_at,received_at,payload_json)
                    values (?1,?2,?3,?4,?5,?6,'agente','test',?7,?8,now(),now(),'{}')
                    """,start,tenant,assignment,post,sh,employee,UUID.randomUUID(),UUID.randomUUID());
                assertEquals(spec[1],management("relief-"+start),"Relevo iniciado a T"+spec[0]);
            }

            // Patrulla: Efectuado, Efectuado parcialmente (con hitos), No efectuado (omitida o no ejecutada) y «(con obs)».
            String patrolId=(String)em.createNativeQuery("select 'patrol-execution-'||id from patrol_execution where started_at>='2026-11-25 00:00-05'").getSingleResult();
            UUID patrolExecution=UUID.fromString(patrolId.substring("patrol-execution-".length()));
            sql("update patrol_execution set result='COMPLETA',finished_at=started_at+interval '1 hour' where id=?1",patrolExecution);
            assertEquals("Efectuado",management(patrolId));
            sql("update patrol_execution set result='INCOMPLETA' where id=?1",patrolExecution);
            sql("update patrol_definition set schedule_type='PROGRAMMED'");
            assertEquals("No efectuado",management(patrolId),"Cerrada sin ningún hito: patrulla omitida");
            sql("insert into patrol_checkpoint_execution(id,instance_country_id,patrol_execution_id) values (?1,?2,?3)",UUID.randomUUID(),tenant,patrolExecution);
            assertEquals("Efectuado parcialmente",management(patrolId));
            sql("insert into task_execution(id,instance_country_id,patrol_execution_id,observation) values (?1,?2,?3,'Cerca rota')",UUID.randomUUID(),tenant,patrolExecution);
            assertEquals("Efectuado parcialmente",management(patrolId),"El texto del Agente en un hito no cambia el estado");
            sql("insert into visual_review(id,instance_country_id,task_execution_id,status) select ?1,instance_country_id,id,'PASSED' from task_execution where patrol_execution_id=?2",UUID.randomUUID(),patrolExecution);
            assertEquals("Efectuado parcialmente",management(patrolId));
            sql("update visual_review set status='FAILED'");
            assertEquals("Efectuado parcialmente (con obs)",management(patrolId),"Foto rechazada por VISINT");
            sql("update patrol_execution set result='NO_EJECUTADA' where id=?1",patrolExecution);
            assertEquals("No efectuado",management(patrolId));

            // El estado interno no cambia: la patrulla cerrada sigue COMPLETED y el resumen cuenta igual.
            f.management="No efectuado";f.type="PATROL";
            var missing=r.list(f,0,20);
            assertEquals(1,missing.path("total").asInt());
            assertEquals("COMPLETED",((Object[])em.createNativeQuery("select status,management from "+ConsignmentExecutionResource.MANAGED_INDEX_SQL+" where id=?1")
                .setParameter(1,patrolId).getSingleResult())[0]);
            f.management="Estado inventado";
            assertThrows(BadRequestException.class,()->r.list(f,0,20));

            // Sin filtro de estado, el conteo y la página usan el índice sin esa columna: no calculan el relevo tardío ni las
            // observaciones de todo el rango. Postgres no descarta columnas sin usar de este UNION ALL (la variante con estado sí las arma).
            f.management="";assertSame(ConsignmentExecutionResource.TRAY_SQL,ConsignmentExecutionResource.index(f));
            for(String[] pair:new String[][]{{ConsignmentExecutionResource.INDEX_SQL,"false"},{ConsignmentExecutionResource.TRAY_SQL,"false"},
                                             {ConsignmentExecutionResource.MANAGED_INDEX_SQL,"true"}}){
                @SuppressWarnings("unchecked") List<Object> plan=em.createNativeQuery("explain (verbose) select count(*) from (select id,started_at,status from "
                    +pair[0]+" where instance_country_id=?1) x").setParameter(1,tenant).getResultList();
                String text=String.join("\n",plan.stream().map(String::valueOf).toList());
                assertEquals(Boolean.parseBoolean(pair[1]),text.contains("visual_review"),"Plan con o sin el estado de ejecución");
            }
        });
    }

    /**
     * Relevo programado: una sola fila por relevo que cambia de estado como en la Consola. Pendiente desde T−59, Tardío desde T−10,
     * No efectuado pasado T+120; al iniciarse la reemplaza el relevo iniciado. No cuenta en «Puestos con registros» ni sale en la API de clientes.
     */
    @Test void scheduledReliefIsOneRowThatChangesStateLikeTheConsole(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();
            sql("create temp table assignment_plan on commit drop as select * from public.assignment_plan with no data");
            sql("create temp table assignment_publication on commit drop as select * from public.assignment_publication with no data");
            var r=resource(Set.of(company));
            UUID plan=UUID.randomUUID(),emptyPost=UUID.randomUUID();
            sql("insert into assignment_plan(id,instance_country_id,company_id,status) values (?1,?2,?3,'PUBLISHED')",plan,tenant,company);
            sql("insert into post(id,instance_country_id,point_id,name) values (?1,?2,?3,'Puesto sin registros')",emptyPost,tenant,point);
            // Minutos hasta la hora de inicio (T): 120 (aún no se abre), 30 (Pendiente), 5 (Tardío, alerta T−10), −30 (Tardío), −180 (No efectuado).
            Map<String,UUID> a=new LinkedHashMap<>();
            for(String[] spec:new String[][]{{"closed","120"},{"pending","30"},{"alert","5"},{"late","-30"},{"missing","-180"},{"started","30"}}){
                UUID sh=UUID.randomUUID(),id=UUID.randomUUID();a.put(spec[0],id);
                sql("insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at) values (?1,?2,?3,now()+make_interval(mins=>?4),now()+make_interval(mins=>?4+480))",
                    sh,tenant,emptyPost,Integer.parseInt(spec[1]));
                sql("insert into operational_assignment(id,instance_country_id,shift_occurrence_id,assignment_plan_id,employee_id,status) values (?1,?2,?3,?4,?5,'ASSIGNED')",
                    id,tenant,sh,plan,employee);
            }
            String key=ConsignmentExecutionResource.SCHEDULED_RELIEF_PREFIX;
            assertNull(management(key+a.get("closed")),"Antes de T−59 todavía no se lista");
            assertEquals("Pendiente",management(key+a.get("pending")));
            assertEquals("Tardío",management(key+a.get("alert")));
            assertEquals("Tardío",management(key+a.get("late")));
            assertEquals("No efectuado",management(key+a.get("missing")));

            // Iniciado: la fila programada deja su lugar a la del relevo iniciado (En curso antes de T), sin duplicarse.
            UUID start=UUID.randomUUID(),startedShift=(UUID)em.createNativeQuery("select shift_occurrence_id from operational_assignment where id=?1")
                .setParameter(1,a.get("started")).getSingleResult();
            sql("""
                insert into operator_relief_start(id,instance_country_id,assignment_id,post_id,shift_occurrence_id,employee_id,username,device_id,batch_id,correlation_id,started_at,received_at,payload_json)
                values (?1,?2,?3,?4,?5,?6,'agente','test',?7,?8,now(),now(),'{}')
                """,start,tenant,a.get("started"),emptyPost,startedShift,employee,UUID.randomUUID(),UUID.randomUUID());
            assertNull(management(key+a.get("started")));
            assertEquals("En curso",management("relief-"+start));

            // En la bandeja: una fila por relevo, con su detalle (source SCHEDULED) y su estado interno.
            var day=java.time.LocalDate.now(CountryZone.DEFAULT_ZONE);
            var f=filters();f.dateFrom=day.minusDays(1).toString();f.dateTo=day.plusDays(1).toString();f.type="RELIEF";f.post="Puesto sin registros";
            // De T−10 a T ya es «Tardío» (como la alerta de la Consola), pero sigue PENDING: «Relevos vencidos» cuenta desde T.
            Map<String,Set<String>> states=new TreeMap<>();
            for(var item:r.export(f,0,100))states.computeIfAbsent(item.path("data").path("management").asText(),k->new TreeSet<>())
                .add(item.path("source").asText()+"/"+item.path("data").path("status").asText());
            assertEquals(Map.of("Pendiente",Set.of("SCHEDULED/PENDING"),"Tardío",Set.of("SCHEDULED/PENDING","SCHEDULED/OVERDUE"),
                "No efectuado",Set.of("SCHEDULED/MISSING"),"En curso",Set.of("RELIEF/IN_PROGRESS")),states);
            assertEquals(5,r.list(f,0,20).path("total").asInt(),"Pendiente, dos Tardío, No efectuado y el iniciado");
            f.management="Pendiente";
            var pending=r.list(f,0,20);
            assertEquals(1,pending.path("total").asInt());
            assertEquals(a.get("pending").toString(),pending.path("items").get(0).path("data").path("assignmentId").asText());
            // Mismo caso de la Consola (su Historial / Trazabilidad) antes y después de iniciarse: la asignación.
            assertEquals("execution:PRE:"+a.get("pending"),pending.path("items").get(0).path("data").path("caseId").asText());
            assertEquals("execution:REL:"+a.get("started"),r.detail("relief-"+start).path("data").path("caseId").asText());
            var detail=r.detail(key+a.get("pending"));
            assertEquals("SCHEDULED",detail.path("source").asText());
            assertEquals("Pendiente",detail.path("data").path("management").asText());
            assertEquals("Agente",detail.path("data").path("employeeName").asText());
            assertThrows(NotFoundException.class,()->resource(Set.of(otherCompany)).detail(key+a.get("pending")));
            assertThrows(NotFoundException.class,()->r.detail(key+a.get("started")),"Iniciado: su fila es la del relevo iniciado");

            // «Puestos con registros» no cuenta el puesto que solo tiene relevos programados; la API de clientes tampoco los ve.
            var posts=filters();posts.dateFrom=f.dateFrom;posts.dateTo=f.dateTo;posts.post="Puesto sin registros";
            assertEquals(1,r.summary(posts).path("postsWithRecords").asInt(),"Solo el relevo iniciado es un registro");
            assertEquals(0L,((Number)em.createNativeQuery("select count(*) from "+ConsignmentExecutionResource.INDEX_SQL+" where id like ?1")
                .setParameter(1,key+"%").getSingleResult()).longValue());
        });
    }

    /**
     * Como Incumplimientos de la Consola: la consigna ad hoc NO_CUMPLIDA y la patrulla omitida son «No efectuado» en Consignas,
     * solo si el turno tuvo relevo registrado. No están en la vista ni en la API de clientes.
     */
    @Test void missedConsignmentAndOmittedPatrolAreNotEffectedLikeTheConsole(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();
            for(String table:List.of("assignment_plan","assignment_publication","operator_shift_patrol_omission"))
                sql("create temp table "+table+" on commit drop as select * from public."+table+" with no data");
            var r=resource(Set.of(company));
            UUID plan=UUID.randomUUID(),sh=UUID.randomUUID(),relieved=UUID.randomUUID(),unrelieved=UUID.randomUUID();
            sql("insert into assignment_plan(id,instance_country_id,company_id,status) values (?1,?2,?3,'PUBLISHED')",plan,tenant,company);
            sql("insert into shift_occurrence(id,instance_country_id,post_id,starts_at,ends_at) values (?1,?2,?3,'2026-11-25 07:00-05','2026-11-25 19:00-05')",sh,tenant,post);
            for(UUID a:List.of(relieved,unrelieved))
                sql("insert into operational_assignment(id,instance_country_id,shift_occurrence_id,assignment_plan_id,employee_id,status) values (?1,?2,?3,?4,?5,'ASSIGNED')",
                    a,tenant,sh,plan,employee);
            sql("update operator_relief_submission set assignment_id=?1 where id=md5('relief-7')::uuid",relieved);
            Map<UUID,UUID> missed=new HashMap<>(),omitted=new HashMap<>();
            for(UUID a:List.of(relieved,unrelieved)){
                UUID cc=UUID.randomUUID(),om=UUID.randomUUID();missed.put(a,cc);omitted.put(a,om);
                sql("""
                    insert into consignment_compliance(id,instance_country_id,protocol_id,consignment_id,assignment_id,employee_id,username,result,comment,occurred_at,created_at,photo_count)
                    values (?1,?2,?3,?4,?5,?6,'agente','NO_CUMPLIDA','Portón abierto','2026-11-25 10:00-05','2026-11-25 10:01-05',0)
                    """,cc,tenant,protocol,consignment,a,employee);
                sql("""
                    insert into operator_shift_patrol_omission(id,instance_country_id,assignment_id,employee_id,patrol_definition_id,point_id,post_id,shift_id,window_start,window_end,created_at)
                    values (?1,?2,?3,?4,?5,?6,?7,?8,'2026-11-25 14:00-05','2026-11-25 15:00-05',now())
                    """,om,tenant,a,employee,patrol,point,post,sh);
            }
            var f=filters();f.management="No efectuado";
            f.type="ADHOC";
            var adhoc=r.list(f,0,20);
            assertEquals(1,adhoc.path("total").asInt(),"Solo la del turno con relevo");
            var consignment=adhoc.path("items").get(0);
            assertEquals("MISSED_CONSIGNMENT",consignment.path("source").asText());
            assertEquals(missed.get(relieved).toString(),consignment.path("data").path("id").asText());
            assertEquals("MISSING",consignment.path("data").path("status").asText());
            assertEquals("No efectuado",consignment.path("data").path("management").asText());
            assertEquals("Portón abierto",consignment.path("data").path("comment").asText());
            assertEquals("noncompliance:CONSIGNA:"+missed.get(relieved),consignment.path("data").path("caseId").asText());
            f.type="PATROL";
            var patrols=r.list(f,0,20);
            assertEquals(1,patrols.path("total").asInt());
            assertEquals("OMITTED_PATROL",patrols.path("items").get(0).path("source").asText());
            assertEquals(omitted.get(relieved).toString(),patrols.path("items").get(0).path("data").path("id").asText());
            assertEquals("Patrulla",patrols.path("items").get(0).path("data").path("name").asText());

            var detail=r.detail(ConsignmentExecutionResource.OMITTED_PATROL_PREFIX+omitted.get(relieved));
            assertEquals("No efectuado",detail.path("data").path("management").asText());
            assertEquals("noncompliance:PATRULLA:"+omitted.get(relieved),detail.path("data").path("caseId").asText());
            assertThrows(NotFoundException.class,()->r.detail(ConsignmentExecutionResource.MISSED_CONSIGNMENT_PREFIX+missed.get(unrelieved)));
            assertThrows(NotFoundException.class,()->resource(Set.of(otherCompany)).detail(ConsignmentExecutionResource.MISSED_CONSIGNMENT_PREFIX+missed.get(relieved)));
            assertEquals(0L,((Number)em.createNativeQuery("select count(*) from "+ConsignmentExecutionResource.INDEX_SQL+" where id like 'missed-%' or id like 'omitted-%'")
                .getSingleResult()).longValue(),"La API de clientes no cambia");
        });
    }

    /** Opción B: filtro y catálogo usan el nombre vigente del empleado; el detalle conserva el nombre guardado en el relevo. */
    @Test void reliefResponsibleFiltersByEmployeeSnapshotButDetailKeepsRecordedName(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));
            sql("update operator_relief_submission set context_json='{\"incomingEmployeeName\":\"Nombre al relevar\"}'");
            var f=filters();f.type="RELIEF";f.company="Visible";f.responsible="Agente";
            var page=r.list(f,0,5);
            // 560 relevos + 1 cierre de puesto (también tipo RELIEF), todos del empleado "Agente".
            assertEquals(561,page.path("total").asInt());
            assertEquals("RELIEF",page.path("items").get(0).path("source").asText());
            assertEquals("Nombre al relevar",page.path("items").get(0).path("data").path("incomingEmployeeName").asText());
            f.responsible="Nombre al relevar";assertEquals(0,r.list(f,0,5).path("total").asInt());
            var catalog=r.summary("2026-11-25","2026-11-25").path("catalog");
            List<String> responsibles=new ArrayList<>();catalog.forEach(e->responsibles.add(e.path("responsible").asText()));
            assertTrue(responsibles.contains("Agente"));assertFalse(responsibles.contains("Nombre al relevar"));
        });
    }

    /** El detalle se pide por bloques: exportar más filas que un bloque conserva orden y no repite ni pierde filas. */
    @Test void exportAcrossDetailChunksKeepsOrderWithoutGaps(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));var f=filters();
            assertTrue(564>ConsignmentExecutionResource.DETAIL_CHUNK);
            var all=r.export(f,0,10000);assertEquals(564,all.size());
            var tail=r.export(f,ConsignmentExecutionResource.DETAIL_CHUNK-10,30);assertEquals(30,tail.size());
            for(int i=0;i<30;i++)assertEquals(all.get(ConsignmentExecutionResource.DETAIL_CHUNK-10+i),tail.get(i));
            var last=r.list(f,5,100);assertEquals(64,last.path("items").size());
            for(int i=0;i<64;i++)assertEquals(all.get(500+i),last.path("items").get(i));
        });
    }

    @Test void validatesDatesEnumsAndPageAndReturnsEmptyWithoutScope(){
        var r=resource(Set.of());var f=filters();
        assertTrue(r.list(f,0,20).path("items").isEmpty());assertTrue(r.export(f,0,10000).isEmpty());
        assertThrows(BadRequestException.class,()->r.list(f,-1,20));assertThrows(BadRequestException.class,()->r.list(f,0,101));
        f.dateFrom="2026-11-26";assertThrows(BadRequestException.class,()->r.list(f,0,20));
        f.dateFrom="2025-11-24";assertThrows(BadRequestException.class,()->r.list(f,0,20));
        f.dateFrom="2025-11-25";assertEquals(Instant.parse("2025-11-25T05:00:00Z"),ConsignmentExecutionResource.predicate(f,CountryZone.DEFAULT_ZONE).parameters().get("from"));
        f.type="UNKNOWN";assertThrows(BadRequestException.class,()->r.list(f,0,20));
        f.type="ALL";f.dateFrom=null;assertThrows(BadRequestException.class,()->r.list(f,0,20));
    }

    @Test void fallsBackToReceiptAndConfirmationOnlyWhenExecutionIsMissing(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));var f=filters();
            sql("update relief_event set executed_at=null");
            assertEquals(4,r.list(f,0,20).path("total").asInt());
            sql("update consignment_compliance set executed_at=null");
            assertEquals(3,r.list(f,0,20).path("total").asInt());
            sql("update consignment_compliance set confirmed_at='2026-11-25 12:00-05'");
            assertEquals(4,r.list(f,0,20).path("total").asInt());
            f.dateFrom="2026-11-26";f.dateTo=f.dateFrom;
            assertEquals(560,r.list(f,0,20).path("total").asInt());
        });
    }

    @Test void httpContractRequiresInboxRoleAndValidatesInput(){
        String path="/api/consignments/executions";
        String admin="cns-admin-"+UUID.randomUUID(),client="cns-client-"+UUID.randomUUID();
        QuarkusTransaction.requiringNew().run(()->{
            String password=io.quarkus.elytron.security.common.BcryptUtil.bcryptHash(com.cajamarca.sgi.comando.operator.OperatorFixtures.PASSWORD);
            for(String user:List.of(admin,client))sql("""
                insert into app_user(id,username,password_hash,roles,display_name,instance_country_id,active)
                values (?1,?2,?3,?4,'Prueba Consignas',?5,true)
                """,UUID.randomUUID(),user,password,user.equals(admin)?"PRESIDENTE":"CLIENTE",tenant);
        });
        try{
        given().get(path).then().statusCode(401);
        as(client).get(path+"/summary").then().statusCode(403);
        as(admin).get(path).then().statusCode(400);
        as(admin).get(path+"?dateFrom=2026-11-25&dateTo=2026-11-25&size=1").then().statusCode(200)
            .body("page",is(0)).body("size",is(1)).body("total",greaterThanOrEqualTo(0)).body("items.size()",lessThanOrEqualTo(1));
        as(admin).get(path+"/summary").then().statusCode(200)
            .body("postsWithRecords",greaterThanOrEqualTo(0)).body("metrics.patrolRunning",greaterThanOrEqualTo(0));
        as(admin).get(path+"?operative=true&size=1").then().statusCode(200).body("total",greaterThanOrEqualTo(0));
        as(admin).get(path+"/summary?operative=true").then().statusCode(200)
            .body("operativeWindow.start",notNullValue()).body("operativeWindow.end",notNullValue()).body("operativeWindow.zone",notNullValue());
        as(admin).get(path+"/card/RELIEF_OVERDUE?operative=true").then().statusCode(200).body("total",greaterThanOrEqualTo(0));
        as(admin).get(path+"/export?dateFrom=2026-11-25&dateTo=2026-11-25&company=__absent_test_company__")
            .then().statusCode(200).body("size()",is(0));
        as(admin).get(path+"/item/absent-id").then().statusCode(404);
        }finally{QuarkusTransaction.requiringNew().run(()->sql("delete from app_user where username in (?1,?2)",admin,client));}
    }
}
