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
    private HumanResourcesResource.Person person(double hours, boolean available, BigDecimal score) {
        return new HumanResourcesResource.Person(UUID.randomUUID(),"José Pérez","001234","AGENTE",UUID.randomUUID(),"Compañía",
            null,null,score,hours,2,available,List.of("Guayaquil"),
            List.of(new HumanResourcesResource.Skill("ACCESS","Control de acceso",BigDecimal.ONE)),List.of(),false,null,null,null,null,null,null);
    }
    @Test void clipsOvernightShiftsToWeekAndIgnoresNonOverlappingIntervals() {
        Instant from=Instant.parse("2026-12-07T05:00:00Z"),to=Instant.parse("2026-12-14T05:00:00Z");
        assertEquals(7,HumanResourcesResource.overlapHours(from.minusSeconds(5*3600),from.plusSeconds(7*3600),from,to));
        assertEquals(5,HumanResourcesResource.overlapHours(to.minusSeconds(5*3600),to.plusSeconds(7*3600),from,to));
        assertEquals(0,HumanResourcesResource.overlapHours(from.minusSeconds(3600),from,from,to));
    }
    @Test void filtersAccentsIdentificationCompanySkillsAndWeeklyAvailability() {
        var p=person(12,false,new BigDecimal("8.5"));
        assertTrue(HumanResourcesResource.matches(p,"jose perez",p.companyId(),"AGENTE","Guayaquil","8.5","ACCESS","UNAVAILABLE"));
        assertTrue(HumanResourcesResource.matches(p,"001234",null,"","","","",""));
        assertFalse(HumanResourcesResource.matches(p,"",UUID.randomUUID(),"","","","",""));
        assertFalse(HumanResourcesResource.matches(p,"",null,"","","9.5","",""));
        assertFalse(HumanResourcesResource.matches(p,"",null,"","","0","",""));
        assertFalse(HumanResourcesResource.matches(p,"",null,"","","","PATROL",""));
        assertFalse(HumanResourcesResource.matches(p,"",null,"","","","","AVAILABLE"));
    }
    @Test void summaryUsesAllMatchedRowsAndDoesNotTreatUnknownIdAsZero() {
        var summary=HumanResourcesResource.summarize(List.of(person(0,false,null),person(44,false,new BigDecimal("8")),person(48,false,new BigDecimal("10")),person(12,true,null)));
        assertEquals(4,summary.people());assertEquals(1,summary.available());assertEquals(9,summary.idAverage());
        assertEquals(1,summary.unassigned());assertEquals(1,summary.overloaded());assertEquals(104d/176,summary.utilization());
        assertNull(HumanResourcesResource.summarize(List.of()).idAverage());
        assertNull(HumanResourcesResource.summarize(List.of()).utilization());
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
    @Test void rangesAreIndependentInclusiveAndUnknownDatesOnlyMatchUnboundedRanges() {
        var unknown=person(0,true,BigDecimal.ONE);
        var dated=new HumanResourcesResource.Person(unknown.id(),unknown.name(),unknown.identificationNumber(),unknown.role(),unknown.companyId(),unknown.company(),
            null,null,unknown.idScore(),0,0,true,List.of(),List.of(),List.of(),false,
            LocalDate.parse("1996-12-10"),LocalDate.parse("2025-06-10"),30L,548L,18L,1L);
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
