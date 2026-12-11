package com.cajamarca.sgi.comando.operator;

import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;
import static org.junit.jupiter.api.Assertions.*;

class MonitorAlarmPushTest {
    @Test void vapidTokenUsesMatchingP256SignatureAndAudience() throws Exception {
        var generator=KeyPairGenerator.getInstance("EC");
        generator.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
        var pair=generator.generateKeyPair();
        var push=new MonitorAlarmPush();
        push.privateKey=Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded());
        push.subject="mailto:monitoreo@example.org";
        String token=push.jwt("https://fcm.googleapis.com");
        String[] parts=token.split("\\.");
        assertEquals(3,parts.length);
        String payload=new String(Base64.getUrlDecoder().decode(parts[1]),StandardCharsets.UTF_8);
        assertTrue(payload.contains("\"aud\":\"https://fcm.googleapis.com\""));
        var verifier=Signature.getInstance("SHA256withECDSAinP1363Format");
        verifier.initVerify(pair.getPublic());
        verifier.update((parts[0]+"."+parts[1]).getBytes(StandardCharsets.UTF_8));
        assertTrue(verifier.verify(Base64.getUrlDecoder().decode(parts[2])));
    }
}
