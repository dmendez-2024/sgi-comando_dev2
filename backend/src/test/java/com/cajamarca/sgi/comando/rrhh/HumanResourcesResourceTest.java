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
    /** Sin puesto en los 56 días: IU 0 % y capacidad no determinada, como la calculadora. */
    private static final HumanResourcesResource.Utilization NO_POST=new HumanResourcesResource.Utilization(null,null,null,0,
        new UtilizationEngine.Metric(null,0,null,null,0,0d),new UtilizationEngine.Metric(null,0,null,null,0,0d),List.of(),
        List.of("Sin asignación · capacidad horaria no determinada"),List.of());
    /** Rotación 6-2 con 72 h de capacidad en 7 días y el aporte dado. */
    private static HumanResourcesResource.Utilization assigned(double fraction) {
        double used=72*fraction,free=Math.max(0,72-used);
        var m=new UtilizationEngine.Metric(72d,used,free,free,Math.max(0,used-72),fraction*100);
        return new HumanResourcesResource.Utilization("6-2",LocalDate.parse("2026-12-07"),12d,fraction,m,m,List.of(),List.of(),
            List.of(new UtilizationEngine.Share("P","Puesto",fraction,used)));
    }
    private static final HumanResourcesResource.Utilization INVALID=new HumanResourcesResource.Utilization(null,null,12d,0.5,null,null,
        List.of("Puestos con rotaciones incompatibles: 4-2, 6-2"),List.of(),List.of());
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
        var over=person(60,false,null,assigned(1.2));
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
    @Test void summaryAveragesIuLikeTheCalculatorAndExcludesInvalidRows() {
        var summary=HumanResourcesResource.summarize(List.of(person(0,false,null),person(44,false,new BigDecimal("8"),assigned(0.8)),
            person(48,false,new BigDecimal("10"),assigned(1.2)),person(12,true,null,INVALID)));
        assertEquals(4,summary.people());assertEquals(1,summary.available());assertEquals(9,summary.idAverage());
        // Sin puesto cuenta con 0 %; con datos inválidos no entra en el promedio.
        assertEquals(1,summary.unassigned());assertEquals(1,summary.overloaded());assertEquals(1,summary.invalid());
        assertEquals(UtilizationEngine.round(200d/3),summary.utilization7(),1e-9);assertEquals(UtilizationEngine.round(200d/3),summary.utilization56(),1e-9);
        assertEquals(14.4,summary.free7(),1e-9);assertEquals(14.4,summary.pool7(),1e-9);
        assertNull(HumanResourcesResource.summarize(List.of()).idAverage());
        assertNull(HumanResourcesResource.summarize(List.of()).utilization7());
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
}
