package org.avni.server.web.consent;

import org.junit.Test;
import org.springframework.test.context.jdbc.Sql;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/**
 * Consents and withdrawals are read only through the sync routes. The framework's default address for one by its
 * number is refused as not found, for a user of the organisation with every privilege. Over HTTP: under MockMvc
 * the sync interceptor's cast to its request wrapper fails on these paths.
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class ConsentRepositoryExportTest extends ConsentIntegrationTestBase {
    @Test
    public void consentRepositoriesAreNotExported() throws Exception {
        long superAdmin = userRepository.getDefaultSuperAdmin().getId();
        long noticeId = jdbcTemplate.queryForObject("select id from published_consent_notice where uuid = ?", Long.class, noticeUuid);
        Long consentId = jdbcTemplate.queryForObject("insert into consent (uuid, organisation_id, individual_id, published_consent_notice_id, consent_date, saved_date_time," +
                        " created_by_id, last_modified_by_id, created_date_time, last_modified_date_time) values ('c-export', ?, ?, ?, current_date, now(), ?, ?, now(), now()) returning id",
                Long.class, own.getOrganisationId(), person.getId(), noticeId, superAdmin, superAdmin);
        Long withdrawalId = jdbcTemplate.queryForObject("insert into consent_withdrawal (uuid, organisation_id, individual_id, consent_id, withdrawal_date, saved_date_time," +
                        " created_by_id, last_modified_by_id, created_date_time, last_modified_date_time) values ('w-export', ?, ?, ?, current_date, now(), ?, ?, now(), now()) returning id",
                Long.class, own.getOrganisationId(), person.getId(), consentId, superAdmin, superAdmin);
        asAdmin();
        actAs(own.getUser());

        for (String path : new String[]{"/consent/" + consentId, "/consentWithdrawal/" + withdrawalId, "/consent/search/findByUuid?uuid=c-export"}) {
            org.springframework.http.ResponseEntity<String> response = template.getForEntity(path, String.class);
            assertEquals(path + " " + response.getBody(), 404, response.getStatusCode().value());
            assertFalse(path, String.valueOf(response.getBody()).contains("c-export"));
        }
    }
}
