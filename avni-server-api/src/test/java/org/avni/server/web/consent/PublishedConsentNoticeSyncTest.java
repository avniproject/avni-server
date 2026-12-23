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
import org.avni.server.framework.security.AuthenticationFilter;
import org.avni.server.service.builder.TestConsentNoticeService;
import org.avni.server.service.builder.TestDataSetupService;
import org.avni.server.service.builder.TestSubjectTypeService;
import org.avni.server.service.consent.ConsentNoticeVersionService;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The phone's pull of published notices, called over HTTP as the phone calls it: under MockMvc the sync interceptor's
 * cast to the request wrapper fails on metadata routes.
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class PublishedConsentNoticeSyncTest extends AbstractControllerIntegrationTest {
    private static final String BEGINNING = "1900-01-01T00:00:00.000Z";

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
        own = testDataSetupService.setupOrganisation("pcnown");
        testConsentNoticeService.releaseNoticeV1(null);
        person = personFor(own);
    }

    @After
    public void removeTheGroup() {
        setUser(userRepository.getDefaultSuperAdmin());
        jdbcTemplate.update("delete from public.organisation_group_organisation where organisation_group_id in (select id from public.organisation_group where db_user = 'pcn_group_login')");
        jdbcTemplate.update("delete from public.organisation_group where db_user = 'pcn_group_login'");
    }

    @Test
    public void draftsNeverSync() throws Exception {
        asAdmin(own);
        testConsentNoticeService.publishableDraft(person);

        assertTrue(notices(pull(own, BEGINNING)).isEmpty());
    }

    @Test
    public void supersededNoticesSyncSoOldConsentsResolve() throws Exception {
        asAdmin(own);
        PublishedConsentNotice first = versionService.publish(testConsentNoticeService.publishableDraft(person).getUuid(), "2026.1.0", true);
        List<Map<String, Object>> firstPull = notices(pull(own, BEGINNING));
        assertEquals(1, firstPull.size());
        assertEquals(first.getUuid(), firstPull.get(0).get("uuid"));
        assertEquals("live", firstPull.get(0).get("status"));
        String lastSync = new DateTime(DateTimeZone.UTC).toString();
        Thread.sleep(10);

        asAdmin(own);
        ConsentNoticeVersion next = versionService.cloneToDraft(first.getConsentNoticeVersion().getUuid());
        PublishedConsentNotice second = versionService.publish(testConsentNoticeService.complete(next).getUuid(), "2026.2.0", false);

        List<Map<String, Object>> nextPull = notices(pull(own, lastSync));
        assertEquals(2, nextPull.size());
        Map<String, Object> replaced = byUuid(nextPull, first.getUuid());
        Map<String, Object> live = byUuid(nextPull, second.getUuid());
        assertEquals("superseded", replaced.get("status"));
        assertEquals("live", live.get("status"));
    }

    @Test
    public void phoneSyncsOnlyOwnOrganisationsNotices() throws Exception {
        TestDataSetupService.TestOrganisationData parent = testDataSetupService.setupOrganisation("pcnparent");
        TestDataSetupService.TestOrganisationData groupMember = testDataSetupService.setupOrganisation("pcnmember");
        setUser(userRepository.getDefaultSuperAdmin());
        jdbcTemplate.update("update public.organisation set parent_organisation_id = ? where id = ?", parent.getOrganisationId(), own.getOrganisationId());
        Long groupId = jdbcTemplate.queryForObject("insert into public.organisation_group (name, db_user, account_id) select 'Notice sync group', 'pcn_group_login', account_id from public.organisation where id = ? returning id",
                Long.class, own.getOrganisationId());
        for (TestDataSetupService.TestOrganisationData member : List.of(own, groupMember)) {
            jdbcTemplate.update("insert into public.organisation_group_organisation (name, organisation_group_id, organisation_id) values ('member', ?, ?)", groupId, member.getOrganisationId());
        }
        String parentNotice = publishOne(parent, personFor(parent));
        String memberNotice = publishOne(groupMember, personFor(groupMember));
        String ownNotice = publishOne(own, person);

        List<Map<String, Object>> pulled = notices(pull(own, BEGINNING));

        assertEquals(List.of(ownNotice), pulled.stream().map(notice -> notice.get("uuid")).toList());
        assertNotEquals(parentNotice, memberNotice);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void pullResourceCarriesWhatThePhoneReads() throws Exception {
        String uuid = publishOne(own, person);

        Map<String, Object> body = pull(own, BEGINNING);
        Map<String, Object> notice = notices(body).get(0);

        assertEquals(uuid, notice.get("uuid"));
        assertEquals("2026.1.0", notice.get("versionLabel"));
        assertEquals(1, notice.get("versionOrder"));
        assertEquals("live", notice.get("status"));
        assertEquals(true, notice.get("reconsentRequired"));
        assertNotNull(notice.get("publishedDateTime"));
        assertTrue(((Map<String, Object>) notice.get("documents")).get("en") instanceof Map);
        assertEquals(List.of("en"), notice.get("completeLanguages"));
        assertEquals(false, notice.get("voided"));
        assertEquals(person.getUuid(), ((Map<String, Map<String, Object>>) notice.get("_links")).get("subjectTypeUUID").get("href"));
        for (String hidden : List.of("contactSnapshot", "templateSet", "consentNoticeVersion", "subjectType", "live")) {
            assertFalse(hidden + " must not be sent", notice.containsKey(hidden));
        }
        assertEquals(1, ((Map<String, Object>) body.get("page")).get("totalPages"));
    }

    @Test
    public void onlyTheSyncRouteIsMapped() throws Exception {
        String uuid = publishOne(own, person);
        asAdmin(own);
        mockMvc.perform(get("/publishedConsentNotice/" + uuid)).andExpect(status().isNotFound());
    }

    private String publishOne(TestDataSetupService.TestOrganisationData organisation, SubjectType subjectType) {
        asAdmin(organisation);
        return versionService.publish(testConsentNoticeService.publishableDraft(subjectType).getUuid(), "2026.1.0", true).getUuid();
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

    @SuppressWarnings("unchecked")
    private Map<String, Object> pull(TestDataSetupService.TestOrganisationData organisation, String lastModifiedDateTime) throws Exception {
        String username = organisation.getUser().getUsername();
        template.getRestTemplate().setInterceptors(Collections.singletonList((request, body, execution) -> {
            request.getHeaders().add(AuthenticationFilter.USER_NAME_HEADER, username);
            return execution.execute(request, body);
        }));
        String path = UriComponentsBuilder.fromPath("/publishedConsentNotice/search/lastModified")
                .queryParam("lastModifiedDateTime", lastModifiedDateTime)
                .queryParam("now", "2100-01-01T00:00:00.000Z")
                .queryParam("size", "100")
                .queryParam("page", "0")
                .toUriString();
        ResponseEntity<String> response = template.getForEntity(path, String.class);
        assertEquals(response.getBody(), HttpStatus.OK, response.getStatusCode());
        return mapper.readValue(response.getBody(), Map.class);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> notices(Map<String, Object> body) {
        Map<String, Object> embedded = (Map<String, Object>) body.get("_embedded");
        if (embedded == null) return List.of();
        return (List<Map<String, Object>>) embedded.getOrDefault("publishedConsentNotice", List.of());
    }

    private static Map<String, Object> byUuid(List<Map<String, Object>> notices, String uuid) {
        return notices.stream().filter(notice -> uuid.equals(notice.get("uuid"))).findFirst().orElseThrow(() -> new AssertionError(uuid + " not pulled"));
    }
}
