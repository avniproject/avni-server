package org.avni.server.service.consent;

import org.avni.server.domain.JsonObject;
import org.junit.Test;

import static org.junit.Assert.*;

public class SubjectTypeConsentSettingsTest {
    private static JsonObject incoming() {
        return new JsonObject().with("displayPlannedEncounters", false)
                .with("consentRequired", true).with("consentSwitchedOnDateTime", "2030-01-01T00:00:00.000Z")
                .with("minorGuardianAllowed", true).with("disabilityGuardianAllowed", true);
    }

    private static JsonObject stored() {
        return new JsonObject().with("displayPlannedEncounters", true)
                .with("consentRequired", false).with("consentSwitchedOnDateTime", "2026-12-01T00:00:00.000Z")
                .with("minorGuardianAllowed", false);
    }

    @Test
    public void incomingConsentKeysAreDropped() {
        JsonObject kept = SubjectTypeConsentSettings.keepStoredConsentKeys(incoming(), new JsonObject());
        assertFalse(kept.containsKey("consentRequired"));
        assertFalse(kept.containsKey("consentSwitchedOnDateTime"));
        assertFalse(kept.containsKey("minorGuardianAllowed"));
        assertFalse(kept.containsKey("disabilityGuardianAllowed"));
    }

    @Test
    public void storedConsentKeysAreKept() {
        JsonObject kept = SubjectTypeConsentSettings.keepStoredConsentKeys(incoming(), stored());
        assertEquals(false, kept.get("consentRequired"));
        assertEquals("2026-12-01T00:00:00.000Z", kept.get("consentSwitchedOnDateTime"));
        assertEquals(false, kept.get("minorGuardianAllowed"));
        assertFalse("a key never stored is not taken from the request", kept.containsKey("disabilityGuardianAllowed"));
    }

    @Test
    public void newSubjectTypeGetsNoConsentKeys() {
        JsonObject kept = SubjectTypeConsentSettings.keepStoredConsentKeys(incoming(), null);
        assertEquals(new JsonObject().with("displayPlannedEncounters", false), kept);
    }

    @Test
    public void otherSettingsPassThrough() {
        JsonObject kept = SubjectTypeConsentSettings.keepStoredConsentKeys(incoming(), stored());
        assertEquals(false, kept.get("displayPlannedEncounters"));
        assertEquals(new JsonObject().with("displayPlannedEncounters", true), SubjectTypeConsentSettings.withoutConsentKeys(stored()));
        assertNull(SubjectTypeConsentSettings.withoutConsentKeys(null));
    }

    @Test
    public void neitherInputIsMutated() {
        JsonObject incoming = incoming();
        JsonObject stored = stored();
        JsonObject kept = SubjectTypeConsentSettings.keepStoredConsentKeys(incoming, stored);
        SubjectTypeConsentSettings.withoutConsentKeys(stored);
        assertEquals(incoming(), incoming);
        assertEquals(stored(), stored);
        assertNotSame(incoming, kept);
    }
}
