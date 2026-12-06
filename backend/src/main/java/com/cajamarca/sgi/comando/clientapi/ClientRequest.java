package com.cajamarca.sgi.comando.clientapi;

import java.time.Instant;
import java.util.UUID;

/**
 * Consulta del CCC ya validada: token M2M, encabezados del ecosistema y contexto del usuario. Lo arma
 * {@link ClientApiGuard} antes de tocar un dato.
 *
 * @param interfaceId     interconexión del servicio (SGI_CCC_SGI_COM_00nn_v001)
 * @param tenant          Instancia País de este despliegue (= X-Instance-Country-Id)
 * @param serviceClientId client_id del token M2M (credencial del CCC en IDENT)
 * @param subject         X-User-Subject (sub de IDENT): actor de la consulta y dueño de las URL firmadas
 * @param email           X-User-Email (solo auditoría)
 * @param role            X-User-Role
 * @param personaId       X-User-Persona-Id tal como llegó (solo auditoría para los roles nacionales)
 * @param scope           alcance que aplicó Comando
 * @param now             hora de Comando al recibir la consulta
 */
record ClientRequest(String interfaceId, String correlationId, UUID tenant, String serviceClientId, String subject,
                     String email, String role, String personaId, ClientScope scope, Instant now) {}
