package com.cajamarca.sgi.comando.operator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

/** Interconexión exclusiva de alertas de coacción del operador. */
@Path("/api/v1/operator/duress/alerts")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class OperatorDuressResource {
    @Inject OperatorResource operator;

    @POST @Transactional @Consumes(MediaType.APPLICATION_JSON)
    public ObjectNode create(JsonNode batch) {
        return operator.submitDuressAlert(batch);
    }
}
