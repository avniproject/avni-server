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
 * The database's own rules for consents and withdrawals, in plain SQL so they hold for any code path: a record is
 * kept as written, only the columns that follow the person change, and a voided record stays voided.
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class ConsentSchemaIntegrationTest extends AbstractControllerIntegrationTest {
    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private TestSubjectTypeService testSubjectTypeService;
    @Autowired
    private TestConsentNoticeService testConsentNoticeService;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long organisationId;
    private long userId;
    private long individualId;
    private long noticeId;

    @Before
    public void setUp() throws Exception {
        super.setUp();
        TestDataSetupService.TestOrganisationData organisationData = testDataSetupService.setupOrganisation();
        setUser(organisationData.getUser());
        SubjectType subjectType = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().build());
        ConsentTemplateSet templateSet = testConsentNoticeService.releaseWordingSet("notice.v1", null);
        // As the super admin's connection, which the row rules don't apply to: these tests are about the triggers.
        User superAdmin = userRepository.getDefaultSuperAdmin();
        organisationId = organisationData.getOrganisationId();
        userId = superAdmin.getId();
        individualId = jdbcTemplate.queryForObject("insert into individual (uuid, organisation_id, subject_type_id, first_name, registration_date, observations, version, date_of_birth_verified, created_by_id, last_modified_by_id, created_date_time, last_modified_date_time)" +
                        " values (?, ?, ?, 'A', current_date, '{}'::jsonb, 0, false, ?, ?, now(), now()) returning id",
                Long.class, UUID.randomUUID().toString(), organisationId, subjectType.getId(), userId, userId);
        long versionId = jdbcTemplate.queryForObject("insert into consent_notice_version (uuid, organisation_id, subject_type_id, version_order, version_label, status, template_set_id," +
                        " created_by_id, last_modified_by_id, created_date_time, last_modified_date_time) values (?, ?, ?, 1, '2026.1.0', 'published', ?, ?, ?, now(), now()) returning id",
                Long.class, UUID.randomUUID().toString(), organisationId, subjectType.getId(), templateSet.getId(), userId, userId);
        noticeId = jdbcTemplate.queryForObject("insert into published_consent_notice (uuid, organisation_id, subject_type_id, consent_notice_version_id, version_label, version_order, status, documents," +
                        " reconsent_required, template_set_id, published_date_time, created_by_id, last_modified_by_id, created_date_time, last_modified_date_time)" +
                        " values (?, ?, ?, ?, '2026.1.0', 1, 'live', '{}'::jsonb, true, ?, now(), ?, ?, now(), now()) returning id",
                Long.class, UUID.randomUUID().toString(), organisationId, subjectType.getId(), versionId, templateSet.getId(), userId, userId);
    }

    @Test
    public void consentRowNeedsSavedDateTime() {
        assertThrows(DataAccessException.class, () -> jdbcTemplate.update("insert into consent (uuid, organisation_id, individual_id, published_consent_notice_id, consent_date," +
                        " created_by_id, last_modified_by_id, created_date_time, last_modified_date_time) values (?, ?, ?, ?, current_date, ?, ?, now(), now())",
                UUID.randomUUID().toString(), organisationId, individualId, noticeId, userId, userId));
        assertThrows(DataAccessException.class, () -> jdbcTemplate.update("insert into consent_withdrawal (uuid, organisation_id, individual_id, withdrawal_date," +
                        " created_by_id, last_modified_by_id, created_date_time, last_modified_date_time) values (?, ?, ?, current_date, ?, ?, now(), now())",
                UUID.randomUUID().toString(), organisationId, individualId, userId, userId));
    }

    @Test
    public void consentBodyCannotBeUpdated() {
        long consentId = insertConsent();

        assertThrows(DataAccessException.class, () -> jdbcTemplate.update("update consent set signer = 'SELF' where id = ?", consentId));
        assertThrows(DataAccessException.class, () -> jdbcTemplate.update("update consent set consent_date = consent_date - 1 where id = ?", consentId));
        assertThrows(DataAccessException.class, () -> jdbcTemplate.update("update consent set observations = '{\"a\": 1}' where id = ?", consentId));
        long withdrawalId = insertWithdrawal(consentId);
        assertThrows(DataAccessException.class, () -> jdbcTemplate.update("update consent_withdrawal set reason = 'x' where id = ?", withdrawalId));
        assertEquals("PARENT_OR_GUARDIAN_OF_MINOR", jdbcTemplate.queryForObject("select signer from consent where id = ?", String.class, consentId));
    }

    @Test
    public void syncColumnsCanBeUpdated() {
        long consentId = insertConsent();
        long withdrawalId = insertWithdrawal(consentId);

        for (String table : new String[]{"consent", "consent_withdrawal"}) {
            long id = table.equals("consent") ? consentId : withdrawalId;
            assertEquals(1, jdbcTemplate.update("update " + table + " set address_id = 7, sync_concept_1_value = 'a', sync_concept_2_value = 'b', last_modified_date_time = now(), last_modified_by_id = ?, version = version + 1 where id = ?", userId, id));
            assertEquals(1, jdbcTemplate.update("update " + table + " set sync_disabled = true, sync_disabled_date_time = now() where id = ?", id));
            assertEquals(1, jdbcTemplate.update("update " + table + " set is_voided = true where id = ?", id));
        }
    }

    @Test
    public void voidedConsentCannotBeUnvoided() {
        long consentId = insertConsent();
        jdbcTemplate.update("update consent set is_voided = true where id = ?", consentId);

        assertThrows(DataAccessException.class, () -> jdbcTemplate.update("update consent set is_voided = false where id = ?", consentId));
        assertEquals(Boolean.TRUE, jdbcTemplate.queryForObject("select is_voided from consent where id = ?", Boolean.class, consentId));
    }

    @Test
    public void withdrawalWithNoNoticeAndNoConsentInserts() {
        long id = insertWithdrawal(null);

        assertEquals("app", jdbcTemplate.queryForObject("select source from consent_withdrawal where id = ?", String.class, id));
    }

    @Test
    public void unknownSourceIsRefusedByTheDatabase() {
        assertThrows(DataAccessException.class, () -> jdbcTemplate.update("insert into consent_withdrawal (uuid, organisation_id, individual_id, withdrawal_date, saved_date_time, source," +
                        " created_by_id, last_modified_by_id, created_date_time, last_modified_date_time) values (?, ?, ?, current_date, now(), 'fax', ?, ?, now(), now())",
                UUID.randomUUID().toString(), organisationId, individualId, userId, userId));
    }

    @Test
    public void deletesAreNotGuarded() {
        insertWithdrawal(insertConsent());

        jdbcTemplate.update("delete from consent_withdrawal where organisation_id = ?", organisationId);
        jdbcTemplate.update("delete from consent where organisation_id = ?", organisationId);

        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from consent where organisation_id = ?", Integer.class, organisationId));
    }

    private long insertConsent() {
        return jdbcTemplate.queryForObject("insert into consent (uuid, organisation_id, individual_id, published_consent_notice_id, consent_date, saved_date_time, signer," +
                        " created_by_id, last_modified_by_id, created_date_time, last_modified_date_time) values (?, ?, ?, ?, current_date, now(), 'PARENT_OR_GUARDIAN_OF_MINOR', ?, ?, now(), now()) returning id",
                Long.class, UUID.randomUUID().toString(), organisationId, individualId, noticeId, userId, userId);
    }

    private long insertWithdrawal(Long consentId) {
        return jdbcTemplate.queryForObject("insert into consent_withdrawal (uuid, organisation_id, individual_id, consent_id, withdrawal_date, saved_date_time," +
                        " created_by_id, last_modified_by_id, created_date_time, last_modified_date_time) values (?, ?, ?, ?, current_date, now(), ?, ?, now(), now()) returning id",
                Long.class, UUID.randomUUID().toString(), organisationId, individualId, consentId, userId, userId);
    }
}
