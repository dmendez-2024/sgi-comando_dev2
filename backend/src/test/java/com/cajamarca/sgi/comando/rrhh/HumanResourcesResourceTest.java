package com.cajamarca.sgi.comando.rrhh;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import jakarta.ws.rs.BadRequestException;
import static org.junit.jupiter.api.Assertions.*;

class HumanResourcesResourceTest {
    private static final LocalDate START=LocalDate.parse("2026-12-17");
    private static ShiftUtilization.Period period(int days, Double cap, double hours, ShiftUtilization.Status status) {
        Double pct=cap==null||cap==0||status==ShiftUtilization.Status.PROYECCION_INCOMPLETA?null:hours/cap*100;
        return new ShiftUtilization.Period(START,START.plusDays(days-1),days,days,cap,hours,pct,pct==null?null:100-pct,
            cap==null?null:Math.max(0,cap-hours),status);
    }
    private static HumanResourcesResource.Utilization utilization(boolean unassigned, ShiftUtilization.Period p7, ShiftUtilization.Period p56, List<String> conflicts) {
        return new HumanResourcesResource.Utilization(unassigned?null:"6-2",unassigned?null:START,unassigned?null:12d,unassigned,p56.status().name(),
            UtilizationLevels.of(p56.utilization()),p7,p56,null,List.of(),List.of(),conflicts,
            unassigned?List.of(ShiftUtilization.NO_CAPACITY_ALERT):List.of());
    }
    /** Sin turnos en los 56 días: capacidad no determinada, sin porcentaje. */
    private static final HumanResourcesResource.Utilization NO_POST=utilization(true,period(7,null,0,ShiftUtilization.Status.CAPACIDAD_NO_DETERMINADA),
        period(56,null,0,ShiftUtilization.Status.CAPACIDAD_NO_DETERMINADA),List.of());
    /** Rotación 6-2: 72 h de capacidad en 7 días y 504 h en 56, con el porcentaje dado. */
    private static HumanResourcesResource.Utilization assigned(double pct) {
        var status=pct>100?ShiftUtilization.Status.SOBREASIGNACION:ShiftUtilization.Status.CALCULADO;
        return utilization(false,period(7,72d,72*pct/100,status),period(56,504d,504*pct/100,status),List.of());
    }
    /** Media jornada de capacidad (252 h en 56 días) con el porcentaje dado. */
    private static HumanResourcesResource.Utilization halfCapacity(double pct) {
        return utilization(false,period(7,36d,36*pct/100,ShiftUtilization.Status.CALCULADO),period(56,252d,252*pct/100,ShiftUtilization.Status.CALCULADO),List.of());
    }
    private static final HumanResourcesResource.Utilization INVALID=utilization(false,period(7,null,24,ShiftUtilization.Status.REVISAR_CONFLICTO),
        period(56,null,24,ShiftUtilization.Status.REVISAR_CONFLICTO),List.of("Rotaciones incompatibles: 4-2, 6-2"));
    private HumanResourcesResource.Person person(double hours, boolean available, BigDecimal score) { return person(hours,available,score,NO_POST); }
    private HumanResourcesResource.Person person(double hours, boolean available, BigDecimal score, HumanResourcesResource.Utilization utilization) {
        return new HumanResourcesResource.Person(UUID.randomUUID(),"José Pérez","001234","AGENTE",UUID.randomUUID(),"Compañía",
            null,null,score,hours,2,available,List.of("Guayaquil"),
            List.of(new HumanResourcesResource.Skill("ACCESS","Control de acceso",BigDecimal.ONE)),List.of(),false,null,null,null,null,null,null,utilization,null);
    }
    @Test void clipsOvernightShiftsToWeekAndIgnoresNonOverlappingIntervals() {
        Instant from=Instant.parse("2026-12-07T05:00:00Z"),to=Instant.parse("2026-12-14T05:00:00Z");
        assertEquals(7,HumanResourcesResource.overlapHours(from.minusSeconds(5*3600),from.plusSeconds(7*3600),from,to));
        assertEquals(5,HumanResourcesResource.overlapHours(to.minusSeconds(5*3600),to.plusSeconds(7*3600),from,to));
        assertEquals(0,HumanResourcesResource.overlapHours(from.minusSeconds(3600),from,from,to));
    }
    @Test void filtersAccentsIdentificationCompanySkillsAndWeeklyAvailability() {
        var p=person(12,false,new BigDecimal("8.5"));
        assertTrue(HumanResourcesResource.matches(p,"jose perez",p.companyId(),"AGENTE","Guayaquil","ACCESS","UNAVAILABLE"));
        assertTrue(HumanResourcesResource.matches(p,"001234",null,"","","",""));
        assertFalse(HumanResourcesResource.matches(p,"",UUID.randomUUID(),"","","",""));
        assertFalse(HumanResourcesResource.matches(p,"",null,"","","PATROL",""));
        assertFalse(HumanResourcesResource.matches(p,"",null,"","","","AVAILABLE"));
        assertTrue(HumanResourcesResource.matches(p,"",null,"","","","UNASSIGNED"));
        var over=person(60,false,null,assigned(120));
        assertTrue(HumanResourcesResource.matches(over,"",null,"","","","OVERLOADED"));
        assertFalse(HumanResourcesResource.matches(over,"",null,"","","","UNASSIGNED"));
    }
    @Test void idRangeIsInclusiveDecimalAndExcludesMissingIdOnlyWhenBounded() {
        BigDecimal id=new BigDecimal("8.5");
        assertTrue(HumanResourcesResource.DecimalRange.parse("8.5","",10,"ID").contains(id));
        assertTrue(HumanResourcesResource.DecimalRange.parse("7","8,5",10,"ID").contains(id));
        assertTrue(HumanResourcesResource.DecimalRange.parse("","10",10,"ID").contains(BigDecimal.TEN));
        assertFalse(HumanResourcesResource.DecimalRange.parse("9.5","",10,"ID").contains(id));
        assertFalse(HumanResourcesResource.DecimalRange.parse("","8.49",10,"ID").contains(id));
        assertTrue(HumanResourcesResource.DecimalRange.parse("","",10,"ID").contains(null));
        assertFalse(HumanResourcesResource.DecimalRange.parse("0","",10,"ID").contains(null));
        for(String invalid:new String[]{"-1","10.5","11","abc","8.555"})
            assertThrows(BadRequestException.class,()->HumanResourcesResource.DecimalRange.parse(invalid,"",10,"ID"));
        assertThrows(BadRequestException.class,()->HumanResourcesResource.DecimalRange.parse("9","8",10,"ID"));
    }
    @Test void skillLevelRangeAppliesToTheSelectedSkillUpToFive() {
        var p=person(12,false,null);   // ACCESS con nivel 1
        var none=HumanResourcesResource.DecimalRange.parse("","",5,"habilidad");
        assertTrue(HumanResourcesResource.matchesSkillLevel(p,"ACCESS",none));
        assertTrue(HumanResourcesResource.matchesSkillLevel(p,"ACCESS",HumanResourcesResource.DecimalRange.parse("0","1",5,"habilidad")));
        assertFalse(HumanResourcesResource.matchesSkillLevel(p,"ACCESS",HumanResourcesResource.DecimalRange.parse("2","5",5,"habilidad")));
        assertFalse(HumanResourcesResource.matchesSkillLevel(p,"PATROL",HumanResourcesResource.DecimalRange.parse("0","5",5,"habilidad")));
        assertThrows(BadRequestException.class,()->HumanResourcesResource.DecimalRange.parse("","5.5",5,"habilidad"));
    }
    @Test void clientPointAndPostMustMatchTheSamePost() {
        UUID client=UUID.randomUUID(),point=UUID.randomUUID(),post=UUID.randomUUID(),otherPoint=UUID.randomUUID();
        var places=List.of(new HumanResourcesResource.Place(client.toString(),"Cliente",point.toString(),"Punto",post.toString(),"P1 · Puesto"),
            new HumanResourcesResource.Place(null,null,otherPoint.toString(),"Otro punto",UUID.randomUUID().toString(),"P2"));
        assertTrue(HumanResourcesResource.matchesPlace(places,null,null,null));
        assertTrue(HumanResourcesResource.matchesPlace(null,null,null,null));
        assertTrue(HumanResourcesResource.matchesPlace(places,client,point,post));
        assertTrue(HumanResourcesResource.matchesPlace(places,null,otherPoint,null));
        assertFalse(HumanResourcesResource.matchesPlace(places,client,otherPoint,null));
        assertFalse(HumanResourcesResource.matchesPlace(null,client,null,null));
    }
    @Test void generalUtilizationIsWeightedByHoursAndNeverCountsMissingDataAsZero() {
        var summary=HumanResourcesResource.summarize(List.of(person(0,false,null),person(44,false,new BigDecimal("8"),assigned(80)),
            person(48,false,new BigDecimal("10"),assigned(120)),person(12,true,null,INVALID)));
        assertEquals(4,summary.people());assertEquals(1,summary.available());assertEquals(9,summary.idAverage());
        // Sin turnos: capacidad no determinada, fuera del promedio (no es 0 %). En conflicto: fuera del promedio.
        assertEquals(1,summary.unassigned());assertEquals(1,summary.overloaded());assertEquals(1,summary.undetermined());assertEquals(1,summary.conflicts());
        assertEquals(100,summary.utilization56(),1e-9);
        // Utilización general ponderada por horas: (403,2 + 604,8 + 126) / (504 + 504 + 252) = 90 %, no el promedio 83,33 %.
        var weighted=HumanResourcesResource.summarize(List.of(person(0,false,null,assigned(80)),person(0,false,null,assigned(120)),person(0,false,null,halfCapacity(50))));
        assertEquals(90,weighted.utilization56(),1e-9);
        assertEquals(504*0.2,summary.unscheduled56(),1e-9);
        assertNull(HumanResourcesResource.summarize(List.of()).idAverage());
        assertNull(HumanResourcesResource.summarize(List.of()).utilization56());
    }
    @Test void normalizesWeekAndRejectsInvalidDates() {
        assertEquals(LocalDate.parse("2026-12-07"),HumanResourcesResource.week("2026-12-10"));
        assertThrows(BadRequestException.class,()->HumanResourcesResource.week("2026-02-30"));
        assertThrows(BadRequestException.class,()->HumanResourcesResource.week(null));
    }
    @Test void completedAgeAndServiceUseCalendarUnitsAndHandleUnknownDates() {
        LocalDate today=LocalDate.parse("2026-12-10");
        assertEquals(29L,HumanResourcesResource.completed(LocalDate.parse("1996-12-11"),today,ChronoUnit.YEARS));
        assertEquals(30L,HumanResourcesResource.completed(LocalDate.parse("1996-12-10"),today,ChronoUnit.YEARS));
        assertEquals(18L,HumanResourcesResource.completed(LocalDate.parse("2025-06-10"),today,ChronoUnit.MONTHS));
        assertEquals(1L,HumanResourcesResource.completed(LocalDate.parse("2025-06-10"),today,ChronoUnit.YEARS));
        assertEquals(366L,HumanResourcesResource.completed(LocalDate.parse("2024-01-01"),LocalDate.parse("2025-01-01"),ChronoUnit.DAYS));
        assertEquals(0L,HumanResourcesResource.completed(LocalDate.parse("2026-01-31"),LocalDate.parse("2026-02-28"),ChronoUnit.MONTHS));
        assertNull(HumanResourcesResource.completed(null,today,ChronoUnit.DAYS));
    }
    @Test void genderFiltersByStoredSourceCodeIgnoringCaseAndUnknownOnlyMatchesNoFilter() {
        var unknown=person(0,true,BigDecimal.ONE);
        var male=new HumanResourcesResource.Person(unknown.id(),unknown.name(),unknown.identificationNumber(),unknown.role(),unknown.companyId(),unknown.company(),
            null,null,unknown.idScore(),0,0,true,List.of(),List.of(),List.of(),false,null,null,null,null,null,null,NO_POST,"M");
        assertTrue(HumanResourcesResource.matchesGender(male,"m"));
        assertTrue(HumanResourcesResource.matchesGender(male,""));
        assertFalse(HumanResourcesResource.matchesGender(male,"F"));
        assertTrue(HumanResourcesResource.matchesGender(unknown,null));
        assertFalse(HumanResourcesResource.matchesGender(unknown,"M"));
    }
    @Test void rangesAreIndependentInclusiveAndUnknownDatesOnlyMatchUnboundedRanges() {
        var unknown=person(0,true,BigDecimal.ONE);
        var dated=new HumanResourcesResource.Person(unknown.id(),unknown.name(),unknown.identificationNumber(),unknown.role(),unknown.companyId(),unknown.company(),
            null,null,unknown.idScore(),0,0,true,List.of(),List.of(),List.of(),false,
            LocalDate.parse("1996-12-10"),LocalDate.parse("2025-06-10"),30L,548L,18L,1L,NO_POST,null);
        assertTrue(HumanResourcesResource.Ranges.parse("30","30","18","18","MONTHS").matches(dated));
        assertTrue(HumanResourcesResource.Ranges.parse("","30","548","","DAYS").matches(dated));
        assertTrue(HumanResourcesResource.Ranges.parse("30","","1","1","YEARS").matches(dated));
        assertFalse(HumanResourcesResource.Ranges.parse("31","","","","YEARS").matches(dated));
        assertFalse(HumanResourcesResource.Ranges.parse("","","0","0","YEARS").matches(dated));
        assertFalse(HumanResourcesResource.Ranges.parse("0","","","","YEARS").matches(unknown));
        assertTrue(HumanResourcesResource.Ranges.parse("","","","",null).matches(unknown));
        for(String invalid:List.of("-1","2.5","1e2","2147483648"))
            assertThrows(BadRequestException.class,()->HumanResourcesResource.Ranges.parse(invalid,"","","","YEARS"));
        assertThrows(BadRequestException.class,()->HumanResourcesResource.Ranges.parse("30","20","","","YEARS"));
        assertThrows(BadRequestException.class,()->HumanResourcesResource.Ranges.parse("","","3","2","DAYS"));
        assertThrows(BadRequestException.class,()->HumanResourcesResource.Ranges.parse("","","","","HOURS"));
    }
    private static HumanResourcesResource.Utilization withPeriods(ShiftUtilization.Period p7, ShiftUtilization.Period p56) {
        return utilization(false,p7,p56,List.of());
    }
    /** T08 a T10: disponibilidad de 56 días en tres estados (Gerencia 18/12: Disponible si la utilización es ≤ 95 %). */
    @Test void availabilityHasThreeStatesFrom56DaysAndRestrictions() {
        // T08: agente sin turnos (capacidad desconocida): por verificar, nunca disponible.
        var noPost=HumanResourcesResource.availability(NO_POST,false,false);
        assertEquals(HumanResourcesResource.TO_VERIFY,noPost.state());assertFalse(noPost.available());
        assertTrue(noPost.reason().startsWith("Sin turnos ni rotación conocida"));
        // T09: utilización de 56 días igual o menor a 95 %: disponible (el tope 95 % incluido).
        for(double pct:new double[]{0,50,80,95}){
            var ok=HumanResourcesResource.availability(assigned(pct),false,false);
            assertEquals(HumanResourcesResource.AVAILABLE,ok.state(),"utilización "+pct);assertTrue(ok.available());assertNull(ok.reason());
        }
        // La semana de 7 días ya no decide: 7 días sin horas libres pero 56 días al 80 % sigue disponible.
        var shortFull=withPeriods(period(7,72d,72,ShiftUtilization.Status.CALCULADO),period(56,504d,403.2,ShiftUtilization.Status.CALCULADO));
        assertEquals(HumanResourcesResource.AVAILABLE,HumanResourcesResource.availability(shortFull,false,false).state());
        // T10: más de 95 %, capacidad 0, permiso o transferencia: sin disponibilidad.
        var over=HumanResourcesResource.availability(assigned(96),false,false);
        assertEquals(HumanResourcesResource.UNAVAILABLE,over.state());
        assertEquals("Utilización mayor al 95 % en los próximos 56 días",over.reason());
        assertEquals(HumanResourcesResource.UNAVAILABLE,HumanResourcesResource.availability(assigned(120),false,false).state());
        assertEquals("Sin días de trabajo en los próximos 56 días",HumanResourcesResource.availability(withPeriods(period(7,0d,0,ShiftUtilization.Status.NO_APLICA),
            period(56,0d,0,ShiftUtilization.Status.NO_APLICA)),false,false).reason());
        assertEquals("Transferencia pendiente",HumanResourcesResource.availability(assigned(50),false,true).reason());
        assertEquals("Vacaciones, permiso o descanso médico en la semana consultada",HumanResourcesResource.availability(assigned(50),true,false).reason());
        assertEquals(HumanResourcesResource.UNAVAILABLE,HumanResourcesResource.availability(NO_POST,true,false).state());
        // Información insuficiente: semanas sin publicar, turnos cruzados o sin corte: por verificar.
        var incomplete=withPeriods(period(7,48d,36,ShiftUtilization.Status.PROYECCION_INCOMPLETA),period(56,400d,40,ShiftUtilization.Status.PROYECCION_INCOMPLETA));
        assertEquals("Semanas sin publicar en los próximos 56 días",HumanResourcesResource.availability(incomplete,false,false).reason());
        assertEquals(HumanResourcesResource.TO_VERIFY,HumanResourcesResource.availability(INVALID,false,false).state());
        assertEquals("Sin cálculo de utilización todavía",HumanResourcesResource.availability(HumanResourcesResource.Utilization.pending(START,true),false,false).reason());
    }
    /** El motivo dice el conflicto que calculó el motor, no siempre «Turnos cruzados». */
    @Test void availabilityReasonNamesTheActualConflict() {
        var post=new ShiftUtilization.Post("A","Puesto A","6-2",false);
        var published=new java.util.HashSet<LocalDate>();
        var daily=new java.util.ArrayList<ShiftUtilization.Shift>();
        var crossed=new java.util.ArrayList<ShiftUtilization.Shift>();
        for(int d=0;d<ShiftUtilization.DAYS;d++){
            published.add(START.plusDays(d));
            daily.add(shift("d"+d,START.plusDays(d),7)); // también en los descansos del 6-2
            if(d%8<6)crossed.add(shift("c"+d,START.plusDays(d),7));
        }
        crossed.add(shift("x",START,13)); // se cruza 6 h con el turno del primer día
        var both=new java.util.ArrayList<>(daily);both.add(shift("x",START,13));
        assertEquals("Turnos en días de descanso, de permiso o fuera de contrato en los próximos 56 días",reason(post,daily,published));
        assertEquals("Turnos cruzados en los próximos 56 días",reason(post,crossed,published));
        assertEquals("Turnos cruzados; Turnos en días de descanso, de permiso o fuera de contrato en los próximos 56 días",reason(post,both,published));
        // Corte guardado antes de usar la rotación más exigente.
        assertEquals("Puestos con rotaciones distintas en los próximos 56 días",HumanResourcesResource.availability(INVALID,false,false).reason());
        // Sin causa conocida no se inventa una.
        assertEquals("Conflictos en los turnos en los próximos 56 días",HumanResourcesResource.conflictReason(List.of()));
        assertEquals("Conflictos en los turnos en los próximos 56 días",HumanResourcesResource.conflictReason(null));
    }
    private static ShiftUtilization.Shift shift(String id,LocalDate day,int hour) {
        Instant from=day.atTime(hour,0).atZone(UtilizationDataService.ZONE).toInstant();
        return new ShiftUtilization.Shift(id,"A",from,from.plus(12,ChronoUnit.HOURS),day);
    }
    private static String reason(ShiftUtilization.Post post,List<ShiftUtilization.Shift> shifts,java.util.Set<LocalDate> published) {
        var result=ShiftUtilization.calculate(START,UtilizationDataService.ZONE,java.util.Map.of("A",post),
            new ShiftUtilization.Agent("1",null,null,shifts,List.of(),published));
        var availability=HumanResourcesResource.availability(HumanResourcesResource.Utilization.of(result),false,false);
        assertEquals(HumanResourcesResource.TO_VERIFY,availability.state());
        return availability.reason();
    }
    @Test void availabilityFilterKeepsToVerifyApartFromUnavailable() {
        var base=person(0,false,null,NO_POST);
        var toVerify=new HumanResourcesResource.Person(base.id(),base.name(),base.identificationNumber(),base.role(),base.companyId(),base.company(),
            null,null,null,0,0,false,List.of(),List.of(),List.of(),false,null,null,null,null,null,null,NO_POST,null,HumanResourcesResource.TO_VERIFY,"x");
        assertTrue(HumanResourcesResource.matches(toVerify,"",null,"","","","TO_VERIFY"));
        assertFalse(HumanResourcesResource.matches(toVerify,"",null,"","","","UNAVAILABLE"));
        assertFalse(HumanResourcesResource.matches(toVerify,"",null,"","","","AVAILABLE"));
        var summary=HumanResourcesResource.summarize(List.of(toVerify,person(0,true,null,assigned(80))));
        assertEquals(1,summary.available());assertEquals(1,summary.toVerify());
    }
    /** T06 y T07: razón de sumas sobre los certificados, con su cobertura; sin certificados, null y cobertura 0. */
    @Test void summaryReportsCoverageAndNeverDividesByZero() {
        var full=utilization(false,period(7,72d,72,ShiftUtilization.Status.CALCULADO),period(56,504d,504,ShiftUtilization.Status.CALCULADO),List.of());
        var summary=HumanResourcesResource.summarize(List.of(person(0,false,null,full),person(0,false,null,halfCapacity(0)),person(0,false,null,NO_POST)));
        assertEquals(504.0/756*100,summary.utilization56(),1e-9);   // 66,67 %, no el promedio 50 %
        assertEquals(2,summary.evaluable());assertEquals(3,summary.people());
        var none=HumanResourcesResource.summarize(List.of(person(0,false,null,NO_POST),person(0,false,null,INVALID)));
        assertNull(none.utilization56());assertEquals(0,none.evaluable());assertEquals(0,none.overloaded());
        var empty=HumanResourcesResource.summarize(List.of());
        assertNull(empty.utilization56());assertEquals(0,empty.evaluable());assertEquals(0,empty.people());
    }
    /** T03 y T04: 0 % sin capacidad es desconocido; 0 % con capacidad es un cero real y cuenta. */
    @Test void zeroIsCertifiedOnlyWithAValidBase() {
        var noBase=utilization(false,period(7,null,0,ShiftUtilization.Status.CALCULADO),
            new ShiftUtilization.Period(START,START.plusDays(55),56,56,null,0,0d,100d,null,ShiftUtilization.Status.CALCULADO),List.of());
        assertFalse(noBase.certified());
        var zero=utilization(false,period(7,36d,0,ShiftUtilization.Status.CALCULADO),period(56,120d,0,ShiftUtilization.Status.CALCULADO),List.of());
        assertTrue(zero.certified());
        var s=HumanResourcesResource.summarize(List.of(person(0,false,null,zero),person(0,false,null,noBase)));
        assertEquals(0,s.utilization56(),1e-9);assertEquals(1,s.evaluable());
    }
}
