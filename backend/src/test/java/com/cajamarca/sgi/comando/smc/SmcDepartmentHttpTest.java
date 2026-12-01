package com.cajamarca.sgi.comando.smc;

import com.cajamarca.sgi.comando.interconnections.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

/** HTTP local: CORE resuelto, OpenBao, IDENT y SMC simulados; nunca contacta SMC real. */
class SmcDepartmentHttpTest {
    @TempDir Path dir;
    IntegrationRequest request() {
        var r=new IntegrationRequest();r.body=java.util.Map.of("eventId","event-local","department","local","revision",1);
        r.idempotencyKey="event-local";r.correlationId="event-local";r.requireOpenBaoCredentials=true;
        r.requireOAuth2ClientCredentials=true;r.expectedMethod="POST";r.expectedPath="/api/v1/department-metrics";return r;
    }
    void resolver(SmcOpenBaoTest.Harness h,String method,String path,String auth) throws Exception {
        var cfg=new ResolvedInterconnection();cfg.interconnectionId="SGI_COM_SMC_0003_v001";cfg.targetProgramId="SMC";
        cfg.baseUrl="http://127.0.0.1:"+h.server.getAddress().getPort();cfg.path=path;cfg.method=method;cfg.protocol="HTTP";
        cfg.authType=auth;cfg.credentialRef="vault:kv/data/local-test/smc";cfg.maxRetries=1;
        SmcOpenBaoTest.set(h.executor,"coreResolver",new CoreInterconnectionResolver(){
            @Override public ResolvedInterconnection resolve(String id,String iface,UUID pe){return cfg;}
        });
    }
    @Test void refusesWrongCoreRouteBeforeReadingSecret() throws Exception {
        try(var h=new SmcOpenBaoTest.Harness(dir,"OAUTH2_CLIENT_CREDENTIALS","vault:kv/data/local-test/smc")) {
            resolver(h,"GET","/api/v1/employees/example/kpis/current","OAUTH2_CLIENT_CREDENTIALS");
            assertEquals("CORE_CONTRACT_MISMATCH",assertThrows(InterconnectionException.class,
                ()->h.executor.execute("SGI_COM_SMC_0003_v001",null,request())).code());
            assertEquals(0,h.secretReads.get());
        }
    }
    @Test void sendsPostWithStableIdAcross503Retry() throws Exception {
        String key="sgi.m2m.client-id.SMC",previous=System.getProperty(key);System.setProperty(key,"local-smc-client");
        try(var h=new SmcOpenBaoTest.Harness(dir,"OAUTH2_CLIENT_CREDENTIALS","vault:kv/data/local-test/smc")) {
            resolver(h,"POST","/dev.smc/api/v1/department-metrics","OAUTH2_CLIENT_CREDENTIALS");
            AtomicInteger calls=new AtomicInteger();AtomicReference<String> id=new AtomicReference<>(),body=new AtomicReference<>();
            h.server.createContext("/dev.smc/api/v1/department-metrics",e->{
                String current=e.getRequestHeaders().getFirst("Idempotency-Key"), content=new String(e.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
                if(calls.incrementAndGet()==1){id.set(current);body.set(content);SmcOpenBaoTest.reply(e,503,"{}");}
                else {assertEquals(id.get(),current);assertEquals(body.get(),content);SmcOpenBaoTest.reply(e,201,"{\"accepted\":true,\"smcMetricId\":\"15\",\"revision\":1}");}
            });
            assertEquals(201,h.executor.execute("SGI_COM_SMC_0003_v001",null,request()).statusCode);
            assertEquals(2,calls.get());assertEquals(1,h.secretReads.get());assertEquals(1,h.tokenCalls.get());
        } finally {if(previous==null)System.clearProperty(key);else System.setProperty(key,previous);}
    }
}
