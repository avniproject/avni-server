package org.avni.server.dao.consent;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.dao.ProgramRepository;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.factory.metadata.ProgramBuilder;
import org.avni.server.domain.User;
import org.avni.server.domain.consent.ConsentTemplateSet;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.service.builder.TestConsentNoticeService;
import org.avni.server.service.builder.TestDataSetupService;
import org.avni.server.service.builder.TestSubjectTypeService;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

/**
 * The database's own rules for a notice's purposes, links, recipients and the organisation's data items, tested with
 * plain SQL so they hold for any future code path: a published version's parts never change, a link always sits under
 * its purpose's version, an element's uuid is unique per version, a voided item frees its name, deletes stay open for
 * the organisation reset, and the transaction access rule keeps one organisation from writing another's rows.
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class ConsentNoticeElementSchemaIntegrationTest extends AbstractControllerIntegrationTest {
    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private TestSubjectTypeService testSubjectTypeService;
    @Autowired
    private TestConsentNoticeService testConsentNoticeService;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private ProgramRepository programRepository;

    private TestDataSetupService.TestOrganisationData organisationData;
    private long organisationId;
    private long subjectTypeId;
    private long templateSetId;
    private long userId;
    private long draftId;
    private long publishedId;

    @Before
    public void setUp() throws Exception {
        super.setUp();
        organisationData = testDataSetupService.setupOrganisation();
        setUser(organisationData.getUser());
        SubjectType subjectType = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().build());
        ConsentTemplateSet templateSet = testConsentNoticeService.releaseWordingSet("notice.v1", null);
        // As the super admin's connection from here, which the row rules don't apply to: these tests are about the
        // triggers, keys and indexes, which bind every connection. The access rule test switches user itself.
        User superAdmin = userRepository.getDefaultSuperAdmin();
        organisationId = organisationData.getOrganisationId();
        subjectTypeId = subjectType.getId();
        templateSetId = templateSet.getId();
        userId = superAdmin.getId();
        publishedId = insertVersion(1, "2026.1.0", "draft", true);
        draftId = insertVersion(2, null, "draft", false);
    }

    @Test
    public void elementOfPublishedVersionRefusesInsert() {
        publish(publishedId);

        assertThrows(DataAccessException.class, () -> insertPurpose(publishedId, "p1"));
        assertThrows(DataAccessException.class, () -> insertRecipient(publishedId, "r1"));
    }

    @Test
    public void elementOfPublishedVersionRefusesUpdate() {
        long purposeId = insertPurpose(publishedId, "p1");
        long recipientId = insertRecipient(publishedId, "r1");
        long linkId = insertLink(publishedId, purposeId);
        publish(publishedId);

        assertThrows(DataAccessException.class, () -> jdbcTemplate.update("update consent_notice_purpose set name = 'x' where id = ?", purposeId));
        assertThrows(DataAccessException.class, () -> jdbcTemplate.update("update consent_notice_recipient set names = 'x' where id = ?", recipientId));
        assertThrows(DataAccessException.class, () -> jdbcTemplate.update("update consent_notice_purpose_link set display_order = 5 where id = ?", linkId));
        assertEquals("Purpose p1", jdbcTemplate.queryForObject("select name from consent_notice_purpose where id = ?", String.class, purposeId));
    }

    @Test
    public void elementCannotMoveIntoOrOutOfAPublishedVersion() {
        long publishedPurpose = insertPurpose(publishedId, "p1");
        long draftPurpose = insertPurpose(draftId, "p2");
        publish(publishedId);

        assertThrows(DataAccessException.class, () -> jdbcTemplate.update("update consent_notice_purpose set consent_notice_version_id = ? where id = ?", draftId, publishedPurpose));
        assertThrows(DataAccessException.class, () -> jdbcTemplate.update("update consent_notice_purpose set consent_notice_version_id = ? where id = ?", publishedId, draftPurpose));
    }

    @Test
    public void aLinkUnderADraftCannotPointAtAPublishedPurpose() {
        long publishedPurpose = insertPurpose(publishedId, "p1");
        publish(publishedId);

        assertThrows(DataAccessException.class, () -> insertLink(draftId, publishedPurpose));
    }

    @Test
    public void draftElementsCanBeWritten() {
        long purposeId = insertPurpose(draftId, "p1");
        long linkId = insertLink(draftId, purposeId);
        long recipientId = insertRecipient(draftId, "r1");

        assertEquals(1, jdbcTemplate.update("update consent_notice_purpose set name = 'x' where id = ?", purposeId));
        assertEquals(1, jdbcTemplate.update("update consent_notice_purpose_link set display_order = 2 where id = ?", linkId));
        assertEquals(1, jdbcTemplate.update("update consent_notice_recipient set names = 'x' where id = ?", recipientId));
    }

    @Test
    public void linkNeedsExactlyOneTarget() {
        long purposeId = insertPurpose(draftId, "p1");
        setUser(organisationData.getUser());
        long programId = programRepository.save(new ProgramBuilder().withName("Pregnancy").withUuid(UUID.randomUUID().toString()).build()).getId();
        setUser(userRepository.getDefaultSuperAdmin());

        assertThrows(DataAccessException.class, () -> jdbcTemplate.update(linkInsert(), UUID.randomUUID().toString(), organisationId, draftId, purposeId, null, userId, userId));
        assertThrows(DataAccessException.class, () -> jdbcTemplate.update(
                "insert into consent_notice_purpose_link (uuid, organisation_id, consent_notice_version_id, purpose_id, subject_type_id, program_id, created_by_id, last_modified_by_id, created_date_time, last_modified_date_time)" +
                        " values (?, ?, ?, ?, ?, ?, ?, ?, now(), now())",
                UUID.randomUUID().toString(), organisationId, draftId, purposeId, subjectTypeId, programId, userId, userId));
    }

    @Test
    public void samePurposeUuidInTwoVersions() {
        insertPurpose(publishedId, "p1");
        insertPurpose(draftId, "p1");

        assertEquals(Integer.valueOf(2), jdbcTemplate.queryForObject("select count(*)::int from consent_notice_purpose where uuid = 'p1'", Integer.class));
        assertThrows(DataAccessException.class, () -> insertPurpose(draftId, "p1"));
        insertRecipient(draftId, "r1");
        insertRecipient(publishedId, "r1");
        assertThrows(DataAccessException.class, () -> insertRecipient(draftId, "r1"));
    }

    @Test
    public void voidedDataItemFreesItsNameAtDatabase() {
        insertDataItem("Ration card", true);
        insertDataItem("Ration card", false);

        assertEquals(Integer.valueOf(2), jdbcTemplate.queryForObject("select count(*)::int from consent_personal_data_item", Integer.class));
        assertThrows(DataAccessException.class, () -> insertDataItem("ration CARD", false));
    }

    @Test
    public void replyDaysOutsideOneToNinetyRefusedAtDatabase() {
        assertThrows(DataAccessException.class, () -> jdbcTemplate.update("update consent_notice_version set reply_days = 0 where id = ?", draftId));
        assertThrows(DataAccessException.class, () -> jdbcTemplate.update("update consent_notice_version set reply_days = 91 where id = ?", draftId));
        assertEquals(1, jdbcTemplate.update("update consent_notice_version set reply_days = 90, retention_count = 1 where id = ?", draftId));
        assertThrows(DataAccessException.class, () -> jdbcTemplate.update("update consent_notice_version set retention_count = 0 where id = ?", draftId));
    }

    @Test
    public void elementDeletesAreNotGuarded() {
        long purposeId = insertPurpose(publishedId, "p1");
        insertLink(publishedId, purposeId);
        insertRecipient(publishedId, "r1");
        publish(publishedId);

        jdbcTemplate.update("delete from consent_notice_purpose_link where organisation_id = ?", organisationId);
        jdbcTemplate.update("delete from consent_notice_recipient where organisation_id = ?", organisationId);
        jdbcTemplate.update("delete from consent_notice_purpose where organisation_id = ?", organisationId);

        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from consent_notice_purpose where organisation_id = ?", Integer.class, organisationId));
    }

    @Test
    public void anotherOrganisationCannotWriteElements() {
        TestDataSetupService.TestOrganisationData other = testDataSetupService.setupOrganisation("elementsother");
        setUser(other.getUser());

        assertThrows(DataAccessException.class, () -> insertPurpose(draftId, "p1"));
        assertThrows(DataAccessException.class, () -> insertDataItem("Ration card", false));
    }

    private void publish(long versionId) {
        jdbcTemplate.update("update consent_notice_version set status = 'published' where id = ?", versionId);
    }

    /**
     * The first version (published by the tests that need it) is on the subject type, the draft on a second one,
     * so the one-draft rule doesn't stop both being drafts at first.
     */
    private long insertVersion(int order, String label, String status, boolean onFirstSubjectType) {
        long subjectType = onFirstSubjectType ? subjectTypeId : secondSubjectType();
        return jdbcTemplate.queryForObject("insert into consent_notice_version (uuid, organisation_id, subject_type_id, version_order, version_label, status, template_set_id," +
                        " created_by_id, last_modified_by_id, created_date_time, last_modified_date_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?, now(), now()) returning id",
                Long.class, UUID.randomUUID().toString(), organisationId, subjectType, order, label, status, templateSetId, userId, userId);
    }

    private long secondSubjectType() {
        setUser(organisationData.getUser());
        long id = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Household").build()).getId();
        setUser(userRepository.getDefaultSuperAdmin());
        return id;
    }

    private long insertPurpose(long versionId, String uuid) {
        return jdbcTemplate.queryForObject("insert into consent_notice_purpose (uuid, organisation_id, consent_notice_version_id, name, created_by_id, last_modified_by_id, created_date_time, last_modified_date_time)" +
                " values (?, ?, ?, ?, ?, ?, now(), now()) returning id", Long.class, uuid, organisationId, versionId, "Purpose " + uuid, userId, userId);
    }

    private long insertRecipient(long versionId, String uuid) {
        return jdbcTemplate.queryForObject("insert into consent_notice_recipient (uuid, organisation_id, consent_notice_version_id, type_code, created_by_id, last_modified_by_id, created_date_time, last_modified_date_time)" +
                " values (?, ?, ?, 'HEALTH_PROVIDER', ?, ?, now(), now()) returning id", Long.class, uuid, organisationId, versionId, userId, userId);
    }

    private long insertLink(long versionId, long purposeId) {
        return jdbcTemplate.queryForObject(linkInsert() + " returning id", Long.class, UUID.randomUUID().toString(), organisationId, versionId, purposeId, subjectTypeId, userId, userId);
    }

    private static String linkInsert() {
        return "insert into consent_notice_purpose_link (uuid, organisation_id, consent_notice_version_id, purpose_id, subject_type_id, created_by_id, last_modified_by_id, created_date_time, last_modified_date_time)" +
                " values (?, ?, ?, ?, ?, ?, ?, now(), now())";
    }

    private void insertDataItem(String name, boolean voided) {
        jdbcTemplate.update("insert into consent_personal_data_item (uuid, organisation_id, name, group_code, is_voided, created_by_id, last_modified_by_id, created_date_time, last_modified_date_time)" +
                " values (?, ?, ?, 'IDENTITY', ?, ?, ?, now(), now())", UUID.randomUUID().toString(), organisationId, name, voided, userId, userId);
    }
}
