package org.avni.server.web.consent;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.dao.GroupRepository;
import org.avni.server.dao.UserGroupRepository;
import org.avni.server.domain.Group;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.User;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import java.util.List;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class PublishedConsentNoticeWebReadTest extends AbstractControllerIntegrationTest {
    private static final String LIVE = "/web/publishedConsentNotice/live";
    private static final String LIST = "/web/publishedConsentNotice";

    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private TestSubjectTypeService testSubjectTypeService;
    @Autowired
    private TestConsentNoticeService testConsentNoticeService;
    @Autowired
    private ConsentNoticeVersionService versionService;
    @Autowired
    private GroupRepository groupRepository;
    @Autowired
    private UserGroupRepository userGroupRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private TestDataSetupService.TestOrganisationData own;
    private SubjectType person;

    @Before
    public void setUp() throws Exception {
        super.setUp();
        own = testDataSetupService.setupOrganisation("pcnweb");
        testConsentNoticeService.releaseNoticeV1(null);
        person = personFor(own);
    }

    @After
    public void removeTheGroup() {
        setUser(userRepository.getDefaultSuperAdmin());
        jdbcTemplate.update("delete from public.organisation_group_organisation where organisation_group_id in (select id from public.organisation_group where db_user = 'pcn_web_group_login')");
        jdbcTemplate.update("delete from public.organisation_group where db_user = 'pcn_web_group_login'");
    }

    @Test
    public void liveNoticeIsReturnedForSubjectType() throws Exception {
        PublishedConsentNotice live = publish(person, "2026.1.0");

        mockMvc.perform(get(LIVE).param("subjectTypeUuid", person.getUuid()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.uuid").value(live.getUuid()))
                .andExpect(jsonPath("$.subjectTypeUUID").value(person.getUuid()))
                .andExpect(jsonPath("$.versionLabel").value("2026.1.0"))
                .andExpect(jsonPath("$.versionOrder").value(1))
                .andExpect(jsonPath("$.status").value("live"))
                .andExpect(jsonPath("$.reconsentRequired").value(true))
                .andExpect(jsonPath("$.publishedDateTime").exists())
                .andExpect(jsonPath("$.documents.en").exists())
                .andExpect(jsonPath("$.completeLanguages", contains("en")))
                .andExpect(jsonPath("$.voided").value(false))
                .andExpect(jsonPath("$.contactSnapshot").doesNotExist())
                .andExpect(jsonPath("$._links").doesNotExist());
    }

    @Test
    public void liveNoticeAnswers404WhenNonePublished() throws Exception {
        mockMvc.perform(get(LIVE).param("subjectTypeUuid", person.getUuid()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("No live notice for this subject type."));
        mockMvc.perform(get(LIVE).param("subjectTypeUuid", "no-such-subject-type"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("No live notice for this subject type."));
    }

    @Test
    public void liveNoticeIgnoresGroupMembersNotice() throws Exception {
        TestDataSetupService.TestOrganisationData member = testDataSetupService.setupOrganisation("pcnwebmember");
        setUser(userRepository.getDefaultSuperAdmin());
        Long groupId = jdbcTemplate.queryForObject("insert into public.organisation_group (name, db_user, account_id) select 'Notice web group', 'pcn_web_group_login', account_id from public.organisation where id = ? returning id",
                Long.class, own.getOrganisationId());
        for (TestDataSetupService.TestOrganisationData organisation : List.of(own, member)) {
            jdbcTemplate.update("insert into public.organisation_group_organisation (name, organisation_group_id, organisation_id) values ('member', ?, ?)", groupId, organisation.getOrganisationId());
        }
        SubjectType memberPerson = personFor(member);
        publish(memberPerson, "2026.1.0");

        asAdmin(own);
        mockMvc.perform(get(LIVE).param("subjectTypeUuid", memberPerson.getUuid())).andExpect(status().isNotFound());
        mockMvc.perform(get(LIST).param("subjectTypeUuid", memberPerson.getUuid())).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    public void publishedNoticeListHasLiveAndSuperseded() throws Exception {
        PublishedConsentNotice first = publish(person, "2026.1.0");
        asAdmin(own);
        PublishedConsentNotice second = versionService.publish(
                testConsentNoticeService.complete(versionService.cloneToDraft(first.getConsentNoticeVersion().getUuid())).getUuid(), "2026.2.0", false);

        mockMvc.perform(get(LIST).param("subjectTypeUuid", person.getUuid()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].uuid").value(second.getUuid()))
                .andExpect(jsonPath("$[0].versionLabel").value("2026.2.0"))
                .andExpect(jsonPath("$[0].status").value("live"))
                .andExpect(jsonPath("$[0].completeLanguages", contains("en")))
                .andExpect(jsonPath("$[0].publishedDateTime").exists())
                .andExpect(jsonPath("$[1].uuid").value(first.getUuid()))
                .andExpect(jsonPath("$[1].versionLabel").value("2026.1.0"))
                .andExpect(jsonPath("$[1].status").value("superseded"))
                .andExpect(jsonPath("$[0].documents").doesNotExist())
                .andExpect(jsonPath("$[1].documents").doesNotExist());
    }

    @Test
    public void publishedNoticeListForUnknownSubjectTypeIsEmpty() throws Exception {
        mockMvc.perform(get(LIST).param("subjectTypeUuid", "no-such-subject-type"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    private PublishedConsentNotice publish(SubjectType subjectType, String label) {
        return versionService.publish(testConsentNoticeService.publishableDraft(subjectType).getUuid(), label, true);
    }

    private SubjectType personFor(TestDataSetupService.TestOrganisationData organisation) {
        asAdmin(organisation);
        SubjectType subjectType = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Person").build());
        testConsentNoticeService.giveContact(organisationRepository.findOne(organisation.getOrganisationId()));
        return subjectType;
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
