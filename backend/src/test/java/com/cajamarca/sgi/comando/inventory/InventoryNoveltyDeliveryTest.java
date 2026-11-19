package com.cajamarca.sgi.comando.inventory;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class InventoryNoveltyDeliveryTest {
    @Test void queuedGoodReportBecomesNotRequiredWithoutCallingRrmmOrCreatingPhotoLinks() throws Exception {
        var service=new InventoryService();
        service.mapper=new ObjectMapper();
        // rrmm and photos are deliberately absent: neither may be used for a report without novelties.
        String original=service.mapper.writeValueAsString(Map.of("items",List.of(
            Map.of("code","ACT-00000001","condition","GOOD","observation","Verificado"))));
        List<String> updates=new ArrayList<>();
        service.em=(EntityManager)Proxy.newProxyInstance(EntityManager.class.getClassLoader(),new Class<?>[]{EntityManager.class},
            (proxy,method,args)-> {
                assertEquals("createNativeQuery",method.getName());
                String sql=args[0].toString();
                return Proxy.newProxyInstance(Query.class.getClassLoader(),new Class<?>[]{Query.class},(q,m,a)->switch(m.getName()) {
                    case "setParameter" -> q;
                    case "getResultList" -> Collections.singletonList(new Object[]{UUID.randomUUID(),original,0});
                    case "executeUpdate" -> {updates.add(sql);yield 1;}
                    default -> throw new UnsupportedOperationException(m.getName());
                });
            });
        var deliver=InventoryService.class.getDeclaredMethod("deliver",UUID.class);
        deliver.setAccessible(true);
        deliver.invoke(service,UUID.randomUUID());
        assertEquals(1,updates.size());
        assertTrue(updates.getFirst().contains("delivery_status='NOT_REQUIRED'"));
        assertFalse(updates.getFirst().contains("payload_json="),"Keep the complete original local inventory");
    }
}
