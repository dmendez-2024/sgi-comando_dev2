package com.cajamarca.sgi.comando.consignments;

import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Códigos PRO-CON / CON correlativos por país, sin repetir aunque dos coordinadores creen a la vez. */
@QuarkusTest
class ConsignmentCodeGenerationTest {
    @Inject EntityManager em;

    void sql(String sql,Object... args){
        var q=em.createNativeQuery(sql);for(int i=0;i<args.length;i++)q.setParameter(i+1,args[i]);q.executeUpdate();
    }
    /** Tablas temporales que tapan las reales dentro de la transacción: no se modifica ningún dato compartido. */
    void isolatedTables(){
        for(String table:new String[]{"consignment","consignment_protocol"})
            sql("create temp table "+table+" on commit drop as select * from public."+table+" with no data");
    }

    @Test void elSiguienteCodigoEsElMayorDelPaisMasUno() {
        UUID tenant=UUID.randomUUID(),other=UUID.randomUUID();
        QuarkusTransaction.requiringNew().run(()->{
            isolatedTables();
            assertEquals("PRO-CON-0001",ConsignmentResource.nextProtocolCode(em,tenant));
            assertEquals("CON-000001",ConsignmentResource.nextConsignmentCode(em,tenant));
            // Huecos, versiones con el mismo código, códigos de otro país y códigos con otro formato no cuentan como "el siguiente".
            sql("insert into consignment_protocol(id,instance_country_id,code,name) values (?1,?2,'PRO-CON-0009','A'),(?3,?2,'PRO-CON-0010','B'),(?4,?2,'PRO-CON-0010','B v2'),(?5,?2,'OTRO','C'),(?6,?7,'PRO-CON-0500','D')",
                UUID.randomUUID(),tenant,UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),other);
            sql("insert into consignment(id,instance_country_id,code,title,instruction,priority) values (?1,?2,'CON-000099','A','x','HIGH'),(?3,?2,'CON-000099','A v2','x','HIGH'),(?4,?5,'CON-009999','B','x','HIGH')",
                UUID.randomUUID(),tenant,UUID.randomUUID(),UUID.randomUUID(),other);
            assertEquals("PRO-CON-0011",ConsignmentResource.nextProtocolCode(em,tenant));
            assertEquals("CON-000100",ConsignmentResource.nextConsignmentCode(em,tenant));
            assertEquals("PRO-CON-0501",ConsignmentResource.nextProtocolCode(em,other));
            // Más de 4 dígitos sigue siendo correlativo.
            sql("insert into consignment_protocol(id,instance_country_id,code,name) values (?1,?2,'PRO-CON-12345','E')",UUID.randomUUID(),tenant);
            assertEquals("PRO-CON-12346",ConsignmentResource.nextProtocolCode(em,tenant));
        });
    }

    @Test void dosCreacionesSimultaneasDelMismoPaisSeEsperan() throws Exception {
        UUID tenant=UUID.randomUUID(),other=UUID.randomUUID();
        CountDownLatch locked=new CountDownLatch(1);
        var first=CompletableFuture.runAsync(()->QuarkusTransaction.requiringNew().run(()->{
            ConsignmentResource.lockCodes(em,tenant);
            locked.countDown();
            try{Thread.sleep(1500);}catch(InterruptedException e){Thread.currentThread().interrupt();}
        }));
        assertTrue(locked.await(10,TimeUnit.SECONDS));
        long otherCountry=timed(other);
        long sameCountry=timed(tenant);
        first.get(10,TimeUnit.SECONDS);
        assertTrue(otherCountry<1000,"Otro país no espera: "+otherCountry+" ms");
        assertTrue(sameCountry>=1000,"El mismo país espera a que la primera transacción termine: "+sameCountry+" ms");
    }

    private long timed(UUID tenant) throws Exception {
        long start=System.nanoTime();
        CompletableFuture.runAsync(()->QuarkusTransaction.requiringNew().run(()->ConsignmentResource.lockCodes(em,tenant))).get(10,TimeUnit.SECONDS);
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
    }
}
