package com.cajamarca.sgi.comando.inventory;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Tarjetas Con novedad, Dañado y No encontrado = condición del último relevo de cada activo, sin restricción al día
 * (regla de Gerencia del 17/12/2026). Fechas fijas en America/Guayaquil; ningún resultado depende del reloj.
 */
class MaterialResourcesLastReliefTest {
    private static final ZoneId GYE=ZoneId.of("America/Guayaquil");
    private static Instant at(String local){return LocalDateTime.parse(local).atZone(GYE).toInstant();}
    private static MaterialResourcesResource.Relief local(String condition,String when){
        return new MaterialResourcesResource.Relief(condition,null,at(when),"COMANDO");
    }
    /** Cuenta como la ruta de activos identificados: una tarjeta por activo, según su último relevo aplicable. */
    private static Map<String,Integer> cards(List<MaterialResourcesResource.Relief> reliefs){
        Map<String,Integer> out=new HashMap<>(Map.of("withIssue",0,"damaged",0,"missing",0));
        for(var r:reliefs){String card=r==null?null:MaterialResourcesResource.reliefCard(r.condition(),r.reportedAt());if(card!=null)out.merge(card,1,Integer::sum);}
        return out;
    }

    @Test void lastReliefCountsWithoutRestrictingToToday() {
        var a=local("DAMAGED","2026-12-16T23:59");       // A: de ayer a las 23:59, sigue Dañado
        var b=local("MISSING","2026-12-10T08:00");       // B: de hace una semana
        var c=local("WITH_ISSUE","2026-12-14T08:00");    // C
        var d=local("GOOD","2026-12-17T07:00");          // D: Dañado el 15, Conforme el 17 (el último relevo es el que cuenta)
        MaterialResourcesResource.Relief e=null;         // E: sin verificación
        var all=java.util.Arrays.asList(a,b,c,d,e);
        assertEquals(Map.of("withIssue",1,"damaged",1,"missing",1),cards(all));
        assertEquals("damaged",MaterialResourcesResource.reliefCard(a.condition(),a.reportedAt()));
        assertEquals("missing",MaterialResourcesResource.reliefCard(b.condition(),b.reportedAt()));
        assertEquals("withIssue",MaterialResourcesResource.reliefCard(c.condition(),c.reportedAt()));
        assertNull(MaterialResourcesResource.reliefCard(d.condition(),d.reportedAt()));
        // La regla no usa el reloj: el 18/12 sin relevos nuevos, las mismas cifras y las fechas originales.
        assertEquals(at("2026-12-16T23:59"),a.reportedAt());
    }

    @Test void aNewerReliefReplacesThePreviousCondition() {
        var a=local("GOOD","2026-12-18T07:00");          // A pasa a Conforme
        var b=local("DAMAGED","2026-12-18T08:00");       // B: de No encontrado a Dañado
        var c=local("WITH_ISSUE","2026-12-14T08:00");
        assertEquals(Map.of("withIssue",1,"damaged",1,"missing",0),cards(List.of(a,b,c)));
    }

    @Test void aConditionWithoutAValidDateIsNotAVerification() {
        // SIC: RRMM sin fecha de relevo: no se presenta ni se cuenta como verificada.
        assertNull(MaterialResourcesResource.applicableRelief(null,"NOT_FOUND","x",null));
        assertNull(MaterialResourcesResource.reliefCard("DAMAGED",null));
        assertNull(MaterialResourcesResource.reliefCard(null,at("2026-12-17T08:00")));
        // Con fecha válida sí: NOT_FOUND de RRMM es No encontrado en Comando, con su fecha real.
        var rrmm=MaterialResourcesResource.applicableRelief(null,"NOT_FOUND","x",at("2026-12-10T08:00"));
        assertEquals("MISSING",rrmm.condition());assertEquals("RRMM",rrmm.source());assertEquals(at("2026-12-10T08:00"),rrmm.reportedAt());
        assertEquals("missing",MaterialResourcesResource.reliefCard(rrmm.condition(),rrmm.reportedAt()));
    }

    @Test void comandoReliefKeepsPriorityOverRrmm() {
        var comando=local("GOOD","2026-12-17T07:00");
        var chosen=MaterialResourcesResource.applicableRelief(comando,"DAMAGED","daño anterior",at("2026-12-15T08:00"));
        assertSame(comando,chosen);
        assertNull(MaterialResourcesResource.reliefCard(chosen.condition(),chosen.reportedAt()));
    }

    @Test void onlyTheThreeExactConditionsHaveACard() {
        for(String c:new String[]{"GOOD","REPLACED","NOT_VERIFIED"})assertNull(MaterialResourcesResource.reliefCard(c,at("2026-12-17T08:00")),c);
        assertEquals("withIssue",MaterialResourcesResource.reliefCard(MaterialResourcesResource.comandoCondition("OBSERVATION"),at("2026-12-17T08:00")));
    }
}
