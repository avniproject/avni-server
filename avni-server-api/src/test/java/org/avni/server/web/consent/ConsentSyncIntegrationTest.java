package org.avni.server.web.consent;

import org.avni.server.application.Subject;
import org.avni.server.dao.UserSubjectAssignmentRepository;
import org.avni.server.domain.Individual;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.User;
import org.avni.server.domain.factory.txn.TestUserSubjectAssignmentBuilder;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.service.consent.ConsentSyncService;
import org.avni.server.service.consent.ConsentWithdrawalSyncService;
import org.avni.server.service.sync.TestSyncService;
import org.avni.server.web.request.EntitySyncStatusContract;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.jdbc.Sql;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Consents and withdrawals come back to every phone that can see the person, and to no other (avniproject/avni-server#1146).
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class ConsentSyncIntegrationTest extends ConsentIntegrationTestBase {
    @Autowired
    private UserSubjectAssignmentRepository userSubjectAssignmentRepository;
    @Autowired
    private ConsentSyncService consentSyncService;
    @Autowired
    private ConsentWithdrawalSyncService consentWithdrawalSyncService;
    @Autowired
    private TestSyncService testSyncService;

    @Test
    public void syncDetailsSendThePhoneToPullConsents() {
        upload(own.getUser(), "/consents", consentBody("c-1", person, noticeUuid));
        upload(own.getUser(), "/consentWithdrawals", withdrawalBody("w-1", person, "c-1", noticeUuid));
        setUser(own.getUser2().getUsername());

        List syncDetails = testSyncService.getSyncDetails();

        assertTrue(syncDetails.contains(EntitySyncStatusContract.createForComparison("Consent", subjectType.getUuid())));
        assertTrue(syncDetails.contains(EntitySyncStatusContract.createForComparison("ConsentWithdrawal", subjectType.getUuid())));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void consentComesBackToAnotherPhoneOfTheCatchment() throws Exception {
        upload(own.getUser2(), "/consents", consentBody("c-1", person, noticeUuid));
        upload(own.getUser2(), "/consentWithdrawals", withdrawalBody("w-1", person, "c-1", noticeUuid));
        upload(own.getUser2(), "/consentWithdrawals", withdrawalBody("w-2", person, null, null));

        for (String path : List.of("/consent/v2", "/consent")) {
            Map<String, Object> body = pull(own.getUser(), path, subjectType.getUuid(), BEGINNING);
            List<Map<String, Object>> consents = embedded(body, "consent");
            assertEquals(path, List.of("c-1"), uuids(consents));
            Map<String, Object> consent = consents.get(0);
            assertEquals("2026-12-20", consent.get("consentDate"));
            assertEquals("2026-12-20T10:12:10.000Z", consent.get("savedDateTime"));
            assertEquals("en", consent.get("noticeLanguage"));
            assertEquals("PARENT_OR_GUARDIAN_OF_MINOR", consent.get("signer"));
            assertEquals("Sita", consent.get("guardianName"));
            assertEquals("Mother", consent.get("guardianRelationship"));
            assertEquals("9000000000", consent.get("guardianPhone"));
            assertEquals("ID_SEEN", consent.get("guardianIdentifiedBy"));
            assertNull(consent.get("guardianIdentifiedByNote"));
            assertEquals("NO_FORMAL_ORDER", consent.get("guardianshipBasis"));
            assertEquals(false, consent.get("reviewFlagged"));
            assertEquals(true, consent.get("fieldWorkerConfirmed"));
            assertEquals("app", consent.get("source"));
            assertEquals(false, consent.get("voided"));
            assertEquals(Map.of(), consent.get("observations"));
            Map<String, Map<String, Object>> links = (Map<String, Map<String, Object>>) consent.get("_links");
            assertEquals(person.getUuid(), links.get("individualUUID").get("href"));
            assertEquals(noticeUuid, links.get("publishedNoticeUuid").get("href"));
            assertEquals(own.getUser2().getUuid(), links.get("createdByUUID").get("href"));
            assertEquals(own.getUser2().getUuid(), links.get("lastModifiedByUUID").get("href"));
            for (String hidden : List.of("receivedDateTime", "addressId", "syncDisabled", "syncDisabledDateTime", "syncConcept1Value", "individual", "publishedConsentNotice", "id")) {
                assertFalse(hidden + " must not be sent", consent.containsKey(hidden));
            }
            assertTrue(path, body.containsKey(path.endsWith("v2") ? "slice" : "page"));
        }

        Map<String, Object> sliced = pull(own.getUser(), "/consentWithdrawal/v2", subjectType.getUuid(), BEGINNING);
        assertEquals(false, ((Map<String, Object>) sliced.get("slice")).get("hasNext"));
        List<Map<String, Object>> withdrawals = embedded(sliced, "consentWithdrawal");
        assertEquals(List.of("w-1", "w-2"), uuids(withdrawals));
        Map<String, Object> linked = withdrawals.get(0);
        assertEquals("2026-12-21", linked.get("withdrawalDate"));
        assertEquals("2026-12-21T03:30:00.000Z", linked.get("savedDateTime"));
        assertEquals("Self", linked.get("requestedBy"));
        assertEquals("Verbal", linked.get("method"));
        assertEquals("Moved away", linked.get("reason"));
        Map<String, Map<String, Object>> links = (Map<String, Map<String, Object>>) linked.get("_links");
        assertEquals("c-1", links.get("consentUuid").get("href"));
        assertEquals(noticeUuid, links.get("publishedNoticeUuid").get("href"));
        assertEquals(person.getUuid(), links.get("individualUUID").get("href"));
        Map<String, Map<String, Object>> directLinks = (Map<String, Map<String, Object>>) withdrawals.get(1).get("_links");
        assertFalse(directLinks.containsKey("consentUuid"));
        assertFalse(directLinks.containsKey("publishedNoticeUuid"));
        assertNull(withdrawals.get(1).get("noticeLanguage"));
        assertFalse(withdrawals.get(1).containsKey("consent"));
        assertEquals(List.of("w-1", "w-2"), uuids(embedded(pull(own.getUser(), "/consentWithdrawal", subjectType.getUuid(), BEGINNING), "consentWithdrawal")));
    }

    @Test
    public void consentOfPersonOutsideCatchmentIsNotSent() throws Exception {
        Individual outside = personIn(subjectType, catchment.getAddressLevel2());
        upload(own.getUser(), "/consents", consentBody("c-in", person, noticeUuid));
        upload(own.getUser(), "/consents", consentBody("c-out", outside, noticeUuid));
        upload(own.getUser(), "/consentWithdrawals", withdrawalBody("w-out", outside, "c-out", noticeUuid));

        assertEquals(List.of("c-in"), uuids(embedded(pull(own.getUser2(), "/consent/v2", subjectType.getUuid(), BEGINNING), "consent")));
        assertEquals(List.of(), uuids(embedded(pull(own.getUser2(), "/consentWithdrawal/v2", subjectType.getUuid(), BEGINNING), "consentWithdrawal")));
    }

    @Test
    public void consentOfDirectlyAssignedPersonReachesOnlyAssignee() throws Exception {
        SubjectType assignable = subjectTypeWithNotice(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setType(Subject.Person).setDirectlyAssignable(true));
        String notice = publishedNoticeOf(assignable);
        Individual mine = personIn(assignable, catchment.getAddressLevel1());
        Individual theirs = personIn(assignable, catchment.getAddressLevel1());
        assign(mine, own.getUser2());
        assign(theirs, own.getUser());
        upload(own.getUser(), "/consents", consentBody("c-mine", mine, notice));
        upload(own.getUser(), "/consents", consentBody("c-theirs", theirs, notice));
        upload(own.getUser(), "/consentWithdrawals", withdrawalBody("w-theirs", theirs, null, null));

        assertEquals(List.of("c-mine"), uuids(embedded(pull(own.getUser2(), "/consent/v2", assignable.getUuid(), BEGINNING), "consent")));
        assertEquals(List.of(), uuids(embedded(pull(own.getUser2(), "/consentWithdrawal/v2", assignable.getUuid(), BEGINNING), "consentWithdrawal")));
        assertEquals(List.of("c-theirs"), uuids(embedded(pull(own.getUser(), "/consent", assignable.getUuid(), BEGINNING), "consent")));
    }

    @Test
    public void directlyAssignedPullOfUnchangedConsentsReturnsNothing() throws Exception {
        SubjectType assignable = subjectTypeWithNotice(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setType(Subject.Person).setDirectlyAssignable(true));
        String notice = publishedNoticeOf(assignable);
        Individual mine = personIn(assignable, catchment.getAddressLevel1());
        assign(mine, own.getUser2());
        upload(own.getUser(), "/consents", consentBody("c-mine", mine, notice));
        upload(own.getUser(), "/consentWithdrawals", withdrawalBody("w-mine", mine, "c-mine", notice));
        assertEquals(List.of("c-mine"), uuids(embedded(pull(own.getUser2(), "/consent/v2", assignable.getUuid(), BEGINNING), "consent")));
        String lastSync = afterAMoment();

        assertEquals(List.of(), uuids(embedded(pull(own.getUser2(), "/consent/v2", assignable.getUuid(), lastSync), "consent")));
        assertEquals(List.of(), uuids(embedded(pull(own.getUser2(), "/consentWithdrawal/v2", assignable.getUuid(), lastSync), "consentWithdrawal")));
        setUser(own.getUser2().getUsername());
        assertFalse(consentSyncService.isScopeEntityChanged(DateTime.parse(lastSync), assignable.getUuid()));
        assertFalse(consentWithdrawalSyncService.isScopeEntityChanged(DateTime.parse(lastSync), assignable.getUuid()));
    }

    @Test
    public void newlyAssignedPersonsOlderConsentsArriveOnTheNextPull() throws Exception {
        SubjectType assignable = subjectTypeWithNotice(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setType(Subject.Person).setDirectlyAssignable(true));
        String notice = publishedNoticeOf(assignable);
        Individual later = personIn(assignable, catchment.getAddressLevel1());
        upload(own.getUser(), "/consents", consentBody("c-old", later, notice));
        upload(own.getUser(), "/consentWithdrawals", withdrawalBody("w-old", later, "c-old", notice));
        String lastSync = afterAMoment();
        setUser(own.getUser2().getUsername());
        assertFalse(consentSyncService.isScopeEntityChanged(DateTime.parse(lastSync), assignable.getUuid()));

        assign(later, own.getUser2());

        setUser(own.getUser2().getUsername());
        assertTrue(consentSyncService.isScopeEntityChanged(DateTime.parse(lastSync), assignable.getUuid()));
        assertTrue(consentWithdrawalSyncService.isScopeEntityChanged(DateTime.parse(lastSync), assignable.getUuid()));
        assertEquals(List.of("c-old"), uuids(embedded(pull(own.getUser2(), "/consent/v2", assignable.getUuid(), lastSync), "consent")));
        assertEquals(List.of("w-old"), uuids(embedded(pull(own.getUser2(), "/consentWithdrawal/v2", assignable.getUuid(), lastSync), "consentWithdrawal")));
    }

    @Test
    public void consentChangedSinceLastSyncIsTheOnlyOneSent() throws Exception {
        upload(own.getUser(), "/consents", consentBody("c-old", person, noticeUuid));
        String lastSync = afterAMoment();
        setUser(own.getUser2().getUsername());
        assertFalse(consentSyncService.isScopeEntityChanged(DateTime.parse(lastSync), subjectType.getUuid()));

        upload(own.getUser(), "/consents", consentBody("c-new", person, noticeUuid));

        assertEquals(List.of("c-new"), uuids(embedded(pull(own.getUser2(), "/consent/v2", subjectType.getUuid(), lastSync), "consent")));
        setUser(own.getUser2().getUsername());
        assertTrue(consentSyncService.isScopeEntityChanged(DateTime.parse(lastSync), subjectType.getUuid()));
    }

    @Test
    public void voidedConsentIsSent() throws Exception {
        Map<String, Object> body = consentBody("c-voided", person, noticeUuid);
        body.put("voided", true);
        upload(own.getUser(), "/consents", body);

        List<Map<String, Object>> consents = embedded(pull(own.getUser2(), "/consent/v2", subjectType.getUuid(), BEGINNING), "consent");
        assertEquals(List.of("c-voided"), uuids(consents));
        assertEquals(true, consents.get(0).get("voided"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void pullWithoutSubjectTypeIsEmpty() throws Exception {
        upload(own.getUser(), "/consents", consentBody("c-1", person, noticeUuid));

        Map<String, Object> sliced = pull(own.getUser2(), "/consent/v2", null, BEGINNING);
        assertEquals(List.of(), embedded(sliced, "consent"));
        assertEquals(false, ((Map<String, Object>) sliced.get("slice")).get("hasNext"));
        assertEquals(List.of(), embedded(pull(own.getUser2(), "/consentWithdrawal", "no-such-subject-type", BEGINNING), "consentWithdrawal"));
        actAs(own.getUser2());
        ResponseEntity<String> withoutTime = template.getForEntity("/consent?subjectTypeUuid=" + subjectType.getUuid(), String.class);
        assertEquals(400, withoutTime.getStatusCode().value());
        assertFalse(String.valueOf(withoutTime.getBody()).contains("c-1"));
    }

    @Test
    public void pullWithoutViewSubjectIsRefused() throws Exception {
        asAdmin();
        SubjectType unseen = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setType(Subject.Person).build());
        actAs(own.getUser2());

        for (String path : List.of("/consent/v2", "/consent", "/consentWithdrawal/v2", "/consentWithdrawal")) {
            ResponseEntity<String> response = template.getForEntity(path + "?lastModifiedDateTime=" + BEGINNING + "&now=" + FAR_FUTURE + "&subjectTypeUuid=" + unseen.getUuid(), String.class);
            assertEquals(path + " " + response.getBody(), 403, response.getStatusCode().value());
            assertEquals(path, Map.of("message", "You need the View subject permission for this subject type to receive its consents."), readMap(response.getBody()));
        }
        assertEquals(200, template.getForEntity("/consent/v2?lastModifiedDateTime=" + BEGINNING + "&now=" + FAR_FUTURE + "&subjectTypeUuid=" + subjectType.getUuid(), String.class).getStatusCode().value());
    }

    private void upload(User user, String path, Map<String, Object> body) {
        ResponseEntity<String> response = postAs(user, path, body);
        assertEquals(response.getBody(), 200, response.getStatusCode().value());
    }

    private void assign(Individual subject, User user) {
        asAdmin();
        userSubjectAssignmentRepository.save(new TestUserSubjectAssignmentBuilder().withMandatoryFieldsForNewEntity().withSubject(subject).withUser(userRepository.findByUsername(user.getUsername())).build());
    }

    private static String afterAMoment() throws InterruptedException {
        Thread.sleep(20);
        String now = new DateTime(DateTimeZone.UTC).toString();
        Thread.sleep(20);
        return now;
    }
}
