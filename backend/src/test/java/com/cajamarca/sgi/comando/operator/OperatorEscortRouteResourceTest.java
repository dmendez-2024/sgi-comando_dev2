package com.cajamarca.sgi.comando.operator;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.ws.rs.BadRequestException;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class OperatorEscortRouteResourceTest {
    private final ObjectMapper mapper=new ObjectMapper();

    private ObjectNode point(String kind,int order) {
        return mapper.createObjectNode().put("pointId",UUID.randomUUID().toString()).put("kind",kind)
            .put("order",order).put("name","Punto "+order).put("description","")
            .put("latitude",-2.17).put("longitude",-79.92);
    }

    @Test void aceptaQuinceHitosEntreInicioYFin() {
        ArrayNode points=mapper.createArrayNode().add(point("START",0));
        for(int i=1;i<=15;i++) points.add(point("WAYPOINT",i));
        points.add(point("FINISH",16));
        assertEquals(17,OperatorEscortRouteResource.parsePoints(points).size());
    }

    @Test void rechazaHitoDieciseisYFinFueraDeOrden() {
        ArrayNode points=mapper.createArrayNode().add(point("START",0));
        for(int i=1;i<=16;i++) points.add(point("WAYPOINT",i));
        points.add(point("FINISH",17));
        assertThrows(BadRequestException.class,()->OperatorEscortRouteResource.parsePoints(points));
        ArrayNode invalid=mapper.createArrayNode().add(point("START",0)).add(point("FINISH",1)).add(point("WAYPOINT",2));
        assertThrows(BadRequestException.class,()->OperatorEscortRouteResource.parsePoints(invalid));
    }

    @Test void rechazaCoordenadasYNombreInvalidos() {
        ArrayNode invalidCoordinate=mapper.createArrayNode().add(point("START",0).put("latitude",91));
        assertThrows(BadRequestException.class,()->OperatorEscortRouteResource.parsePoints(invalidCoordinate));
        ArrayNode invalidName=mapper.createArrayNode().add(point("START",0).put("name","  "));
        assertThrows(BadRequestException.class,()->OperatorEscortRouteResource.parsePoints(invalidName));
    }

    @Test void cierreSinCompletedSeAsumeCompleto() {
        OperatorEscortRouteResource.Closure closure=OperatorEscortRouteResource.closure(mapper.createObjectNode().put("finishedAt","2026-12-16T10:00:00Z"));
        assertTrue(closure.completed());
        assertNull(closure.observation());
    }

    @Test void cierreIncompletoExigeObservacion() {
        ObjectNode sinObservacion=mapper.createObjectNode().put("completed",false);
        assertThrows(BadRequestException.class,()->OperatorEscortRouteResource.closure(sinObservacion));
        ObjectNode corta=mapper.createObjectNode().put("completed",false).put("observation","corta");
        assertThrows(BadRequestException.class,()->OperatorEscortRouteResource.closure(corta));
        OperatorEscortRouteResource.Closure ok=OperatorEscortRouteResource.closure(
            mapper.createObjectNode().put("completed",false).put("observation","  Traslado cancelado por el cliente  "));
        assertFalse(ok.completed());
        assertEquals("Traslado cancelado por el cliente",ok.observation());
    }

    @Test void cierreRechazaCompletedNoBooleanoYObservacionLarga() {
        assertThrows(BadRequestException.class,()->OperatorEscortRouteResource.closure(mapper.createObjectNode().put("completed","no")));
        ObjectNode larga=mapper.createObjectNode().put("completed",false).put("observation","x".repeat(501));
        assertThrows(BadRequestException.class,()->OperatorEscortRouteResource.closure(larga));
    }
}
