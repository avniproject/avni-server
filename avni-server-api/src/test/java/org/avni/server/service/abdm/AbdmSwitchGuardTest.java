package org.avni.server.service.abdm;

import org.avni.server.dao.externalSystem.ExternalSystemConfigRepository;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.extenalSystem.ExternalSystemConfig;
import org.avni.server.domain.extenalSystem.SystemName;
import org.junit.Before;
import org.junit.Test;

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
    public void withNoEkaSettingsASwitchTurnedOnIsDroppedAndTheRestOfTheRequestKept() {
        JsonObject incoming = new JsonObject().with("enableAbha", true).with("enableAbdmRecordSharing", true).with("enableComments", true);
        guard.dropSwitchOnWhereUnavailable(incoming, new JsonObject(), ORG);
        assertFalse(incoming.containsKey("enableAbha"));
        assertFalse(incoming.containsKey("enableAbdmRecordSharing"));
        assertEquals(true, incoming.get("enableComments"));
        assertFalse(guard.available(ORG));
    }

    @Test
    public void voidedEkaSettingsCountAsNone() {
        ekaSettings(true);
        JsonObject incoming = new JsonObject().with("enableAbha", true);
        guard.dropSwitchOnWhereUnavailable(incoming, null, ORG);
        assertFalse(incoming.containsKey("enableAbha"));
    }

    @Test
    public void withEkaSettingsTheSwitchesAreTaken() {
        ekaSettings(false);
        JsonObject incoming = new JsonObject().with("enableAbha", true).with("enableAbdmRecordSharing", true);
        guard.dropSwitchOnWhereUnavailable(incoming, new JsonObject(), ORG);
        assertEquals(true, incoming.get("enableAbha"));
        assertEquals(true, incoming.get("enableAbdmRecordSharing"));
        assertTrue(guard.available(ORG));
    }

    @Test
    public void switchingOffAndASwitchAlreadyOnAreTakenWithoutEkaSettings() {
        JsonObject off = new JsonObject().with("enableAbha", false);
        guard.dropSwitchOnWhereUnavailable(off, new JsonObject().with("enableAbha", true), ORG);
        assertEquals(false, off.get("enableAbha"));
        JsonObject stillOn = new JsonObject().with("enableAbha", true);
        guard.dropSwitchOnWhereUnavailable(stillOn, new JsonObject().with("enableAbha", true), ORG);
        assertEquals(true, stillOn.get("enableAbha"));
    }

    @Test
    public void aRequestThatTouchesNoSwitchReadsNoEkaSettings() {
        guard.dropSwitchOnWhereUnavailable(new JsonObject().with("enableComments", true), new JsonObject(), ORG);
        guard.dropSwitchOnWhereUnavailable(null, null, ORG);
        verifyNoInteractions(repository);
    }
}
