package org.avni.server.service.abdm.hiu;

import com.fasterxml.jackson.databind.JsonNode;
import org.avni.server.service.abdm.AbdmJson;
import org.avni.server.service.abdm.hip.AbdmRequestException;
import org.junit.Before;
import org.junit.Test;
import org.mockito.InOrder;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.avni.server.service.abdm.hip.AbdmTestSupport.HIU_ID;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class AbdmHiuDataServiceTest {
    private static final String BUNDLE = "{\"resourceType\":\"Bundle\",\"type\":\"document\"}";

    private final AbdmHiuStore store = mock(AbdmHiuStore.class);
    private final AbdmRecordReads reads = mock(AbdmRecordReads.class);
    private static final Set<Long> VIEWABLE = Set.of(11L);
    private AbdmHiuDataService service;

    @Before
    public void setUp() {
        service = new AbdmHiuDataService(store, reads);
    }

    @Test
    public void recordsAreThoseReceivedUnderTheRequestsArtefacts() {
        when(store.findConsentRequestByUuid("uuid-3")).thenReturn(Optional.of(new AbdmHiuStore.Consent(3, "uuid-3", "cr-1", null, null,
                "ramesh.gond@sbx", null, HIU_ID, null, null, null, null, null, "GRANTED", null, null, null)));
        when(store.records("cr-1")).thenReturn(List.of(new AbdmHiuStore.Record("enc-1", "test-hip", "tx-1",
                Instant.parse("2026-10-25T10:00:00Z"), true, AbdmJson.read(BUNDLE), "artefact-1")));
        when(store.findArtefacts(List.of("cr-1"))).thenReturn(List.of(new AbdmHiuStore.Artefact("cr-1", "artefact-1", "GRANTED", "RECEIVED", 1)));

        Map<String, Object> r = service.records("uuid-3", VIEWABLE).get(0);

        assertEquals("enc-1", r.get("careContextReference"));
        assertEquals("test-hip", r.get("hipId"));
        assertEquals("tx-1", r.get("transactionId"));
        assertEquals("2026-10-25T10:00:00.000Z", r.get("receivedAt"));
        assertEquals(true, r.get("checksumMatched"));
        assertEquals("Bundle", ((JsonNode) r.get("bundle")).get("resourceType").asText());
    }

    // A request Eka refused has no consent request id at Eka, and nothing can have arrived for it (5 Nov: HTTP 500).
    @Test
    public void aRequestEkaRefusedHasNoRecordsAndDoesNotFail() {
        when(store.findConsentRequestByUuid("uuid-4")).thenReturn(Optional.of(new AbdmHiuStore.Consent(4, "uuid-4", null, null, null,
                "ramesh.gond@sbx", null, HIU_ID, null, null, null, null, null, "FAILED", "Eka refused the consent request", null, null)));

        assertTrue(service.records("uuid-4", VIEWABLE).isEmpty());
    }

    // HIU_FLOW_202 and 301: records stayed on screen after the patient withdrew the consent, or it expired.
    @Test
    public void noRecordIsShownOnceTheConsentIsWithdrawnOrHasExpired() {
        for (String ended : List.of("REVOKED", "EXPIRED", "DENIED")) {
            when(store.findConsentRequestByUuid("uuid-3")).thenReturn(Optional.of(requestWith(ended, null)));
            when(store.records("cr-1")).thenReturn(List.of(record("artefact-1")));
            when(store.findArtefacts(List.of("cr-1"))).thenReturn(List.of(new AbdmHiuStore.Artefact("cr-1", "artefact-1", "GRANTED", "RECEIVED", 1)));

            assertTrue(ended, service.records("uuid-3", VIEWABLE).isEmpty());
        }
    }

    @Test
    public void noRecordIsShownPastTheConsentsEraseDate() {
        when(store.findConsentRequestByUuid("uuid-3")).thenReturn(Optional.of(requestWith("GRANTED", Instant.now().minusSeconds(60))));
        when(store.records("cr-1")).thenReturn(List.of(record("artefact-1")));
        when(store.findArtefacts(List.of("cr-1"))).thenReturn(List.of(new AbdmHiuStore.Artefact("cr-1", "artefact-1", "GRANTED", "RECEIVED", 1)));

        assertTrue(service.records("uuid-3", VIEWABLE).isEmpty());
    }

    @Test
    public void onlyRecordsUnderAnArtefactStillGrantedAreShown() {
        when(store.findConsentRequestByUuid("uuid-3")).thenReturn(Optional.of(requestWith("GRANTED", Instant.now().plusSeconds(3600))));
        when(store.records("cr-1")).thenReturn(List.of(record("artefact-1"), record("artefact-2")));
        when(store.findArtefacts(List.of("cr-1"))).thenReturn(List.of(new AbdmHiuStore.Artefact("cr-1", "artefact-1", "GRANTED", "RECEIVED", 1),
                new AbdmHiuStore.Artefact("cr-1", "artefact-2", "REVOKED", "RECEIVED", 1)));

        List<Map<String, Object>> shown = service.records("uuid-3", VIEWABLE);

        assertEquals(1, shown.size());
    }

    // Records of a patient here whose subject type the user may not view stay closed, as the list leaves out their name.
    @Test
    public void recordsOfAPatientTheUserMayNotViewAreRefused_andNotLoggedAsRead() {
        when(store.findConsentRequestByUuid("uuid-3")).thenReturn(Optional.of(requestWith("GRANTED", null)));
        when(store.records("cr-1")).thenReturn(List.of(record("artefact-1")));
        when(store.findArtefacts(List.of("cr-1"))).thenReturn(List.of(new AbdmHiuStore.Artefact("cr-1", "artefact-1", "GRANTED", "RECEIVED", 1)));
        when(store.patientsByAbhaAddress(List.of("ramesh.gond@sbx"))).thenReturn(Map.of("ramesh.gond@sbx",
                List.of(new AbdmHiuStore.Patient("Ramesh Gond", "91123456789012", 12L, true))));

        AbdmRequestException e = assertThrows(AbdmRequestException.class, () -> service.records("uuid-3", VIEWABLE));

        assertEquals(org.springframework.http.HttpStatus.FORBIDDEN, e.getStatus());
        verifyNoInteractions(reads);
        assertEquals(1, service.records("uuid-3", Set.of(12L)).size());
    }

    // F10: every read of a request's records is logged, before anything is read.
    @Test
    public void everyReadOfARequestsRecordsIsLoggedFirst() {
        when(store.findConsentRequestByUuid("uuid-3")).thenReturn(Optional.of(requestWith("GRANTED", null)));
        when(store.records("cr-1")).thenReturn(List.of(record("artefact-1")));
        when(store.findArtefacts(List.of("cr-1"))).thenReturn(List.of(new AbdmHiuStore.Artefact("cr-1", "artefact-1", "GRANTED", "RECEIVED", 1)));

        service.records("uuid-3", VIEWABLE);
        service.records("uuid-3", VIEWABLE);

        InOrder order = inOrder(reads, store);
        order.verify(reads).log("uuid-3");
        order.verify(store).records("cr-1");
        verify(reads, times(2)).log("uuid-3");
    }

    @Test
    public void aReadOfAnUnknownRequestIsRefusedAndNotLogged() {
        when(store.findConsentRequestByUuid("uuid-9")).thenReturn(Optional.empty());

        assertThrows(AbdmRequestException.class, () -> service.records("uuid-9", VIEWABLE));

        verifyNoInteractions(reads);
    }

    // No read goes unlogged: when the log cannot be written, nothing is read.
    @Test
    public void whenTheReadCannotBeLoggedNoRecordIsRead() {
        when(store.findConsentRequestByUuid("uuid-3")).thenReturn(Optional.of(requestWith("GRANTED", null)));
        doThrow(new IllegalStateException("database down")).when(reads).log("uuid-3");

        assertThrows(IllegalStateException.class, () -> service.records("uuid-3", VIEWABLE));

        verify(store, never()).records(anyString());
    }

    @Test
    public void endedConsentsAreMarkedExpiredAndTheirRecordsErased() {
        when(store.expireOverdueConsents()).thenReturn(2);
        when(store.eraseRecordsOfEndedConsents()).thenReturn(5);

        service.expireAndErase();

        InOrder order = inOrder(store);
        order.verify(store).expireOverdueConsents();
        order.verify(store).eraseRecordsOfEndedConsents();
    }

    private static AbdmHiuStore.Consent requestWith(String status, Instant dataEraseAt) {
        return new AbdmHiuStore.Consent(3, "uuid-3", "cr-1", null, null, "ramesh.gond@sbx", null, HIU_ID, null, null, null, null,
                dataEraseAt, status, null, null, null);
    }

    private static AbdmHiuStore.Record record(String consentId) {
        return new AbdmHiuStore.Record("enc-" + consentId, "test-hip", "tx-1", Instant.parse("2026-10-25T10:00:00Z"), true, AbdmJson.read(BUNDLE), consentId);
    }

}
