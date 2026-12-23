package org.avni.server.web.consent;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.dao.GroupRepository;
import org.avni.server.dao.UserGroupRepository;
import org.avni.server.domain.Group;
import org.avni.server.domain.User;
import org.avni.server.domain.factory.access.TestGroupBuilder;
import org.avni.server.domain.factory.access.TestUserGroupBuilder;
import org.avni.server.service.builder.TestConsentNoticeService;
import org.avni.server.service.builder.TestDataSetupService;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.*;
import static org.junit.Assert.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The organisation's own personal data items at /web/consentPersonalDataItem: anyone signed in reads them, Edit
 * consent notice changes them, a voided item's name is free again, and organisations in a group see only their own.
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class ConsentPersonalDataItemControllerIntegrationTest extends AbstractControllerIntegrationTest {
    private static final String ROUTE = "/web/consentPersonalDataItem";

    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private TestConsentNoticeService testConsentNoticeService;
    @Autowired
    private GroupRepository groupRepository;
    @Autowired
    private UserGroupRepository userGroupRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private org.avni.server.dao.consent.ConsentPersonalDataItemRepository dataItemRepository;

    private TestDataSetupService.TestOrganisationData organisationData;

    @Before
    public void setUp() throws Exception {
        super.setUp();
        organisationData = testDataSetupService.setupOrganisation();
        testConsentNoticeService.releaseNoticeV1(null);
        asAdmin(organisationData);
    }

    @After
    public void removeTheGroup() {
        setUser(userRepository.getDefaultSuperAdmin());
        jdbcTemplate.update("delete from public.organisation_group_organisation where organisation_group_id in (select id from public.organisation_group where db_user = 'item_group_login')");
        jdbcTemplate.update("delete from public.organisation_group where db_user = 'item_group_login'");
    }

    @Test
    public void createEditVoidWithPrivilege() throws Exception {
        Map<?, ?> created = send("POST", ROUTE, item("di-1", "Ration shop visits", "SOCIAL_AND_ECONOMIC", false), 200);
        assertEquals(List.of("uuid", "name", "groupCode", "isSensitive", "translations", "voided"), List.copyOf(created.keySet()));
        assertEquals("di-1", created.get("uuid"));
        assertEquals("Ration shop visits", created.get("name"));
        assertEquals("SOCIAL_AND_ECONOMIC", created.get("groupCode"));
        assertEquals(false, created.get("isSensitive"));
        assertEquals(Map.of(), created.get("translations"));
        assertEquals(false, created.get("voided"));

        Map<String, Object> edit = item(null, "  Ration shop visits per month ", "LIVELIHOODS", true);
        edit.put("translations", Map.of("hi_IN", Map.of("name", Map.of("text", "राशन दुकान", "source", "Ration shop visits per month"))));
        Map<?, ?> edited = send("PUT", ROUTE + "/di-1", edit, 200);
        assertEquals("Ration shop visits per month", edited.get("name"));
        assertEquals("LIVELIHOODS", edited.get("groupCode"));
        assertEquals(true, edited.get("isSensitive"));
        assertEquals("राशन दुकान", ((Map<?, ?>) ((Map<?, ?>) ((Map<?, ?>) edited.get("translations")).get("hi_IN")).get("name")).get("text"));

        Map<?, ?> voided = send("DELETE", ROUTE + "/di-1", null, 200);
        assertEquals(true, voided.get("voided"));
        assertEquals(true, voided.get("name").toString().startsWith("Ration shop visits per month (voided~"));
        mockMvc.perform(get(ROUTE + "/di-1")).andExpect(status().isOk()).andExpect(jsonPath("$.voided").value(true));
    }

    @Test
    public void anySignedInUserCanList() throws Exception {
        send("POST", ROUTE, item(null, "Ration shop visits", "SOCIAL_AND_ECONOMIC", false), 200);
        send("POST", ROUTE, item(null, "Boat owned", "LIVELIHOODS", false), 200);
        send("POST", ROUTE, item("gone", "Old item", "LIVELIHOODS", false), 200);
        send("DELETE", ROUTE + "/gone", null, 200);

        setUser(organisationData.getUser2());
        mockMvc.perform(get(ROUTE)).andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].name").value("Boat owned"))
                .andExpect(jsonPath("$[1].name").value("Ration shop visits"));
    }

    @Test
    public void listShowsOnlyThisOrganisationsItems() throws Exception {
        TestDataSetupService.TestOrganisationData other = testDataSetupService.setupOrganisation("itemsother");
        setUser(userRepository.getDefaultSuperAdmin());
        Long groupId = jdbcTemplate.queryForObject("insert into public.organisation_group (name, db_user, account_id) select 'Item group', 'item_group_login', account_id from public.organisation where id = ? returning id",
                Long.class, organisationData.getOrganisationId());
        for (TestDataSetupService.TestOrganisationData member : List.of(organisationData, other)) {
            jdbcTemplate.update("insert into public.organisation_group_organisation (name, organisation_group_id, organisation_id) values ('member', ?, ?)", groupId, member.getOrganisationId());
        }
        asAdmin(other);
        send("POST", ROUTE, item("theirs", "Their item", "LIVELIHOODS", false), 200);

        asAdmin(organisationData);
        mockMvc.perform(get(ROUTE)).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
        mockMvc.perform(get(ROUTE + "/theirs")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Personal data item theirs not found"));
        send("PUT", ROUTE + "/theirs", item(null, "Mine now", "LIVELIHOODS", false), 404);
    }

    @Test
    public void eachWriteWithoutPrivilegeIs403WithAMessage() throws Exception {
        send("POST", ROUTE, item("di-1", "Ration shop visits", "SOCIAL_AND_ECONOMIC", false), 200);
        setUser(organisationData.getUser2());

        perform("POST", ROUTE, item(null, "Another", "LIVELIHOODS", false)).andExpect(status().isForbidden()).andExpect(jsonPath("$.message", not(emptyOrNullString())));
        perform("PUT", ROUTE + "/di-1", item(null, "Another", "LIVELIHOODS", false)).andExpect(status().isForbidden()).andExpect(jsonPath("$.message", not(emptyOrNullString())));
        perform("DELETE", ROUTE + "/di-1", null).andExpect(status().isForbidden()).andExpect(jsonPath("$.message", not(emptyOrNullString())));
        mockMvc.perform(get(ROUTE + "/di-1")).andExpect(status().isOk()).andExpect(jsonPath("$.voided").value(false));
    }

    /**
     * avni-webapp#1870 sends its own uuid on every attempt, so a retry after a lost reply gets the item it created.
     */
    @Test
    public void aRetriedCreateAnswersTheItemAlreadyMade() throws Exception {
        Map<?, ?> first = send("POST", ROUTE, item("di-1", "Ration card", "ID_NUMBERS", false), 200);

        Map<?, ?> retry = send("POST", ROUTE, item("di-1", " Ration card ", "ID_NUMBERS", false), 200);

        assertEquals(first, retry);
        assertEquals(Integer.valueOf(1), jdbcTemplate.queryForObject("select count(*)::int from consent_personal_data_item where uuid = 'di-1'", Integer.class));
    }

    @Test
    public void aCreateReusingAUuidWithOtherDetailsIs409() throws Exception {
        send("POST", ROUTE, item("di-1", "Ration card", "ID_NUMBERS", false), 200);

        for (Map<String, Object> other : List.of(item("di-1", "Boat", "ID_NUMBERS", false), item("di-1", "Ration card", "LIVELIHOODS", false),
                item("di-1", "Ration card", "ID_NUMBERS", true))) {
            perform("POST", ROUTE, other).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.message").value("Personal data item di-1 was already created with different details. Reload the list to see it"));
        }
        mockMvc.perform(get(ROUTE + "/di-1")).andExpect(jsonPath("$.name").value("Ration card")).andExpect(jsonPath("$.isSensitive").value(false));
    }

    @Test
    public void voidedItemFreesItsName() throws Exception {
        send("POST", ROUTE, item("di-1", "Ration card", "ID_NUMBERS", false), 200);
        send("DELETE", ROUTE + "/di-1", null, 200);

        send("POST", ROUTE, item(null, "Ration card", "ID_NUMBERS", false), 200);
    }

    @Test
    public void duplicateLiveNameIsRefusedNamingIt() throws Exception {
        send("POST", ROUTE, item(null, "Ration card", "ID_NUMBERS", false), 200);

        perform("POST", ROUTE, item(null, " ration CARD ", "ID_NUMBERS", false))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("A personal data item named ration CARD already exists"));
        perform("POST", ROUTE, item(null, "  ", "ID_NUMBERS", false))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("A personal data item needs a name"));
    }

    @Test
    public void nameOver255IsRefused() throws Exception {
        send("POST", ROUTE, item(null, "x".repeat(255), "ID_NUMBERS", false), 200);

        perform("POST", ROUTE, item(null, "y".repeat(256), "ID_NUMBERS", false))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("A personal data item's name can be at most 255 characters"));
    }

    /**
     * Past the checks, the database refuses a second item with a live item's name or a used uuid. Each refusal is
     * told apart by the rule it broke, so a uuid clash is never blamed on the name.
     */
    @Test
    public void theDatabasesRefusalIsToldApartByTheRuleItBroke() {
        send0("di-1", "Ration card");
        org.springframework.dao.DataIntegrityViolationException sameName = refusal("di-2", "RATION card");
        org.springframework.dao.DataIntegrityViolationException sameUuid = refusal("di-1", "Boat");

        assertEquals("A personal data item named Ration card already exists",
                org.avni.server.service.consent.ConsentPersonalDataItemService.refusal(sameName, "Ration card", "di-2").getMessage());
        assertEquals("Personal data item di-1 was already created with different details. Reload the list to see it",
                org.avni.server.service.consent.ConsentPersonalDataItemService.refusal(sameUuid, "Boat", "di-1").getMessage());
    }

    private void send0(String uuid, String name) {
        dataItemRepository.saveAndFlush(newItem(uuid, name));
    }

    private org.springframework.dao.DataIntegrityViolationException refusal(String uuid, String name) {
        try {
            dataItemRepository.saveAndFlush(newItem(uuid, name));
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            return e;
        }
        throw new AssertionError("The database accepted " + uuid + " " + name);
    }

    private static org.avni.server.domain.consent.ConsentPersonalDataItem newItem(String uuid, String name) {
        org.avni.server.domain.consent.ConsentPersonalDataItem item = new org.avni.server.domain.consent.ConsentPersonalDataItem();
        item.setUuid(uuid);
        item.setName(name);
        item.setGroupCode("ID_NUMBERS");
        item.updateAudit();
        return item;
    }

    @Test
    public void unknownGroupIsRefusedListingTheGroups() throws Exception {
        perform("POST", ROUTE, item(null, "Ration card", "MADE_UP", false))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", startsWith("MADE_UP is not a data item group in notice.v1. Use one of: ")))
                .andExpect(jsonPath("$.message", containsString("SOCIAL_AND_ECONOMIC")));
    }

    @Test
    public void translationsMustBeTextWithItsSource() throws Exception {
        Map<String, Object> body = item(null, "Ration card", "ID_NUMBERS", false);
        body.put("translations", Map.of("hi_IN", Map.of("name", "राशन")));

        perform("POST", ROUTE, body).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Translations must give, for each language, the text and the English it was made from"));
    }

    @Test
    public void noReleasedWordingSetIs404WithItsReason() throws Exception {
        setUser(userRepository.getDefaultSuperAdmin());
        jdbcTemplate.execute("TRUNCATE consent_withdrawal, consent, consent_notice_purpose_link, consent_notice_recipient, consent_notice_purpose, consent_personal_data_item, published_consent_notice, consent_notice_version, consent_template_set_language, consent_template_set");
        asAdmin(organisationData);

        perform("POST", ROUTE, item(null, "Ration card", "ID_NUMBERS", false))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Avni's notice wording isn't set up on this server yet"));
    }

    private static Map<String, Object> item(String uuid, String name, String group, boolean sensitive) {
        Map<String, Object> item = new LinkedHashMap<>();
        if (uuid != null) item.put("uuid", uuid);
        item.put("name", name);
        item.put("groupCode", group);
        item.put("isSensitive", sensitive);
        return item;
    }

    private ResultActions perform(String method, String path, Object body) throws Exception {
        var request = MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(method), path);
        if (body != null) request = request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        return mockMvc.perform(request);
    }

    private Map<?, ?> send(String method, String path, Object body, int expectedStatus) throws Exception {
        MvcResult result = perform(method, path, body).andReturn();
        assertEquals(result.getResponse().getContentAsString(), expectedStatus, result.getResponse().getStatus());
        return mapper.readValue(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8), Map.class);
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
