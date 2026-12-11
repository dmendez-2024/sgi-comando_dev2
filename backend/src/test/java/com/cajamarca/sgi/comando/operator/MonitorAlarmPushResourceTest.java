package com.cajamarca.sgi.comando.operator;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MonitorAlarmPushResourceTest {
    @Test void acceptsOnlyKnownHttpsPushProviders() {
        assertTrue(MonitorAlarmPushResource.allowedEndpoint("https://fcm.googleapis.com/fcm/send/example"));
        assertTrue(MonitorAlarmPushResource.allowedEndpoint("https://updates.push.services.mozilla.com/wpush/v2/example"));
        assertFalse(MonitorAlarmPushResource.allowedEndpoint("http://fcm.googleapis.com/fcm/send/example"));
        assertFalse(MonitorAlarmPushResource.allowedEndpoint("https://localhost/internal"));
        assertFalse(MonitorAlarmPushResource.allowedEndpoint("https://fcm.googleapis.com.evil.example/"));
        assertFalse(MonitorAlarmPushResource.allowedEndpoint("https://fcm.googleapis.com:8443/"));
    }
}
