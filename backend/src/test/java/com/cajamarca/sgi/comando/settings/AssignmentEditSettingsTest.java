package com.cajamarca.sgi.comando.settings;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AssignmentEditSettingsTest {
    @Test void missingOrInvalidValueFallsBackToSixtyMinutes() {
        assertEquals(60,AssignmentEditSettings.minutes(null));
        assertEquals(60,AssignmentEditSettings.minutes("abc"));
        assertEquals(60,AssignmentEditSettings.minutes("-5"));
        assertEquals(60,AssignmentEditSettings.minutes("2000"));
    }
    @Test void baseValueIsUsed() {
        assertEquals(0,AssignmentEditSettings.minutes("0"));
        assertEquals(120,AssignmentEditSettings.minutes(" 120 "));
    }
}
