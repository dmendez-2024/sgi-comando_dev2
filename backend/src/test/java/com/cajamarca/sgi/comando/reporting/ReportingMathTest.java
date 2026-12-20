package com.cajamarca.sgi.comando.reporting;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.*;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ReportingMathTest {
    private List<ReportingMath.Input> clean(){return new ArrayList<>(Collections.nCopies(10,new ReportingMath.Input(0d,10000d,false)));}
    @Test void squareRootWeightsCapsAndMissingData() {
        var x=clean();x.set(0,new ReportingMath.Input(5d,10000d,false));
        assertEquals(90d,ReportingMath.ndo(x,false,true).value()); // 20 * sqrt(.0005/.002) = 10
        x.set(0,new ReportingMath.Input(0d,10000d,false));x.set(6,new ReportingMath.Input(1d,100000000d,false));
        assertEquals(79d,ReportingMath.ndo(x,false,true).value());
        assertEquals(69d,ReportingMath.ndo(x,true,true).value());
        x=clean();for(int i=0;i<3;i++)x.set(i,new ReportingMath.Input(1d,1e15,false));
        assertEquals(89d,ReportingMath.ndo(x,false,true).value());
        assertNull(ReportingMath.ndo(x,null,true).value());
        x.set(0,new ReportingMath.Input(null,100d,false));assertNull(ReportingMath.ndo(x,false,true).value());
        assertNull(ReportingMath.ndo(clean(),false,false).value());
        x=clean();x.set(0,new ReportingMath.Input(0d,0d,true));assertEquals(100d,ReportingMath.ndo(x,false,true).value());
        x.set(0,new ReportingMath.Input(0d,0d,false));assertNull(ReportingMath.ndo(x,false,true).value());
    }
    @Test void confirmedFunnelAndUnboundedSanctions() {
        ObjectNode c=new ObjectMapper().createObjectNode().put("Consignas proyectadas",110).put("Consignas no ejecutadas",10)
            .put("Consignas ejecutadas",100).put("Evaluadas por VISINT",80).put("Rechazadas por VISINT",20)
            .put("Evaluadas por COMANDO",15).put("Rechazadas por COMANDO",6).put("Sanciones SGI",3);
        ReportingCalculations.funnel(c);assertTrue(ReportingCalculations.consistentFunnel(c));
        assertEquals(80,c.path("Evaluadas VISINT (%)").asDouble());assertEquals(75,c.path("Evaluadas COMANDO (%)").asDouble());
        assertEquals(50,c.path("Sanciones SGI (%)").asDouble());assertEquals(25,c.path("Rechazadas VISINT (%)").asDouble());assertEquals(40,c.path("Rechazadas COMANDO (%)").asDouble());
        c.put("Sanciones SGI",12);ReportingCalculations.funnel(c);assertEquals(200,c.path("Sanciones SGI (%)").asDouble());
        c.put("Rechazadas por COMANDO",0);ReportingCalculations.funnel(c);assertEquals("N/A",c.path("Sanciones SGI (%)").asText());
        c.putNull("Consignas ejecutadas");ReportingCalculations.funnel(c);assertTrue(c.path("Evaluadas VISINT (%)").isNull());
    }
    @Test void nationalPercentagesRecomputeAndReliefMeansUseEventWeights() {
        ObjectMapper mapper=new ObjectMapper();ArrayNode companies=mapper.createArrayNode();
        companies.addObject().putObject("coverage").put("Faltos",1).put("scheduledAssignments",10).put("completedReliefEvents",1).put("totalReliefMinutes",10).put("Tiempo mínimo",10).put("Tiempo máximo",10);
        companies.addObject().putObject("coverage").put("Faltos",1).put("scheduledAssignments",90).put("completedReliefEvents",9).put("totalReliefMinutes",180).put("Tiempo mínimo",20).put("Tiempo máximo",20);
        ObjectNode t=ReportingCalculations.total(mapper,companies,"coverage",ReportingSource.COVERAGE);
        assertEquals(2,t.path("Faltos (%)").asDouble());assertEquals(19,t.path("Tiempo promedio de relevo de faltos").asDouble());
        assertEquals(10,t.path("Tiempo mínimo").asDouble());assertEquals(20,t.path("Tiempo máximo").asDouble());
    }
    @Test void mondayScheduleIncludesSundayNightAndUsesLocalOffset() {
        var night=new ReportingPeriod(LocalDate.of(2026,11,15),"NIGHT");
        var week=new ReportingPeriod(LocalDate.of(2026,11,9),"WEEK");
        assertEquals(Instant.parse("2026-11-16T12:50:00Z"),night.scheduledAt());assertEquals(night.scheduledAt(),week.scheduledAt());
        assertEquals(LocalDate.of(2026,11,16),week.endDate());
        assertEquals(Instant.parse("2026-11-17T00:50:00Z"),new ReportingPeriod(LocalDate.of(2026,11,16),"DAY").scheduledAt());
        assertEquals("DAY",ReportingPeriod.shiftType("T1"));assertEquals("NIGHT",ReportingPeriod.shiftType("T2"));
        assertEquals("DAY",ReportingPeriod.shiftType("H01"));assertNull(ReportingPeriod.shiftType("H02"));
        assertEquals("DAY",ReportingPeriod.shiftType("D08"));assertEquals("NIGHT",ReportingPeriod.shiftType("N12"));
        // El filtro SQL de la exposición M01/M02/M04 lee exactamente los mismos códigos que clasifican las tarjetas.
        String daySql=ReportingPeriod.shiftCodePredicate("s.shift_code","DAY"),nightSql=ReportingPeriod.shiftCodePredicate("s.shift_code","NIGHT");
        String bothSql=ReportingPeriod.shiftCodePredicate("s.shift_code","WEEK");
        for(String code:ReportingPeriod.DAY_CODES){assertEquals("DAY",ReportingPeriod.shiftType(code));assertTrue(daySql.contains("'"+code+"'")&&bothSql.contains("'"+code+"'"));assertFalse(nightSql.contains("'"+code+"'"));}
        for(String code:ReportingPeriod.NIGHT_CODES){assertEquals("NIGHT",ReportingPeriod.shiftType(code));assertTrue(nightSql.contains("'"+code+"'")&&bothSql.contains("'"+code+"'"));assertFalse(daySql.contains("'"+code+"'"));}
        assertFalse(bothSql.contains("'H02'"));assertTrue(daySql.startsWith(" upper(trim(s.shift_code)) in ("));
        assertThrows(IllegalArgumentException.class,()->new ReportingPeriod(LocalDate.of(2026,11,10),"WEEK"));
    }
    @Test void pm14DoesNotUseAnIncompleteSample() {
        assertEquals(7.5,ReportingMath.pm14(java.util.stream.IntStream.rangeClosed(1,14).mapToObj(i->(double)i).toList()));
        List<Double> values=new ArrayList<>(Collections.nCopies(14,1d));values.set(5,null);assertNull(ReportingMath.pm14(values));
        assertNull(ReportingMath.pm14(List.of(1d,2d)));
    }
    @Test void reportAccessDoesNotIncludeOtherCountryWideRoles() {
        assertTrue(ReportingAccess.national(Set.of("GERENCIA_GENERAL")));
        assertFalse(ReportingAccess.national(Set.of("DIRECTOR_OPERACIONES_LATAM","ASISTENTE_COORDINACION","GERENCIA_COMERCIAL")));
    }
}
