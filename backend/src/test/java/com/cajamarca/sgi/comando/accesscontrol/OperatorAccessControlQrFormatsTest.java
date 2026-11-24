package com.cajamarca.sgi.comando.accesscontrol;

import jakarta.ws.rs.BadRequestException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OperatorAccessControlQrFormatsTest {
    @Test void acceptsLegacyMd5OfIdentification() {
        assertTrue(OperatorAccessControlResource.isLegacyQr("4bd4910016110204010b0f98f3005f43"));
        assertTrue(OperatorAccessControlResource.isLegacyQr("4BD4910016110204010B0F98F3005F43"));
        assertFalse(OperatorAccessControlResource.isLegacyQr("0941252710"));
        assertFalse(OperatorAccessControlResource.isLegacyQr("0".repeat(64)));
    }

    @Test void acceptsExistingSgiTokenAndHashesItsBytes() {
        String qr = "SGI-WL1." + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]);
        assertFalse(OperatorAccessControlResource.isLegacyQr(qr));
        assertEquals("66687aadf862bd776c8fc18b8e9f8e20089714856ee233b3902a591d0d5f2925",
            OperatorAccessControlResource.hashQr(qr));
        assertThrows(BadRequestException.class, () -> OperatorAccessControlResource.hashQr("SGI-WL1.invalid"));
    }
}
