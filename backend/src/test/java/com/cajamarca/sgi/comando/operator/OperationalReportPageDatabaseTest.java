package com.cajamarca.sgi.comando.operator;

import com.cajamarca.sgi.comando.common.CountryZone;
import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.territory.OperationalScopeService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.ws.rs.BadRequestException;
import org.junit.jupiter.api.Test;
import java.time.ZoneId;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Novedades: indicadores aparte, catálogo por período, sin join de incidentes cuando no hay búsqueda y exportación por
 * cursor. Cada resultado se compara con la consulta anterior a estos cambios ({@link #OLD_FROM}), sobre tablas temporales.
 */
@QuarkusTest
class OperationalReportPageDatabaseTest {
    @Inject EntityManager em;
    @Inject ObjectMapper mapper;
    final UUID tenant=UUID.randomUUID(),company=UUID.randomUUID(),hidden=UUID.randomUUID();
    final UUID pointA=UUID.randomUUID(),pointB=UUID.randomUUID(),pointHidden=UUID.randomUUID(),postA=UUID.randomUUID(),postB=UUID.randomUUID();
    final UUID ana=UUID.randomUUID(),beto=UUID.randomUUID();

    /** FROM de la versión anterior: siempre con incidentes y sin separar alcance. */
    static final String OLD_FROM = """
          from operator_operational_report r join point p on p.id=r.point_id and p.instance_country_id=r.instance_country_id
          left join employee_operational_snapshot employee on employee.employee_id=r.employee_id and employee.instance_country_id=r.instance_country_id
          left join post po on po.id=r.post_id and po.instance_country_id=r.instance_country_id
          left join company co on co.id=p.company_id and co.instance_country_id=r.instance_country_id
          left join incident_notification incident on incident.operational_report_id=r.id and incident.instance_country_id=r.instance_country_id
          where r.instance_country_id=:tenant and p.company_id in (:companies)""";

    OperationalReportResource resource(Set<UUID> companies){
        TenantContext ctx=new TenantContext(){@Override public UUID instanceCountryId(){return tenant;}};
        var reports=new OperatorReportResource();reports.em=em;reports.mapper=mapper;reports.tenant=ctx;
        var r=new OperationalReportResource();r.reports=reports;r.em=em;r.tenant=ctx;
        r.scope=new OperationalScopeService(){@Override public Set<UUID> allowedCompanyIdsForCompanyRoles(){return companies;}};
        r.countryZone=new CountryZone(){@Override public ZoneId zone(){return ZoneId.of("America/Guayaquil");}};
        return r;
    }
    void sql(String sql,Object... args){
        var q=em.createNativeQuery(sql);for(int i=0;i<args.length;i++)q.setParameter(i+1,args[i]);q.executeUpdate();
    }

    /**
     * 45 novedades del 1 al 15 de noviembre (tres por día y cinco a la misma hora para probar el desempate por id),
     * tipos, estados y severidades variados, algunas con incidente, una sin ficha de empleado y otra fuera del alcance.
     */
    void fixtures(){
        for(String table:List.of("operator_operational_report","point","post","company","employee_operational_snapshot","incident_notification","evidence_object"))
            sql("create temp table "+table+" on commit drop as select * from public."+table+" with no data");
        sql("insert into company(id,instance_country_id,code,name) values (?1,?2,'VIS','Visible'),(?3,?2,'HID','Oculta')",company,tenant,hidden);
        sql("insert into point(id,instance_country_id,company_id,name,client_name,city) values (?1,?4,?5,'Punto A','Cliente 1','Guayaquil'),(?2,?4,?5,'Punto B','Cliente 2','Quito'),(?3,?4,?6,'Punto Oculto','Cliente 3','Cuenca')",
            pointA,pointB,pointHidden,tenant,company,hidden);
        sql("insert into post(id,instance_country_id,point_id,name) values (?1,?3,?4,'Puesto A'),(?2,?3,?5,'Puesto B')",postA,postB,tenant,pointA,pointB);
        sql("insert into employee_operational_snapshot(employee_id,instance_country_id,full_name) values (?1,?3,'Ana Pérez'),(?2,?3,'Beto Ruiz')",ana,beto,tenant);
        sql("""
            insert into operator_operational_report(id,instance_country_id,username,point_id,post_id,employee_id,report_type,category,subcategory,title,description,severity,status,occurred_at,created_at,updated_at,photo_count)
            select md5('nov-'||n)::uuid,?1,'usuario'||n,case when n%2=0 then ?2 else ?3 end,case when n%2=0 then ?4 else ?5 end,
                   case when n%3=0 then ?6 when n%3=1 then ?7 else null end,
                   (array['INCIDENT','FINDING','VULNERABILITY'])[n%3+1],'Categoría '||(n%4),'Subcategoría '||(n%5),'Título '||n,'Descripción número '||n,
                   (array['LOW','MEDIUM','HIGH','CRITICAL'])[n%4+1],(array['PENDING','CONFIRMED','APPROVED','DISCARDED','FINALIZED',' pending '])[n%6+1],
                   case when n<=5 then '2026-11-10 12:00-05'::timestamptz else '2026-11-01 08:00-05'::timestamptz+make_interval(hours=>n*7) end,now(),now(),0
            from generate_series(1,45) n
            """,tenant,pointA,pointB,postA,postB,ana,beto);
        sql("insert into operator_operational_report(id,instance_country_id,username,point_id,report_type,category,title,description,severity,status,occurred_at,created_at,updated_at,photo_count) values (?1,?2,'oculto',?3,'INCIDENT','X','X','Oculta','LOW','PENDING','2026-11-05 10:00-05',now(),now(),0)",
            UUID.randomUUID(),tenant,pointHidden);
        sql("insert into incident_notification(id,instance_country_id,code,status,operational_report_id) select gen_random_uuid(),?1,'INC-'||n,'DRAFT',md5('nov-'||n)::uuid from generate_series(1,45,7) n",tenant);
    }

    /** Quien gestionó sale con su nombre: por el empleado de la decisión (el usuario del agente es un código), por su correo o, si no se conoce, el usuario. */
    @Test void quienGestionoSaleConSuNombre(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();
            for(String table:List.of("operator_operational_report_decision","operator_employee_binding","app_user"))
                sql("create temp table "+table+" on commit drop as select * from public."+table+" with no data");
            sql("update employee_operational_snapshot set corporate_email='Beto.Ruiz@correo.test',role_code='MONITOR' where employee_id=?1",beto);
            String code=UUID.randomUUID().toString();
            decide(1,code,ana,"CONFIRM",1);
            decide(2,"beto.ruiz@correo.test",null,"APPROVE",1);
            decide(3,"desconocido",null,"DISCARD",1);
            decide(4,code,ana,"CONFIRM",1);decide(4,"beto.ruiz@correo.test",null,"APPROVE",2);
            decide(6,code,ana,"CONFIRM",1);decide(6,"STC",null,"FINALIZE",2);
            var reports=resource(Set.of(company)).reports;
            Map<Integer,String> expected=Map.of(1,"Ana Pérez",2,"Beto Ruiz",3,"desconocido",4,"Beto Ruiz",6,"STC");
            expected.forEach((n,name)->assertEquals(name,reports.byId(report(n)).get(0).path("managedBy").asText(),"Novedad "+n));
            assertEquals("X-APPROVE",reports.byId(report(4)).get(0).path("managedRole").asText(),"El cargo es el de la última gestión");
            assertFalse(reports.byId(report(5)).get(0).has("managedRole"));
            assertFalse(reports.byId(report(5)).get(0).has("managedBy"),"Sin gestión no hay responsable de gestión");

            var panic=new OperatorPanicResource();panic.em=em;panic.tenant=reports.tenant;
            Map<String,String> names=new HashMap<>();
            assertEquals("Beto Ruiz",panic.personName("beto.ruiz@correo.test",names));
            assertEquals("desconocido",panic.personName("desconocido",names));
            assertNull(panic.personName(null,names));
            assertEquals("MONITOR",panic.personRole("beto.ruiz@correo.test",names));
            assertNull(panic.personRole("desconocido",names));
        });
    }
    UUID report(int n){return (UUID)em.createNativeQuery("select md5('nov-'||"+n+")::uuid",UUID.class).getSingleResult();}
    void decide(int n,String username,UUID employee,String action,int minute){
        sql("insert into operator_operational_report_decision(id,instance_country_id,report_id,action,previous_status,resulting_status,actor_username,actor_role,actor_employee_id,created_at) "
            +"values (gen_random_uuid(),?1,?2,?3,'PENDING','CONFIRMED',?4,'X-'||?3,cast(?5 as uuid),timestamptz '2026-11-20 08:00-05'+make_interval(mins=>?6))",
            tenant,report(n),action,username,employee==null?null:employee.toString(),minute);
    }

    @SuppressWarnings("unchecked")
    List<String> oldIds(String where,Map<String,Object> params){
        var q=em.createNativeQuery("select cast(r.id as text) "+OLD_FROM+where+" order by r.occurred_at desc, r.id");
        q.setParameter("tenant",tenant).setParameter("companies",Set.of(company));params.forEach(q::setParameter);
        return q.getResultList();
    }
    static List<String> ids(List<JsonNode> items){List<String> out=new ArrayList<>();for(var i:items)out.add(i.path("reportId").asText());return out;}

    /** Todos los bloques de la exportación, siguiendo el cursor como la pantalla. */
    List<String> exportAll(OperationalReportResource r,int limit,String from,String to,String type,String query){
        List<String> out=new ArrayList<>();String at=null,id=null;long total=-2;int guard=0;
        do{
            var block=r.export(from,to,limit,at,id,type,query,null,null,null,null,null,null,null,null,null);
            if(total==-2)total=block.total();else assertEquals(-1,block.total(),"El total solo viaja en el primer bloque");
            out.addAll(ids(block.items()));at=block.nextAt();id=block.nextId();
            assertTrue(++guard<100);
        }while(at!=null);
        assertEquals(total,out.size());
        return out;
    }

    @Test void metricsMatchThePreviousQueryAndThePageCanSkipThem(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));
            Object[] m=(Object[])em.createNativeQuery("select count(*) filter (where s='PENDING'), count(*) filter (where s='PENDING' and t='FINDING'),"
                + " count(*) filter (where s='PENDING' and t='VULNERABILITY'), count(*) filter (where s='PENDING' and t='INCIDENT'),"
                + " count(*) filter (where "+OperationalReportResource.CRITICAL_OPEN+"), count(*) filter (where s='CONFIRMED'), count(*), count(*) filter (where t='FINDING'),"
                + " count(*) filter (where t='VULNERABILITY'), count(*) filter (where t='INCIDENT') from (select "+OperationalReportResource.STATUS+" s, r.report_type t, r.severity sev, r.routing_status rs "+OLD_FROM+") x")
                .setParameter("tenant",tenant).setParameter("companies",Set.of(company)).getSingleResult();
            long[] expected=Arrays.stream(m).mapToLong(x->((Number)x).longValue()).toArray();
            var metrics=r.metrics(null,null);
            assertArrayEquals(expected,new long[]{metrics.pending(),metrics.findings(),metrics.vulnerabilities(),metrics.incidents(),metrics.critical(),
                metrics.confirmed(),metrics.all(),metrics.allFindings(),metrics.allVulnerabilities(),metrics.allIncidents()});
            assertEquals(45,metrics.all());
            assertEquals(metrics,r.page("2026-11-01","2026-11-15",0,20,null,null,null,null,null,null,null,null,null,null,true).metrics(),"Clientes anteriores");
            assertNull(r.page("2026-11-01","2026-11-15",0,20,null,null,null,null,null,null,null,null,null,null,false).metrics());
            assertEquals(OperationalReportResource.NO_METRICS,resource(Set.of()).metrics(null,null));
            // Pestañas del período: 3 de noviembre = novedades 6 (incidente), 7 (hallazgo), 8 (vulnerabilidad) y 9 (incidente).
            var day=r.metrics("2026-11-03","2026-11-03");
            assertArrayEquals(new long[]{4,1,1,2},new long[]{day.all(),day.allFindings(),day.allVulnerabilities(),day.allIncidents()});
            for(String type:List.of("ALL","FINDING","VULNERABILITY","INCIDENT")){
                long tab=switch(type){case "FINDING"->day.allFindings();case "VULNERABILITY"->day.allVulnerabilities();case "INCIDENT"->day.allIncidents();default->day.all();};
                assertEquals(r.page("2026-11-03","2026-11-03",0,0,type,null,null,null,null,null,null,null,null,null,false).total(),tab,"Pestaña "+type+" = total de la tabla");
            }
            // Las tarjetas no dependen del período.
            assertArrayEquals(new long[]{metrics.pending(),metrics.findings(),metrics.vulnerabilities(),metrics.incidents(),metrics.critical(),metrics.confirmed()},
                new long[]{day.pending(),day.findings(),day.vulnerabilities(),day.incidents(),day.critical(),day.confirmed()});
            assertEquals(0,r.metrics("2026-01-01","2026-01-02").all());
        });
    }

    /** Cada tarjeta abre el conjunto exacto de su contador, sin fechas, y Críticas sigue abierta tras confirmar o aprobar sin cerrar el riesgo. */
    @Test void cardDetailsMatchTheCountersAndCriticalStaysOpenUntilTheRiskCloses(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));
            // Críticas aprobadas: una con envío a STC sin finalizar (abierta) y otra sin envío (cerrada).
            sql("update operator_operational_report set routing_status='PENDING_INTEGRATION' where id=md5('nov-3')::uuid");
            var m=r.metrics("2026-11-03","2026-11-03");
            String[] cards={"PENDING","FINDINGS","VULNERABILITIES","INCIDENTS","CONFIRMED","CRITICAL"};
            long[] counters={m.pending(),m.findings(),m.vulnerabilities(),m.incidents(),m.confirmed(),m.critical()};
            for(int i=0;i<cards.length;i++){
                // El período del historial no recorta el detalle de la tarjeta.
                var page=r.page("2026-11-03","2026-11-03",0,200,null,null,null,null,null,null,null,null,null,null,false,cards[i]);
                assertEquals(counters[i],page.total(),"Total del detalle = contador de "+cards[i]);
                assertEquals(counters[i],page.items().size());
            }
            var critical=r.page(null,null,0,200,null,null,null,null,null,null,null,null,null,null,false,"CRITICAL");
            for(var item:critical.items())assertEquals("CRITICAL",item.path("severity").asText().toUpperCase());
            // Sin sentencia de la nueva regla un pendiente crítico antiguo seguiría contando: se verifica con el estado abierto.
            long open=n(em.createNativeQuery("select count(*) from operator_operational_report r join point p on p.id=r.point_id where p.company_id=?1 and r.severity='CRITICAL' and upper(trim(r.status)) in ('PENDING','CONFIRMED')")
                .setParameter(1,company).getSingleResult());
            assertTrue(m.critical()>=open,"Pendientes y confirmadas críticas cuentan");
            assertEquals(r.page(null,null,0,0,null,null,null,null,null,null,null,null,null,null,false,"PENDING").total(),m.pending());
            assertEquals(45,r.page(null,null,0,0,null,null,null,null,null,null,null,null,null,null,false,"NOPE").total(),"Tarjeta desconocida = filtros normales");
            // Con un filtro, tarjeta, detalle y CSV son la intersección (el período no recorta las tarjetas).
            var onlyIncidents=r.metrics("2026-11-03","2026-11-03","INCIDENT",null,null,null,null,null,null,null,null,null);
            assertEquals(m.incidents(),onlyIncidents.pending(),"Pendientes con tipo Incidente = Incidentes pendientes");
            assertEquals(0,onlyIncidents.findings(),"Hallazgos pendientes con tipo Incidente: intersección vacía");
            assertEquals(0,r.metrics(null,null,null,null,null,null,null,null,null,"CONFIRMED",null,null).pending(),"Pendientes con estado Confirmada: cero");
            var detail=r.page("2026-11-03","2026-11-03",0,200,"INCIDENT",null,null,null,null,null,null,null,null,null,false,"PENDING");
            assertEquals(onlyIncidents.pending(),detail.total(),"Detalle de la tarjeta con el filtro = su contador");
            var csv=r.export("2026-11-03","2026-11-03",10000,null,null,"INCIDENT",null,null,null,null,null,null,null,null,null,"PENDING");
            assertEquals(detail.total(),csv.total(),"El CSV exporta el conjunto de la tarjeta");
            assertEquals(detail.total(),csv.items().size());
        });
    }
    static long n(Object o){return ((Number)o).longValue();}

    @Test void pagesMatchThePreviousQueryWithAndWithoutTextSearch(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));
            var range=Map.<String,Object>of("from",java.time.Instant.parse("2026-11-01T05:00:00Z"),"to",java.time.Instant.parse("2026-11-16T05:00:00Z"));
            String period=" and r.occurred_at>=:from and r.occurred_at<:to";
            // Sin búsqueda: todos los filtros de catálogo.
            List<String> all=oldIds(period,range);
            assertEquals(all,ids(r.page("2026-11-01","2026-11-15",0,100,null,null,null,null,null,null,null,null,null,null,false).items()));
            assertEquals(all.subList(20,40),ids(r.page("2026-11-01","2026-11-15",20,20,null,null,null,null,null,null,null,null,null,null,false).items()));
            var byType=new HashMap<String,Object>(range);byType.put("t","FINDING");byType.put("s","PENDING");
            assertEquals(oldIds(period+" and r.report_type=:t and "+OperationalReportResource.STATUS+"=:s",byType),
                ids(r.page("2026-11-01","2026-11-15",0,100,"FINDING",null,null,null,null,null,null,"PENDING",null,null,false).items()));
            var byPlace=new HashMap<String,Object>(range);byPlace.put("c","Visible");byPlace.put("p","Punto A");byPlace.put("po","Puesto A");byPlace.put("rep","Ana Pérez");
            List<String> place=oldIds(period+" and co.name=:c and p.name=:p and po.name=:po and "+OperationalReportResource.REPORTER+"=:rep",byPlace);
            assertFalse(place.isEmpty());
            assertEquals(place,ids(r.page("2026-11-01","2026-11-15",0,100,null,null,null,"Visible","Cliente 1","Punto A","Puesto A",null,"Ana Pérez",null,false).items()));
            // Con búsqueda: el código del incidente sigue encontrándose (necesita el join de incidentes).
            var byCode=new HashMap<String,Object>(range);byCode.put("q","inc-8");
            List<String> code=oldIds(period+" and strpos(lower(concat_ws(' ',"+OperationalReportResource.CODE+",r.description)),lower(:q))>0",byCode);
            assertEquals(1,code.size());
            assertEquals(code,ids(r.page("2026-11-01","2026-11-15",0,100,null,"INC-8",null,null,null,null,null,null,null,null,false).items()));
            assertEquals(1,r.page("2026-11-01","2026-11-15",0,100,null,"INC-8",null,null,null,null,null,null,null,null,false).total());
            // Fuera del alcance no aparece.
            assertEquals(0,r.page("2026-11-01","2026-11-15",0,100,null,"Oculta",null,null,null,null,null,null,null,null,false).total());
        });
    }

    @Test void executionStateFilterGroupsTheNoveltyStatesLikeTheConsole(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));
            var range=Map.<String,Object>of("from",java.time.Instant.parse("2026-11-01T05:00:00Z"),"to",java.time.Instant.parse("2026-11-16T05:00:00Z"));
            String period=" and r.occurred_at>=:from and r.occurred_at<:to and "+OperationalReportResource.STATUS;
            Map<String,String> statuses=Map.of("Pendiente"," in ('PENDING')","En curso"," in ('CONFIRMED')","Efectuado"," in ('APPROVED','FINALIZED')","No efectuado"," in ('DISCARDED')");
            int sum=0;
            for(var e:statuses.entrySet()){
                List<String> expected=oldIds(period+e.getValue(),range);
                assertFalse(expected.isEmpty(),e.getKey());
                assertEquals(expected,ids(r.page("2026-11-01","2026-11-15",0,100,null,null,null,null,null,null,null,e.getKey(),null,null,false).items()),e.getKey());
                sum+=expected.size();
            }
            // Los cuatro estados cubren todas las novedades; el estado propio se sigue aceptando.
            assertEquals(r.page("2026-11-01","2026-11-15",0,100,null,null,null,null,null,null,null,null,null,null,false).total(),sum);
            assertEquals(oldIds(period+"='FINALIZED'",range),ids(r.page("2026-11-01","2026-11-15",0,100,null,null,null,null,null,null,null,"FINALIZED",null,null,false).items()));
        });
    }

    @Test void exportFollowsTheCursorWithTheSameRowsAndOrderAsThePages(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));
            List<String> pages=ids(r.page("2026-11-01","2026-11-15",0,100,null,null,null,null,null,null,null,null,null,null,false).items());
            assertEquals(45,pages.size());
            // Bloques de 4: los cinco del mismo instante quedan partidos entre dos bloques y no se repiten ni se pierden.
            assertEquals(pages,exportAll(r,4,"2026-11-01","2026-11-15",null,null));
            assertEquals(pages,exportAll(r,10000,"2026-11-01","2026-11-15",null,null));
            assertEquals(pages.size(),new HashSet<>(exportAll(r,1,"2026-11-01","2026-11-15",null,null)).size());
            assertEquals(ids(r.page("2026-11-01","2026-11-15",0,100,"INCIDENT","descripción",null,null,null,null,null,null,null,null,false).items()),
                exportAll(r,3,"2026-11-01","2026-11-15","INCIDENT","descripción"));
            assertEquals(List.of(),exportAll(r,5,"2026-01-01","2026-01-02",null,null));
            assertThrows(BadRequestException.class,()->r.export(null,null,10001,null,null,null,null,null,null,null,null,null,null,null,null,null));
            assertThrows(BadRequestException.class,()->r.export(null,null,10,"ayer","x",null,null,null,null,null,null,null,null,null,null,null));
        });
    }

    @Test void catalogReportersAreLimitedToThePeriodAndMatchThePreviousQueryWithoutIt(){
        QuarkusTransaction.requiringNew().run(()->{
            fixtures();var r=resource(Set.of(company));
            @SuppressWarnings("unchecked") List<Object[]> old=em.createNativeQuery("select distinct coalesce(nullif(trim(co.name),''),'—'), "
                +OperationalReportResource.REPORTER+" "+OLD_FROM).setParameter("tenant",tenant).setParameter("companies",Set.of(company)).getResultList();
            Set<String> expected=new HashSet<>();for(Object[] x:old)expected.add(x[0]+"|"+x[1]);
            Set<String> all=new HashSet<>();for(var x:r.catalog(null,null).reporters())all.add(x.company()+"|"+x.reporter());
            assertEquals(expected,all);
            // 3 de noviembre: novedades 6, 7, 8 y 9 (cada 7 h desde el 1 a las 08:00): Ana (6 y 9), Beto (7) y la 8 sin ficha (usuario8).
            Set<String> day=new HashSet<>();for(var x:r.catalog("2026-11-03","2026-11-03").reporters())day.add(x.reporter());
            assertEquals(Set.of("Ana Pérez","Beto Ruiz","usuario8"),day);
            assertEquals(0,r.catalog("2026-11-02","2026-11-02").reporters().size(),"Sin novedades ese día");
            assertEquals(2,r.catalog("2026-11-02","2026-11-02").locations().size(),"Los Puntos y Puestos no dependen del período");
        });
    }
}
