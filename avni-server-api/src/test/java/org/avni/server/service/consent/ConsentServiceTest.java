package org.avni.server.service.consent;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.avni.server.domain.Individual;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.User;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.domain.consent.PublishedConsentNotice;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.web.consent.ConsentIntegrationTestBase;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.jdbc.Sql;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * The phone's upload of consents and withdrawals, over HTTP as the phone sends it (avniproject/avni-server#1146).
 * Every record is stored once, as first written; the only refusals are a missing save time and a person, notice or
 * consent the server doesn't have.
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class ConsentServiceTest extends ConsentIntegrationTestBase {
    private ListAppender<ILoggingEvent> log;
    private User fieldWorker;

    @Before
    public void captureWarnings() {
        log = new ListAppender<>();
        log.start();
        logger().addAppender(log);
        fieldWorker = own.getUser2();
    }

    @After
    public void releaseWarnings() {
        logger().detachAppender(log);
    }

    @Test
    public void consentFromPhoneIsStoredWithSyncColumnsOfThePerson() throws Exception {
        ResponseEntity<String> response = postAs(fieldWorker, "/consents", consentBody("c-1", person, noticeUuid));

        assertEquals(response.getBody(), 200, response.getStatusCode().value());
        Map<String, Object> answer = readMap(response.getBody());
        assertEquals("c-1", answer.get("uuid"));
        assertEquals(true, answer.get("success"));
        Map<String, Object> row = row("consent", "c-1");
        assertEquals(((Number) answer.get("id")).longValue(), ((Number) row.get("id")).longValue());
        assertEquals(person.getId().longValue(), ((Number) row.get("individual_id")).longValue());
        assertEquals(catchment.getAddressLevel1().getId().longValue(), ((Number) row.get("address_id")).longValue());
        assertEquals(false, row.get("sync_disabled"));
        assertEquals(java.sql.Date.valueOf("2026-12-20"), row.get("consent_date"));
        assertEquals(Timestamp.from(java.time.Instant.parse("2026-12-20T10:12:10Z")), row.get("saved_date_time"));
        assertNotNull(row.get("received_date_time"));
        assertEquals("app", row.get("source"));
        assertEquals("en", row.get("notice_language"));
        assertEquals("PARENT_OR_GUARDIAN_OF_MINOR", row.get("signer"));
        assertEquals("Sita", row.get("guardian_name"));
        assertEquals("ID_SEEN", row.get("guardian_identified_by"));
        assertEquals("NO_FORMAL_ORDER", row.get("guardianship_basis"));
        assertEquals(false, row.get("review_flagged"));
        assertEquals(true, row.get("field_worker_confirmed"));
        assertEquals(false, row.get("is_voided"));
        assertEquals(fieldWorker.getId().longValue(), ((Number) row.get("created_by_id")).longValue());
    }

    @Test
    public void sameUuidTwiceIsOneRow() {
        postAs(fieldWorker, "/consents", consentBody("c-1", person, noticeUuid));
        ResponseEntity<String> again = postAs(fieldWorker, "/consents", consentBody("c-1", person, noticeUuid));

        assertEquals(200, again.getStatusCode().value());
        assertEquals(1, count("consent"));
    }

    @Test
    public void sameUuidDifferentContentKeepsFirst() throws Exception {
        postAs(fieldWorker, "/consents", consentBody("c-1", person, noticeUuid));
        Map<String, Object> first = row("consent", "c-1");
        Map<String, Object> changed = consentBody("c-1", person, noticeUuid);
        changed.put("signer", "SELF");
        changed.put("consentDate", "2026-12-01");
        changed.put("savedDateTime", "2026-12-25T10:00:00+05:30");
        changed.put("voided", true);

        ResponseEntity<String> again = postAs(own.getUser(), "/consents", changed);

        assertEquals(200, again.getStatusCode().value());
        assertEquals(first.get("id"), ((Number) readMap(again.getBody()).get("id")).intValue());
        assertEquals(first, row("consent", "c-1"));

        postAs(fieldWorker, "/consentWithdrawals", withdrawalBody("w-1", person, "c-1", noticeUuid));
        Map<String, Object> firstWithdrawal = row("consent_withdrawal", "w-1");
        Map<String, Object> changedWithdrawal = withdrawalBody("w-1", person, null, null);
        changedWithdrawal.put("reason", "Other");
        assertEquals(200, postAs(fieldWorker, "/consentWithdrawals", changedWithdrawal).getStatusCode().value());
        assertEquals(firstWithdrawal, row("consent_withdrawal", "w-1"));
    }

    @Test
    public void consentWithoutSavedDateTimeIsRefused() throws Exception {
        Map<String, Object> body = consentBody("c-1", person, noticeUuid);
        body.remove("savedDateTime");

        assertRefused(postAs(fieldWorker, "/consents", body), "A consent needs the time it was saved on the phone.");
        assertEquals(0, count("consent"));
    }

    @Test
    public void withdrawalWithoutSavedDateTimeIsRefused() throws Exception {
        Map<String, Object> body = withdrawalBody("w-1", person, null, null);
        body.put("savedDateTime", null);

        assertRefused(postAs(fieldWorker, "/consentWithdrawals", body), "A withdrawal needs the time it was saved on the phone.");
        assertEquals(0, count("consent_withdrawal"));
    }

    @Test
    public void consentOnSupersededNoticeIsAccepted() {
        asAdmin();
        PublishedConsentNotice first = versionService.publish(testConsentNoticeService.publishableDraft(subjectType).getUuid(), "2026.2.0", true);
        ConsentNoticeVersion next = versionService.cloneToDraft(first.getConsentNoticeVersion().getUuid());
        versionService.publish(testConsentNoticeService.complete(next).getUuid(), "2026.3.0", false);
        assertEquals("superseded", jdbcTemplate.queryForObject("select status from published_consent_notice where uuid = ?", String.class, first.getUuid()));

        assertEquals(200, postAs(fieldWorker, "/consents", consentBody("c-1", person, first.getUuid())).getStatusCode().value());
        assertEquals(1, count("consent"));
    }

    @Test
    public void phoneConsentOnOtherSubjectTypesNoticeIsStoredWithWarning() {
        SubjectType other = subjectTypeWithNotice(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setType(org.avni.server.application.Subject.Person));
        String otherNotice = publishedNoticeOf(other);

        assertEquals(200, postAs(fieldWorker, "/consents", consentBody("c-1", person, otherNotice)).getStatusCode().value());

        assertEquals(1, count("consent"));
        assertWarned("c-1", otherNotice);
    }

    @Test
    public void withdrawalWithNoNoticeIsAccepted() {
        assertEquals(200, postAs(fieldWorker, "/consentWithdrawals", withdrawalBody("w-1", person, null, null)).getStatusCode().value());

        Map<String, Object> row = row("consent_withdrawal", "w-1");
        assertNull(row.get("published_consent_notice_id"));
        assertNull(row.get("notice_language"));
        assertNull(row.get("consent_id"));
        assertEquals(java.sql.Date.valueOf("2026-12-21"), row.get("withdrawal_date"));
        assertEquals("Moved away", row.get("reason"));
    }

    @Test
    public void twoWithdrawalsFromTwoPhonesBothKept() {
        postAs(fieldWorker, "/consents", consentBody("c-1", person, noticeUuid));

        assertEquals(200, postAs(fieldWorker, "/consentWithdrawals", withdrawalBody("w-1", person, "c-1", noticeUuid)).getStatusCode().value());
        assertEquals(200, postAs(own.getUser(), "/consentWithdrawals", withdrawalBody("w-2", person, "c-1", noticeUuid)).getStatusCode().value());

        assertEquals(2, count("consent_withdrawal"));
        long consentId = ((Number) row("consent", "c-1").get("id")).longValue();
        assertEquals(consentId, ((Number) row("consent_withdrawal", "w-2").get("consent_id")).longValue());
    }

    @Test
    public void twoDirectWithdrawalsFromTwoPhonesBothKept() {
        assertEquals(200, postAs(fieldWorker, "/consentWithdrawals", withdrawalBody("w-1", person, null, noticeUuid)).getStatusCode().value());
        assertEquals(200, postAs(own.getUser(), "/consentWithdrawals", withdrawalBody("w-2", person, null, null)).getStatusCode().value());

        assertEquals(2, count("consent_withdrawal"));
    }

    @Test
    public void withdrawalThenLaterConsentBothKept() {
        postAs(fieldWorker, "/consentWithdrawals", withdrawalBody("w-1", person, null, null));
        Map<String, Object> later = consentBody("c-1", person, noticeUuid);
        later.put("consentDate", "2026-12-22");

        assertEquals(200, postAs(own.getUser(), "/consents", later).getStatusCode().value());

        assertEquals(1, count("consent_withdrawal"));
        assertEquals(1, count("consent"));
    }

    @Test
    public void uploadSucceedsAfterPrivilegeRemoved() {
        assertEquals("the field worker can't register anyone", Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from group_privilege gp join privilege p on p.id = gp.privilege_id" +
                " join user_group ug on ug.group_id = gp.group_id where ug.user_id = ? and p.type = 'RegisterSubject' and gp.allow and not gp.is_voided", Integer.class, fieldWorker.getId()));

        assertEquals(200, postAs(fieldWorker, "/consents", consentBody("c-1", person, noticeUuid)).getStatusCode().value());
        assertEquals(200, postAs(fieldWorker, "/consentWithdrawals", withdrawalBody("w-1", person, "c-1", noticeUuid)).getStatusCode().value());
    }

    @Test
    public void unknownSourceIsStoredAsApp() {
        Map<String, Object> body = consentBody("c-1", person, noticeUuid);
        body.put("source", "fax");
        Map<String, Object> withdrawal = withdrawalBody("w-1", person, null, null);
        withdrawal.put("source", null);

        assertEquals(200, postAs(fieldWorker, "/consents", body).getStatusCode().value());
        assertEquals(200, postAs(fieldWorker, "/consentWithdrawals", withdrawal).getStatusCode().value());

        assertEquals("app", row("consent", "c-1").get("source"));
        assertEquals("app", row("consent_withdrawal", "w-1").get("source"));
        assertWarned("c-1", "unknown source");
        assertTrue(log.list.stream().noneMatch(event -> event.getFormattedMessage().contains("fax")));
    }

    @Test
    public void consentForPersonNotOnServerIsRefusedWithMessage() throws Exception {
        Individual missing = new Individual();
        missing.setUuid("not-here");

        assertRefused(postAs(fieldWorker, "/consents", consentBody("c-1", missing, noticeUuid)), "Person not-here is not on the server.");
        assertRefused(postAs(fieldWorker, "/consentWithdrawals", withdrawalBody("w-1", missing, null, null)), "Person not-here is not on the server.");
        assertEquals(0, count("consent") + count("consent_withdrawal"));
    }

    @Test
    public void consentWithUnknownNoticeIsRefused() throws Exception {
        assertRefused(postAs(fieldWorker, "/consents", consentBody("c-1", person, "n-missing")), "Notice n-missing is not on the server.");
        assertRefused(postAs(fieldWorker, "/consentWithdrawals", withdrawalBody("w-1", person, null, "n-missing")), "Notice n-missing is not on the server.");
        assertEquals(0, count("consent") + count("consent_withdrawal"));
    }

    @Test
    public void withdrawalWithUnknownConsentIsRefused() throws Exception {
        assertRefused(postAs(fieldWorker, "/consentWithdrawals", withdrawalBody("w-1", person, "c-missing", null)), "Consent c-missing is not on the server.");
        assertEquals(0, count("consent_withdrawal"));
    }

    @Test
    public void withdrawalNamingAnotherPersonsConsentIsRefused() throws Exception {
        Individual someoneElse = personIn(subjectType, catchment.getAddressLevel1());
        postAs(fieldWorker, "/consents", consentBody("c-1", someoneElse, noticeUuid));

        assertRefused(postAs(fieldWorker, "/consentWithdrawals", withdrawalBody("w-1", person, "c-1", noticeUuid)), "Consent c-1 belongs to another person.");

        assertEquals(0, count("consent_withdrawal"));
    }

    @Test
    public void uploadForSomeoneWhoIsNotAPersonIsRefused() throws Exception {
        SubjectType households = subjectTypeWithNotice(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setType(org.avni.server.application.Subject.Household));
        Individual household = personIn(households, catchment.getAddressLevel1());
        String message = String.format("%s is not a person, so consent can't be recorded for it.", household.getUuid());

        assertRefused(postAs(fieldWorker, "/consents", consentBody("c-1", household, noticeUuid)), message);
        assertRefused(postAs(fieldWorker, "/consentWithdrawals", withdrawalBody("w-1", household, null, null)), message);
        assertEquals(0, count("consent") + count("consent_withdrawal"));
    }

    @Test
    public void uploadForPersonOutsideTheCatchmentIsStoredWithWarning() {
        Individual movedAway = personIn(subjectType, catchment.getAddressLevel2());

        assertEquals(200, postAs(fieldWorker, "/consents", consentBody("c-1", movedAway, noticeUuid)).getStatusCode().value());
        assertEquals(200, postAs(fieldWorker, "/consentWithdrawals", withdrawalBody("w-1", movedAway, "c-1", noticeUuid)).getStatusCode().value());

        assertEquals(1, count("consent"));
        assertEquals(1, count("consent_withdrawal"));
        assertWarned("c-1", movedAway.getUuid(), fieldWorker.getUuid(), "outside");
        assertWarned("w-1", movedAway.getUuid(), fieldWorker.getUuid(), "outside");
    }

    private void assertRefused(ResponseEntity<String> response, String message) throws Exception {
        assertEquals(response.getBody(), 400, response.getStatusCode().value());
        assertEquals(Map.of("message", message), readMap(response.getBody()));
    }

    private void assertWarned(String... parts) {
        List<String> warnings = log.list.stream().filter(event -> event.getLevel() == Level.WARN).map(ILoggingEvent::getFormattedMessage).toList();
        assertTrue(warnings.toString(), warnings.stream().anyMatch(warning -> List.of(parts).stream().allMatch(warning::contains)));
    }

    private static Logger logger() {
        return (Logger) LoggerFactory.getLogger(ConsentService.class);
    }
}
