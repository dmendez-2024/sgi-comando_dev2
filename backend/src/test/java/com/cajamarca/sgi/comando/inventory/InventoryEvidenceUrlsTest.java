package com.cajamarca.sgi.comando.inventory;

import com.cajamarca.sgi.comando.common.TenantContext;
import com.cajamarca.sgi.comando.execution.EvidenceObject;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.ServiceUnavailableException;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class InventoryEvidenceUrlsTest {
    private final InventoryEvidenceUrls urls=new InventoryEvidenceUrls();
    private static final String KEY="evidence/2026/11/5a2922ea-8243-481f-af2c-191b657c3d6e/b0bc3816-2eb2-492e-bc9f-19e36d14ece9.jpg";
    private static final UUID PHOTO_ID=UUID.fromString("b0bc3816-2eb2-492e-bc9f-19e36d14ece9");
    private final UUID tenant=UUID.randomUUID(),asset=UUID.randomUUID();

    @Test void savesUrlWithPhotoIdBeforeAnyReliefOrRrmmReportExists() {
        var evidence=new EvidenceObject(); evidence.id=PHOTO_ID; evidence.targetType="INVENTORY_ASSET"; evidence.objectKey=KEY;
        urls.publicBaseUrl=Optional.of("https://apps.cajamarca.ec/dev.comando/");
        // Neither a database nor RRMM is supplied: a freshly uploaded material photo already has its URL.
        urls.assign(evidence);
        assertEquals("https://apps.cajamarca.ec/dev.comando"+InventoryEvidenceUrls.PHOTO_PATH+PHOTO_ID+"/photo",evidence.photoUrl);
        urls.publicBaseUrl=Optional.of("https://other-environment.example/comando");
        urls.assign(evidence);
        assertEquals("https://other-environment.example/comando"+InventoryEvidenceUrls.PHOTO_PATH+PHOTO_ID+"/photo",evidence.photoUrl,"URLs follow the active environment without changing the photo ID");
    }

    @Test void usesTheConfiguredEnvironmentBaseAndNeverPersistsABlobUrl() {
        assertEquals("https://production.example/comando"+InventoryEvidenceUrls.PHOTO_PATH+PHOTO_ID+"/photo",InventoryEvidenceUrls.compose("https://production.example/comando",PHOTO_ID));
        for (String base:List.of("blob:https://apps.cajamarca.ec/123", "http://sgi.example", "https://user:password@sgi.example", "https://sgi.example?x=1"))
            assertThrows(IllegalArgumentException.class,()->InventoryEvidenceUrls.compose(base,PHOTO_ID));
        for (String key:List.of("../private.jpg","evidence/../../file.jpg",KEY+"?token=x",KEY.replace(".jpg",".html"),"evidence/relief/face.jpg"))
            assertFalse(InventoryEvidenceUrls.validKey(key));
        assertThrows(IllegalArgumentException.class,()->InventoryEvidenceUrls.compose("https://sgi.example",null));
    }

    @Test void usesTheExistingFrontendPrefixWithoutAnEnvironmentMap() {
        for (String prefix:List.of("/dev.comando/","/comando/","/qa.comando/","/")) {
            var provider=new InventoryEvidenceUrls();
            provider.publicBaseUrl=Optional.empty();provider.frontendBase=Optional.of(prefix);
            provider.environment="ANOTHER_ENVIRONMENT";
            provider.urlByEnvironment();
            String base="https://apps.cajamarca.ec"+prefix.replaceAll("/+$","");
            assertEquals(base+InventoryEvidenceUrls.PHOTO_PATH+PHOTO_ID+"/photo",provider.forEvidence(PHOTO_ID));
        }
    }

    @Test void explicitPublicUrlRemainsAvailableForCustomDomains() {
        assertEquals(Optional.of("https://custom.example/sgi"),InventoryEvidenceUrls.resolveBase(
            Optional.of(" https://custom.example/sgi/ "),Optional.of("/dev.comando/")));
        assertEquals(Optional.empty(),InventoryEvidenceUrls.resolveBase(Optional.empty(),Optional.empty()));
    }

    @Test void refusesMalformedFrontendPrefixesInsteadOfCreatingAnExternalOrInvalidUrl() {
        for (String prefix:List.of("dev.comando/","//other.example/","/../comando/","/comando?x=1","/comando/#x","/comando//"))
            assertThrows(IllegalArgumentException.class,()->InventoryEvidenceUrls.resolveBase(Optional.empty(),Optional.of(prefix)));
    }

    @Test void ensureUpdatesASavedDevelopmentUrlWhenTheActiveBaseChanges() {
        urls.publicBaseUrl=Optional.of("https://apps.cajamarca.ec/comando");
        urls.tenant=new TenantContext(){@Override public UUID instanceCountryId(){return tenant;}};
        Map<String,Object> updated=new HashMap<>();
        urls.em=(EntityManager)Proxy.newProxyInstance(EntityManager.class.getClassLoader(),new Class<?>[]{EntityManager.class},
            (proxy,method,args)-> {
                String sql=args[0].toString();
                return Proxy.newProxyInstance(Query.class.getClassLoader(),new Class<?>[]{Query.class},(q,m,a)->switch(m.getName()) {
                    case "setParameter" -> {if(sql.startsWith("update"))updated.put(a[0].toString(),a[1]);yield q;}
                    case "getResultList" -> Collections.singletonList(new Object[]{KEY,"https://apps.cajamarca.ec/dev.comando"+InventoryEvidenceUrls.PHOTO_PATH+PHOTO_ID+"/photo"});
                    case "executeUpdate" -> 1;
                    default -> throw new UnsupportedOperationException(m.getName());
                });
            });
        String expected="https://apps.cajamarca.ec/comando"+InventoryEvidenceUrls.PHOTO_PATH+PHOTO_ID+"/photo";
        assertEquals(expected,urls.ensure(PHOTO_ID));
        assertEquals(expected,updated.get("url"));assertEquals(PHOTO_ID,updated.get("id"));assertEquals(tenant,updated.get("t"));
    }

    @Test void missingBaseFailsExplicitlyAndNonMaterialPhotosAreUnaffected() {
        urls.publicBaseUrl=Optional.empty();
        var material=new EvidenceObject();material.targetType="INVENTORY_ASSET";material.objectKey=KEY;
        assertThrows(ServiceUnavailableException.class,()->urls.assign(material));
        var other=new EvidenceObject();other.targetType="PATROL_CHECKPOINT";other.objectKey=KEY;
        assertDoesNotThrow(()->urls.assign(other));assertNull(other.photoUrl);
    }

    @Test void upgradesLegacyObjectKeyUrlOnAnUploadRetry() {
        urls.publicBaseUrl=Optional.of("https://apps.cajamarca.ec/dev.comando");
        var evidence=new EvidenceObject();evidence.id=PHOTO_ID;evidence.targetType="INVENTORY_ASSET";
        evidence.objectKey=KEY;evidence.photoUrl="https://apps.cajamarca.ec/dev.comando/"+KEY;
        urls.assign(evidence);
        assertEquals("https://apps.cajamarca.ec/dev.comando"+InventoryEvidenceUrls.PHOTO_PATH+PHOTO_ID+"/photo",evidence.photoUrl);
    }

    @Test void copiesSavedUrlsForGoodAndDamagedItemsWithoutChangingTheirConditions() {
        UUID second=UUID.randomUUID();
        String firstUrl="https://sgi.example"+InventoryEvidenceUrls.PHOTO_PATH+PHOTO_ID+"/photo", secondUrl="https://sgi.example"+InventoryEvidenceUrls.PHOTO_PATH+UUID.randomUUID()+"/photo";
        urls.mapper=new ObjectMapper();
        urls.tenant=new TenantContext(){@Override public UUID instanceCountryId(){return tenant;}};
        Query query=(Query)Proxy.newProxyInstance(Query.class.getClassLoader(),new Class<?>[]{Query.class},(proxy,method,args)->switch(method.getName()) {
            case "setParameter" -> proxy;
            case "getResultList" -> List.of(new Object[]{asset,firstUrl},new Object[]{second,secondUrl});
            default -> throw new UnsupportedOperationException(method.getName());
        });
        urls.em=(EntityManager)Proxy.newProxyInstance(EntityManager.class.getClassLoader(),new Class<?>[]{EntityManager.class},
            (proxy,method,args)->query);
        var payload=new HashMap<String,Object>();
        payload.put("items",List.of(Map.of("assetId",asset.toString(),"condition","GOOD"),Map.of("assetId",second.toString(),"condition","DAMAGED")));
        UUID report=UUID.randomUUID();assertTrue(urls.copyToReport(report,payload));
        var items=urls.mapper.valueToTree(payload).path("items");
        assertEquals(firstUrl,items.get(0).path("photoUrl").asText());assertEquals("GOOD",items.get(0).path("condition").asText());
        assertEquals(secondUrl,items.get(1).path("photoUrl").asText());assertEquals("DAMAGED",items.get(1).path("condition").asText());
        assertFalse(urls.copyToReport(report,payload));
        var legacy=urls.mapper.createObjectNode();
        legacy.putArray("items").addObject().put("assetId",asset.toString()).put("condition","GOOD").put("photoUrl","https://sgi.example/"+KEY);
        var oldPayload=new HashMap<String,Object>(urls.mapper.convertValue(legacy,Map.class));
        assertTrue(urls.copyToReport(report,oldPayload));
        assertEquals(firstUrl,urls.mapper.valueToTree(oldPayload).path("items").get(0).path("photoUrl").asText());
    }

    @Test void refusesTraversalAndUnknownPhotoWithoutReadingStorage() {
        assertThrows(NotFoundException.class,()->urls.read("evidence/../../private"));
        assertThrows(NotFoundException.class,()->urls.read((UUID)null));
        urls.tenant=new TenantContext(){@Override public UUID instanceCountryId(){return tenant;}};
        Query query=(Query)Proxy.newProxyInstance(Query.class.getClassLoader(),new Class<?>[]{Query.class},(proxy,method,args)->switch(method.getName()) {
            case "setParameter","setMaxResults" -> proxy;
            case "getResultList" -> List.of();
            default -> throw new UnsupportedOperationException(method.getName());
        });
        urls.em=(EntityManager)Proxy.newProxyInstance(EntityManager.class.getClassLoader(),new Class<?>[]{EntityManager.class},(proxy,method,args)->query);
        assertThrows(NotFoundException.class,()->urls.read(KEY));
        assertThrows(NotFoundException.class,()->urls.read(UUID.randomUUID()));
    }
}
