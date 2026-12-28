package org.avni.server.web.consent;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.dao.GroupRepository;
import org.avni.server.dao.UserGroupRepository;
import org.avni.server.domain.Group;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.User;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.domain.consent.PublishedConsentNotice;
import org.avni.server.domain.factory.access.TestGroupBuilder;
import org.avni.server.domain.factory.access.TestUserGroupBuilder;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.service.builder.TestConsentNoticeService;
import org.avni.server.service.builder.TestDataSetupService;
import org.avni.server.service.builder.TestSubjectTypeService;
import org.avni.server.service.consent.ConsentNoticeVersionService;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.util.Map;

import static org.hamcrest.Matchers.hasSize;
import static org.junit.Assert.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Organisations A and B in one organisation group, and C whose parent is A. Each organisation's notice versions are
 * its own. A real group login is not set up by any test helper, so the organisation filter on every read is what
 * keeps a group login's lists apart; that path is unverified here.
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class ConsentNoticeOrganisationIsolationIntegrationTest extends AbstractControllerIntegrationTest {
    private static final String ROUTE = "/web/consentNoticeVersion";

    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private TestSubjectTypeService testSubjectTypeService;
    @Autowired
    private TestConsentNoticeService testConsentNoticeService;
    @Autowired
    private ConsentNoticeVersionService service;
    @Autowired
    private GroupRepository groupRepository;
    @Autowired
    private UserGroupRepository userGroupRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private org.avni.server.dao.OperationalSubjectTypeRepository operationalSubjectTypeRepository;

    private TestDataSetupService.TestOrganisationData a;
    private TestDataSetupService.TestOrganisationData b;
    private TestDataSetupService.TestOrganisationData c;
    private SubjectType aPerson;
    private SubjectType bPerson;

    @Before
    public void setUp() throws Exception {
        super.setUp();
        a = testDataSetupService.setupOrganisation("noticeorga");
        b = testDataSetupService.setupOrganisation("noticeorgb");
        c = testDataSetupService.setupOrganisation("noticeorgc");
        testConsentNoticeService.releaseNoticeV1(null);
        jdbcTemplate.update("update public.organisation set parent_organisation_id = ? where id = ?", a.getOrganisationId(), c.getOrganisationId());
        Long groupId = jdbcTemplate.queryForObject("insert into public.organisation_group (name, db_user, account_id) select 'Notice group', 'notice_group_login', account_id from public.organisation where id = ? returning id",
                Long.class, a.getOrganisationId());
        for (TestDataSetupService.TestOrganisationData member : new TestDataSetupService.TestOrganisationData[]{a, b}) {
            jdbcTemplate.update("insert into public.organisation_group_organisation (name, organisation_group_id, organisation_id) values ('member', ?, ?)", groupId, member.getOrganisationId());
        }

        asAdmin(a);
        aPerson = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Person").build());
        testConsentNoticeService.giveContact(organisationRepository.findOne(a.getOrganisationId()));
        asAdmin(b);
        bPerson = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Person").build());
        testConsentNoticeService.giveContact(organisationRepository.findOne(b.getOrganisationId()));
        asAdmin(c);
    }

    @After
    public void removeTheGroup() {
        setUser(userRepository.getDefaultSuperAdmin());
        jdbcTemplate.update("delete from public.organisation_group_organisation where organisation_group_id in (select id from public.organisation_group where db_user = 'notice_group_login')");
        jdbcTemplate.update("delete from public.organisation_group where db_user = 'notice_group_login'");
    }

    @Test
    public void organisationsInAGroupPublishSeparately() throws Exception {
        asAdmin(a);
        ConsentNoticeVersion draft = testConsentNoticeService.publishableDraft(aPerson);
        service.publish(draft.getUuid(), "2026.1.0", true);

        asAdmin(b);
        mockMvc.perform(get(ROUTE).param("subjectTypeUuid", bPerson.getUuid())).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
        setUser(userRepository.getDefaultSuperAdmin());
        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from public.published_consent_notice where organisation_id = ?", Integer.class, b.getOrganisationId()));
        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from public.consent_notice_version where organisation_id = ?", Integer.class, b.getOrganisationId()));
        assertEquals(Integer.valueOf(1), jdbcTemplate.queryForObject("select count(*)::int from public.published_consent_notice where organisation_id = ?", Integer.class, a.getOrganisationId()));
    }

    @Test
    public void oneDraftRuleCountsOnlyOwnOrganisation() throws Exception {
        asAdmin(a);
        service.createDraft(aPerson.getUuid());

        asAdmin(b);
        mockMvc.perform(MockMvcRequestBuilders.post(ROUTE).param("subjectTypeUuid", bPerson.getUuid())).andExpect(status().isOk());
        asAdmin(c);
        // C uses its parent's Person subject type, as a child organisation does through its own operational row
        org.avni.server.domain.OperationalSubjectType cUsesPerson = new org.avni.server.domain.OperationalSubjectType();
        cUsesPerson.assignUUID();
        cUsesPerson.setName("Person");
        cUsesPerson.setSubjectType(aPerson);
        operationalSubjectTypeRepository.save(cUsesPerson);
        mockMvc.perform(MockMvcRequestBuilders.post(ROUTE).param("subjectTypeUuid", aPerson.getUuid()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.versionOrder").value(1));
    }

    @Test
    public void childSeesNoneOfParentsNotices() throws Exception {
        asAdmin(a);
        PublishedConsentNotice live = service.publish(testConsentNoticeService.publishableDraft(aPerson).getUuid(), "2026.1.0", true);
        ConsentNoticeVersion aDraft = service.cloneToDraft(live.getConsentNoticeVersion().getUuid());

        asAdmin(c);
        mockMvc.perform(get(ROUTE).param("subjectTypeUuid", aPerson.getUuid())).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
        mockMvc.perform(get(ROUTE + "/" + aDraft.getUuid())).andExpect(status().isNotFound());
        mockMvc.perform(get(ROUTE + "/" + live.getConsentNoticeVersion().getUuid())).andExpect(status().isNotFound());
        mockMvc.perform(MockMvcRequestBuilders.post(ROUTE + "/" + live.getConsentNoticeVersion().getUuid() + "/clone")).andExpect(status().isNotFound());
        mockMvc.perform(MockMvcRequestBuilders.post(ROUTE + "/" + aDraft.getUuid() + "/publish").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("versionLabel", "2026.2.0", "reconsentRequired", true))))
                .andExpect(status().isNotFound());

        setUser(userRepository.getDefaultSuperAdmin());
        assertEquals("draft", jdbcTemplate.queryForObject("select status from public.consent_notice_version where uuid = ?", String.class, aDraft.getUuid()));
        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from public.consent_notice_version where organisation_id = ?", Integer.class, c.getOrganisationId()));
    }

    @Test
    public void oneDraftRuleCountsOnlyOwnOrganisationForASampleDraft() throws Exception {
        asAdmin(b);
        service.createDraft(bPerson.getUuid());

        asAdmin(a);
        mockMvc.perform(MockMvcRequestBuilders.post(ROUTE).param("subjectTypeUuid", aPerson.getUuid()).param("domain", "HEALTH"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.purposes", hasSize(2)));
    }

    @Test
    public void groupMembersDraftIsNotFoundHere() throws Exception {
        asAdmin(b);
        ConsentNoticeVersion bDraft = testConsentNoticeService.publishableDraft(bPerson);

        asAdmin(a);
        mockMvc.perform(get(ROUTE + "/" + bDraft.getUuid())).andExpect(status().isNotFound());
        mockMvc.perform(MockMvcRequestBuilders.put(ROUTE + "/" + bDraft.getUuid()).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(TestConsentNoticeService.completeTree(bDraft.getVersion(), bPerson.getUuid()))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Notice version " + bDraft.getUuid() + " not found"));
        setUser(userRepository.getDefaultSuperAdmin());
        assertEquals(Integer.valueOf(1), jdbcTemplate.queryForObject("select count(*)::int from public.consent_notice_purpose where organisation_id = ?", Integer.class, b.getOrganisationId()));
        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from public.consent_notice_purpose where organisation_id = ?", Integer.class, a.getOrganisationId()));
    }

    @Test
    public void groupMembersDataItemCannotBeUsed() throws Exception {
        asAdmin(b);
        mockMvc.perform(MockMvcRequestBuilders.post("/web/consentPersonalDataItem").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("uuid", "b-item", "name", "Boat", "groupCode", "LIVELIHOODS", "isSensitive", false)))).andExpect(status().isOk());

        asAdmin(a);
        ConsentNoticeVersion aDraft = service.createDraft(aPerson.getUuid());
        var tree = TestConsentNoticeService.completeTree(0, aPerson.getUuid());
        var purpose = tree.purposes().get(0);
        var withItem = new org.avni.server.web.request.consent.ConsentNoticeTreeContract(0, null, tree.domain(), tree.headingCode(), tree.retentionCount(),
                tree.retentionUnit(), tree.retentionTrigger(), tree.withdrawalChannels(), tree.withdrawalEffect(), tree.replyDays(),
                java.util.List.of(new org.avni.server.web.request.consent.ConsentNoticeTreeContract.PurposeContract(purpose.uuid(), purpose.name(),
                        purpose.categoryCode(), null, purpose.dataItemCodes(), java.util.List.of("b-item"), purpose.conditionCodes(), purpose.collectionMethodCodes(), purpose.internalTagCodes(), purpose.links(), null)),
                tree.recipients());
        mockMvc.perform(MockMvcRequestBuilders.put(ROUTE + "/" + aDraft.getUuid()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(withItem)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.problems[0].field").value("orgDataItemUuids"))
                .andExpect(jsonPath("$.problems[0].message").value("\"b-item\" is not one of this organisation's data items"));
        mockMvc.perform(get("/web/consentPersonalDataItem")).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
    }

    private void asAdmin(TestDataSetupService.TestOrganisationData organisation) {
        User admin = organisation.getUser();
        setUser(admin);
        if (!userRepository.hasAllPrivileges(admin.getId())) {
            Group administrators = groupRepository.save(new TestGroupBuilder().withMandatoryFieldsForNewEntity().withAllPrivileges(true).build());
            userGroupRepository.save(new TestUserGroupBuilder().withGroup(administrators).withUser(admin).build());
        }
    }
}
