package org.avni.server.web.consent;

import org.avni.server.domain.Group;
import org.avni.server.domain.Individual;
import org.avni.server.domain.Organisation;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.factory.txn.SubjectBuilder;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.service.OrganisationService;
import org.avni.server.service.builder.TestDataSetupService;
import org.junit.After;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.jdbc.Sql;

import java.util.Map;

import static org.junit.Assert.assertEquals;

/**
 * Deleting an organisation's data works when it has consents and withdrawals (avniproject/avni-server#1146).
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class OrganisationDataResetWithConsentsTest extends ConsentIntegrationTestBase {
    @Autowired
    private OrganisationService organisationService;

    @After
    public void detachTheParent() {
        setUser(userRepository.getDefaultSuperAdmin());
        jdbcTemplate.update("update public.organisation set parent_organisation_id = null where id = ?", own.getOrganisationId());
    }

    @Test
    public void organisationDataResetWorksWithConsents() {
        upload("/consents", consentBody("c-1", person, noticeUuid));
        upload("/consentWithdrawals", withdrawalBody("w-1", person, "c-1", noticeUuid));
        upload("/consentWithdrawals", withdrawalBody("w-2", person, null, null));

        asAdmin();
        Organisation organisation = organisationRepository.findOne(own.getOrganisationId());
        organisationService.deleteTransactionalData(organisation);
        organisationService.deleteMetadata(organisation);

        setUser(userRepository.getDefaultSuperAdmin());
        assertEquals(0, count("consent"));
        assertEquals(0, count("consent_withdrawal"));
        assertEquals(0, count("published_consent_notice"));
        assertEquals(0, count("individual"));
    }

    /**
     * The child branch deletes through the repositories under the child's login, which the transaction access rule
     * keeps to the child's own rows: the parent's consents stay. Only the transactional delete runs here; a child's
     * metadata delete fails on dashboards before and after this card (ConsentNoticeControllerIntegrationTest).
     */
    @Test
    public void childOrganisationDataResetLeavesParentsConsentsAlone() {
        TestDataSetupService.TestOrganisationData parent = testDataSetupService.setupOrganisation("consentparent");
        setUser(parent.getUser());
        Group administrators = groupRepository.save(new org.avni.server.domain.factory.access.TestGroupBuilder().withMandatoryFieldsForNewEntity().withAllPrivileges(true).build());
        userGroupRepository.save(new org.avni.server.domain.factory.access.TestUserGroupBuilder().withGroup(administrators).withUser(parent.getUser()).build());
        SubjectType parentType = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setType(org.avni.server.application.Subject.Person).build());
        testConsentNoticeService.giveContact(organisationRepository.findOne(parent.getOrganisationId()));
        String parentNotice = versionService.publish(testConsentNoticeService.publishableDraft(parentType).getUuid(), "2026.1.0", true).getUuid();
        Individual parentPerson = testSubjectService.save(new SubjectBuilder().withMandatoryFieldsForNewEntity().withSubjectType(parentType).build());
        ResponseEntity<String> parentConsent = postAs(parent.getUser(), "/consents", consentBody("c-parent", parentPerson, parentNotice));
        assertEquals(parentConsent.getBody(), 200, parentConsent.getStatusCode().value());
        assertEquals(200, postAs(parent.getUser(), "/consentWithdrawals", withdrawalBody("w-parent", parentPerson, "c-parent", parentNotice)).getStatusCode().value());
        upload("/consents", consentBody("c-1", person, noticeUuid));
        upload("/consentWithdrawals", withdrawalBody("w-1", person, "c-1", noticeUuid));
        setUser(userRepository.getDefaultSuperAdmin());
        jdbcTemplate.update("update public.organisation set parent_organisation_id = ? where id = ?", parent.getOrganisationId(), own.getOrganisationId());

        asAdmin();
        organisationService.deleteTransactionalData(organisationRepository.findOne(own.getOrganisationId()));

        setUser(userRepository.getDefaultSuperAdmin());
        assertEquals(0, count("consent"));
        assertEquals(0, count("consent_withdrawal"));
        assertEquals(Integer.valueOf(1), jdbcTemplate.queryForObject("select count(*)::int from consent where organisation_id = ?", Integer.class, parent.getOrganisationId()));
        assertEquals(Integer.valueOf(1), jdbcTemplate.queryForObject("select count(*)::int from consent_withdrawal where organisation_id = ?", Integer.class, parent.getOrganisationId()));
    }

    private void upload(String path, Map<String, Object> body) {
        ResponseEntity<String> response = postAs(own.getUser2(), path, body);
        assertEquals(response.getBody(), 200, response.getStatusCode().value());
    }
}
