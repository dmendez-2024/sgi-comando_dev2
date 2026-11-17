package com.cajamarca.sgi.comando.inventory;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.storage.StorageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.ws.rs.NotFoundException;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RrmmHandoverPhotosTest {
    private final RrmmHandoverPhotos photos = new RrmmHandoverPhotos();
    private final UUID tenant = UUID.randomUUID(), item = UUID.randomUUID(), evidence = UUID.randomUUID();
    private final Map<String,Object> params = new HashMap<>();
    private int updates;

    private void database(java.util.function.Supplier<List<Object[]>> rows) {
        Query query = (Query)Proxy.newProxyInstance(Query.class.getClassLoader(),new Class<?>[]{Query.class},(proxy,method,args)-> {
            return switch (method.getName()) {
                case "setParameter" -> { params.put(args[0].toString(),args[1]); yield proxy; }
                case "setMaxResults" -> proxy;
                case "getResultList" -> rows.get();
                case "executeUpdate" -> { updates++; yield 1; }
                default -> throw new UnsupportedOperationException(method.getName());
            };
        });
        photos.em = (EntityManager)Proxy.newProxyInstance(EntityManager.class.getClassLoader(),new Class<?>[]{EntityManager.class},
            (proxy,method,args)-> { if (method.getName().equals("createNativeQuery")) return query; throw new UnsupportedOperationException(); });
        photos.tenant = new TenantContext() { @Override public UUID instanceCountryId() { return tenant; } };
        photos.mapper = new ObjectMapper();
    }

    @Test void createsStablePhotoGrantAndOmitsWhenNoPublicBaseIsConfigured() {
        var payload = new HashMap<String,Object>();
        payload.put("items",List.of(Map.of("assetId",UUID.randomUUID().toString(),"condition","WITH_ISSUE")));
        photos.publicBaseUrl = Optional.empty();
        assertFalse(photos.enrich(UUID.randomUUID(),payload));
        photos.publicBaseUrl = Optional.of("https://sgi.example/dev.comando/");
        database(()->Collections.singletonList(new Object[]{item,evidence}));
        UUID report = UUID.randomUUID();
        assertTrue(photos.enrich(report,payload));
        String url = ((Map<?,?>)((List<?>)payload.get("items")).getFirst()).get("photoUrl").toString();
        assertTrue(url.startsWith("https://sgi.example/dev.comando"+RrmmHandoverPhotos.PATH+item+"?token="));
        String token = url.substring(url.indexOf("?token=")+7);
        assertEquals(RrmmHandoverPhotos.hash(token),params.get("hash"));
        assertEquals(evidence,params.get("evidence"));
        assertFalse(photos.enrich(report,payload));
        assertEquals(1,updates,"Retries must not rotate a photo URL already shared with RRMM");
    }

    @Test void noEligiblePhotoProducesNoGrant() {
        photos.publicBaseUrl = Optional.of("https://sgi.example");
        database(List::of);
        var payload = new HashMap<String,Object>();
        payload.put("items",List.of(Map.of("assetId",UUID.randomUUID().toString(),"condition","WITH_ISSUE")));
        assertFalse(photos.enrich(UUID.randomUUID(),payload));
        assertEquals(0,updates);
    }

    @Test void goodAssetsNeverCreatePhotoGrants() {
        photos.publicBaseUrl=Optional.of("https://sgi.example");
        photos.mapper=new ObjectMapper();
        // No database is provided: a GOOD item must not even attempt to resolve its photo.
        var payload=new HashMap<String,Object>();
        payload.put("items",List.of(Map.of("assetId",UUID.randomUUID().toString(),"condition","GOOD")));
        assertFalse(photos.enrich(UUID.randomUUID(),payload));
        assertFalse(((Map<?,?>)((List<?>)payload.get("items")).getFirst()).containsKey("photoUrl"));
    }

    @Test void absentOrInvalidTokensFailWithoutDatabaseAndWrongOrRevokedLinksReturn404() {
        assertThrows(NotFoundException.class,()->photos.read(item,null));
        assertThrows(NotFoundException.class,()->photos.read(item,"bad-token"));
        database(List::of);
        String token = RrmmHandoverPhotos.newToken();
        assertThrows(NotFoundException.class,()->photos.read(item,token));
        assertEquals(RrmmHandoverPhotos.hash(token),params.get("hash"));
        assertEquals(item,params.get("id"));
        assertEquals(tenant,params.get("t"));
    }

    @Test void readsOnlyResolvedPhotoAndResourceDisablesCaching() {
        database(()->Collections.singletonList(new Object[]{"evidence","only-this-image.jpg","image/jpeg"}));
        photos.storage = new StorageService() { @Override public byte[] read(String bucket,String key) {
            assertEquals("evidence",bucket); assertEquals("only-this-image.jpg",key); return new byte[]{1,2,3};
        } };
        var resource = new RrmmHandoverPhotoResource(); resource.photos = photos;
        try (var response = resource.content(item,RrmmHandoverPhotos.newToken())) {
            assertArrayEquals(new byte[]{1,2,3},(byte[])response.getEntity());
            assertEquals("image/jpeg",response.getMediaType().toString());
            assertEquals("no-store",response.getHeaderString("Cache-Control"));
            assertEquals("nosniff",response.getHeaderString("X-Content-Type-Options"));
        }
    }

    @Test void validatesPublicBaseAndTokensAreIndependent() {
        String first = RrmmHandoverPhotos.newToken(), second = RrmmHandoverPhotos.newToken();
        assertTrue(first.matches("[A-Za-z0-9_-]{43}")); assertNotEquals(first,second);
        assertEquals(64,RrmmHandoverPhotos.hash(first).length());
        for (String base : List.of("http://sgi.example","/relative","https://user:password@sgi.example","https://sgi.example?x=1","https://sgi.example/#x"))
            assertThrows(IllegalArgumentException.class,()->RrmmHandoverPhotos.photoUrl(base,item,first));
    }
}
