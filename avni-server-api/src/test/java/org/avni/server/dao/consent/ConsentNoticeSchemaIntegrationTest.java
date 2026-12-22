package org.avni.server.dao.consent;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.domain.SubjectType;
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
 * The database's own rules for notice versions and published notices, tested with plain SQL so they hold for any
 * future code path: a published notice changes only from live to replaced, a published version never changes,
 * one draft and one live notice per subject type, and deletes stay open for the organisation reset.
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class ConsentNoticeSchemaIntegrationTest extends AbstractControllerIntegrationTest {
    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private TestSubjectTypeService testSubjectTypeService;
    @Autowired
    private TestConsentNoticeService testConsentNoticeService;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long organisationId;
    private long subjectTypeId;
    private long templateSetId;
    private long userId;

    @Before
    public void setUp() throws Exception {
        super.setUp();
        TestDataSetupService.TestOrganisationData organisationData = testDataSetupService.setupOrganisation();
        setUser(organisationData.getUser());
        SubjectType subjectType = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().build());
        ConsentTemplateSet templateSet = testConsentNoticeService.releaseWordingSet("notice.v1", null);
        // The rest runs as the super admin's connection, which the row rules don't apply to: these tests are about
        // the triggers and indexes, which bind every connection.
        User superAdmin = userRepository.getDefaultSuperAdmin();
        organisationId = organisationData.getOrganisationId();
        subjectTypeId = subjectType.getId();
        templateSetId = templateSet.getId();
        userId = superAdmin.getId();
    }

    @Test
    public void publishedRowRefusesEditAtDatabase() {
        long versionId = insertVersion(1, "2026.1.0", "published");
        insertNotice(versionId, "2026.1.0", "live");

        assertThrows(DataAccessException.class, () -> jdbcTemplate.update("update published_consent_notice set documents = '{}' where consent_notice_version_id = ?", versionId));
        assertEquals("{\"en\": {\"hash\": \"h\"}}", jdbcTemplate.queryForObject("select documents::text from published_consent_notice where consent_notice_version_id = ?", String.class, versionId));
        assertThrows(DataAccessException.class, () -> jdbcTemplate.update("update published_consent_notice set status = 'superseded', documents = '{}' where consent_notice_version_id = ?", versionId));
    }

    @Test
    public void liveToSupersededPasses() {
        long versionId = insertVersion(1, "2026.1.0", "published");
        insertNotice(versionId, "2026.1.0", "live");

        int updated = jdbcTemplate.update("update published_consent_notice set status = 'superseded', last_modified_date_time = now(), last_modified_by_id = ?, version = version + 1 where consent_notice_version_id = ?", userId, versionId);

        assertEquals(1, updated);
    }

    @Test
    public void supersededCannotGoBackToLive() {
        long versionId = insertVersion(1, "2026.1.0", "published");
        insertNotice(versionId, "2026.1.0", "superseded");

        assertThrows(DataAccessException.class, () -> jdbcTemplate.update("update published_consent_notice set status = 'live' where consent_notice_version_id = ?", versionId));
        assertEquals("superseded", jdbcTemplate.queryForObject("select status from published_consent_notice where consent_notice_version_id = ?", String.class, versionId));
    }

    @Test
    public void publishedVersionRefusesUpdateAtDatabase() {
        long versionId = insertVersion(1, "2026.1.0", "published");

        assertThrows(DataAccessException.class, () -> jdbcTemplate.update("update consent_notice_version set version_label = 'x' where id = ?", versionId));
        assertThrows(DataAccessException.class, () -> jdbcTemplate.update("update consent_notice_version set status = 'draft' where id = ?", versionId));
        assertEquals("2026.1.0", jdbcTemplate.queryForObject("select version_label from consent_notice_version where id = ?", String.class, versionId));
    }

    @Test
    public void draftVersionCanBePublishedAtDatabase() {
        long versionId = insertVersion(1, null, "draft");

        assertEquals(1, jdbcTemplate.update("update consent_notice_version set status = 'published', version_label = '2026.1.0' where id = ?", versionId));
    }

    @Test
    public void oneLiveNoticePerSubjectType() {
        insertNotice(insertVersion(1, "2026.1.0", "published"), "2026.1.0", "live");
        long second = insertVersion(2, "2026.2.0", "published");

        assertThrows(DataAccessException.class, () -> insertNotice(second, "2026.2.0", "live"));
    }

    @Test
    public void oneDraftPerSubjectType() {
        insertVersion(1, null, "draft");

        assertThrows(DataAccessException.class, () -> insertVersion(2, null, "draft"));
    }

    @Test
    public void labelUniquePerSubjectType() {
        insertNotice(insertVersion(1, "2026.1.0", "published"), "2026.1.0", "superseded");
        long second = insertVersion(2, "2026.1.0", "published");

        assertThrows(DataAccessException.class, () -> insertNotice(second, "2026.1.0", "live"));
    }

    @Test
    public void deletesAreNotGuarded() {
        long first = insertVersion(1, "2026.1.0", "published");
        insertNotice(first, "2026.1.0", "live");
        insertVersion(2, null, "draft", first);

        jdbcTemplate.update("delete from published_consent_notice where organisation_id = ?", organisationId);
        jdbcTemplate.update("delete from consent_notice_version where organisation_id = ?", organisationId);

        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from consent_notice_version where organisation_id = ?", Integer.class, organisationId));
    }

    private long insertVersion(int order, String label, String status) {
        return insertVersion(order, label, status, null);
    }

    private long insertVersion(int order, String label, String status, Long clonedFromId) {
        return jdbcTemplate.queryForObject("insert into consent_notice_version (uuid, organisation_id, subject_type_id, version_order, version_label, status, cloned_from_id, template_set_id," +
                        " created_by_id, last_modified_by_id, created_date_time, last_modified_date_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now(), now()) returning id",
                Long.class, UUID.randomUUID().toString(), organisationId, subjectTypeId, order, label, status, clonedFromId, templateSetId, userId, userId);
    }

    private void insertNotice(long versionId, String label, String status) {
        jdbcTemplate.update("insert into published_consent_notice (uuid, organisation_id, subject_type_id, consent_notice_version_id, version_label, version_order, status, documents," +
                        " complete_languages, contact_snapshot, reconsent_required, template_set_id, published_date_time, created_by_id, last_modified_by_id, created_date_time, last_modified_date_time)" +
                        " values (?, ?, ?, ?, ?, 1, ?, '{\"en\": {\"hash\": \"h\"}}', '[\"en\"]', '{}', true, ?, now(), ?, ?, now(), now())",
                UUID.randomUUID().toString(), organisationId, subjectTypeId, versionId, label, status, templateSetId, userId, userId);
    }
}
