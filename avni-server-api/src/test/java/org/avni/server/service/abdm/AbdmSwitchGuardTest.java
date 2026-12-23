package org.avni.server.service.abdm;

import org.avni.server.dao.externalSystem.ExternalSystemConfigRepository;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.extenalSystem.ExternalSystemConfig;
import org.avni.server.domain.extenalSystem.SystemName;
import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

// An organisation with no Eka settings cannot have an ABDM switch turned on; one with them can.
public class AbdmSwitchGuardTest {
    private static final long ORG = 7L;
    private ExternalSystemConfigRepository repository;
    private AbdmSwitchGuard guard;

    @Before
    public void setUp() {
        repository = mock(ExternalSystemConfigRepository.class);
        guard = new AbdmSwitchGuard(repository);
    }

    private void ekaSettings(boolean voided) {
        ExternalSystemConfig row = new ExternalSystemConfig();
        row.setVoided(voided);
        when(repository.findBySystemNameAndOrganisationId(SystemName.Eka, ORG)).thenReturn(row);
    }

    @Test
    public void withNoEkaSettingsTurningASwitchOnIsRefusedWithTheReason() {
        for (String key : List.of("enableAbha", "enableAbdmRecordSharing")) {
            JsonObject incoming = new JsonObject().with(key, true).with("enableComments", true);
            assertEquals(key, Optional.of(AbdmSwitchGuard.NO_EKA_SETTINGS), guard.refusal(incoming, new JsonObject(), ORG));
            assertEquals("the request is left as it came", new JsonObject().with(key, true).with("enableComments", true), incoming);
        }
        assertFalse(guard.available(ORG));
    }

    @Test
    public void voidedEkaSettingsCountAsNone() {
        ekaSettings(true);
        assertTrue(guard.refusal(new JsonObject().with("enableAbha", true), null, ORG).isPresent());
    }

    @Test
    public void withEkaSettingsTheSwitchesAreTaken() {
        ekaSettings(false);
        JsonObject incoming = new JsonObject().with("enableAbha", true).with("enableAbdmRecordSharing", true);
        assertEquals(Optional.empty(), guard.refusal(incoming, new JsonObject(), ORG));
        assertTrue(guard.available(ORG));
    }

    @Test
    public void switchingOffAndASwitchAlreadyOnAreTakenWithoutEkaSettings() {
        JsonObject on = new JsonObject().with("enableAbha", true);
        assertEquals(Optional.empty(), guard.refusal(new JsonObject().with("enableAbha", false), on, ORG));
        assertEquals(Optional.empty(), guard.refusal(new JsonObject().with("enableAbha", true).with("enableComments", true), on, ORG));
    }

    @Test
    public void aRequestThatTouchesNoSwitchReadsNoEkaSettings() {
        assertEquals(Optional.empty(), guard.refusal(new JsonObject().with("enableComments", true), new JsonObject(), ORG));
        assertEquals(Optional.empty(), guard.refusal(null, null, ORG));
        verifyNoInteractions(repository);
    }
}
