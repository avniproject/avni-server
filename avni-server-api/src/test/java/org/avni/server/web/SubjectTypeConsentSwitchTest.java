package org.avni.server.web;

import org.avni.server.application.FormType;
import org.avni.server.application.Subject;
import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.dao.application.FormMappingRepository;
import org.avni.server.dao.application.FormRepository;
import org.avni.server.domain.factory.metadata.FormMappingBuilder;
import org.avni.server.domain.factory.metadata.TestFormBuilder;
import org.avni.server.service.builder.TestConsentNoticeService;
import org.avni.server.service.consent.ConsentNoticeVersionService;
import org.avni.server.dao.GroupRepository;
import org.avni.server.dao.OperationalSubjectTypeRepository;
import org.avni.server.dao.SubjectTypeRepository;
import org.avni.server.dao.UserGroupRepository;
import org.avni.server.domain.Group;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.User;
import org.avni.server.domain.factory.access.TestGroupBuilder;
import org.avni.server.domain.factory.access.TestUserGroupBuilder;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.service.SubjectTypeService;
import org.avni.server.service.builder.TestDataSetupService;
import org.avni.server.service.builder.TestSubjectTypeService;
import org.avni.server.web.request.SubjectTypeContract;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The four consent keys of a subject type's settings change only through the consent switch's own save.
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class SubjectTypeConsentSwitchTest extends AbstractControllerIntegrationTest {
    private static final String D = "2026-12-01T10:00:00.000Z";

    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private TestSubjectTypeService testSubjectTypeService;
    @Autowired
    private SubjectTypeRepository subjectTypeRepository;
    @Autowired
    private OperationalSubjectTypeRepository operationalSubjectTypeRepository;
    @Autowired
    private SubjectTypeService subjectTypeService;
    @Autowired
    private GroupRepository groupRepository;
    @Autowired
    private TestConsentNoticeService testConsentNoticeService;
    @Autowired
    private ConsentNoticeVersionService versionService;
    @Autowired
    private FormRepository formRepository;
    @Autowired
    private FormMappingRepository formMappingRepository;
    @Autowired
    private UserGroupRepository userGroupRepository;

    private TestDataSetupService.TestOrganisationData own;
    private SubjectType person;

    @Before
    public void setUp() throws Exception {
        super.setUp();
        own = testDataSetupService.setupOrganisation("stconsent");
        asAdmin(own);
        person = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Person").setType(Subject.Person).build());
    }

    // Task 5: every other save keeps the four keys as stored

    @Test
    public void consentSwitchViaSubjectTypesPostIsIgnored() throws Exception {
        SubjectTypeContract contract = SubjectTypeContract.fromSubjectType(reload());
        contract.setSettings(new JsonObject().with("displayPlannedEncounters", true).with("consentRequired", true).with("consentSwitchedOnDateTime", D)
                .with("minorGuardianAllowed", true).with("disabilityGuardianAllowed", true));

        mockMvc.perform(MockMvcRequestBuilders.post("/subjectTypes").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(List.of(contract))))
                .andExpect(status().isOk());

        JsonObject settings = reload().getSettings();
        assertNoConsentKeys(settings);
        assertEquals(true, settings.get("displayPlannedEncounters"));
    }

    @Test
    public void consentSwitchInOldBundleIsIgnored() {
        storeSettings(new JsonObject().with("consentRequired", true).with("consentSwitchedOnDateTime", D).with("minorGuardianAllowed", true));
        SubjectTypeContract fromBundle = SubjectTypeContract.fromSubjectType(reload());
        fromBundle.setSettings(new JsonObject().with("consentRequired", false).with("consentSwitchedOnDateTime", "2020-01-01T00:00:00.000Z")
                .with("minorGuardianAllowed", false));

        subjectTypeService.saveSubjectTypesFromBundle(new SubjectTypeContract[]{fromBundle});

        JsonObject settings = reload().getSettings();
        assertEquals(true, settings.get("consentRequired"));
        assertEquals(D, settings.get("consentSwitchedOnDateTime"));
        assertEquals(true, settings.get("minorGuardianAllowed"));

        storeSettings(new JsonObject().with("displayPlannedEncounters", true));
        SubjectTypeContract consentOn = SubjectTypeContract.fromSubjectType(reload());
        consentOn.setSettings(new JsonObject().with("consentRequired", true).with("consentSwitchedOnDateTime", D));

        subjectTypeService.saveSubjectTypesFromBundle(new SubjectTypeContract[]{consentOn});

        assertNoConsentKeys(reload().getSettings());
    }

    @Test
    public void newSubjectTypeCreatedWithConsentKeysGetsNone() throws Exception {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("name", "Patient");
        request.put("type", "Person");
        request.put("active", true);
        request.put("settings", Map.of("displayRegistrationDetails", true, "consentRequired", true, "consentSwitchedOnDateTime", D,
                "minorGuardianAllowed", true, "disabilityGuardianAllowed", true));

        mockMvc.perform(MockMvcRequestBuilders.post("/web/subjectType").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(request)))
                .andExpect(status().isOk());

        JsonObject settings = subjectTypeRepository.findByNameIgnoreCase("Patient").getSettings();
        assertNoConsentKeys(settings);
        assertEquals(true, settings.get("displayRegistrationDetails"));
    }

    @Test
    public void otherSettingsStillSave() throws Exception {
        storeSettings(new JsonObject().with("displayPlannedEncounters", true).with("consentRequired", true).with("consentSwitchedOnDateTime", D));
        Map<String, Object> page = appDesignerPage();
        @SuppressWarnings("unchecked") Map<String, Object> settings = (Map<String, Object>) page.get("settings");
        settings.put("displayPlannedEncounters", false);
        settings.put("consentRequired", false);

        saveAppDesignerPage(page);

        JsonObject stored = reload().getSettings();
        assertEquals(false, stored.get("displayPlannedEncounters"));
        assertEquals(true, stored.get("consentRequired"));
        assertEquals(D, stored.get("consentSwitchedOnDateTime"));
    }

    // Task 6: the switch's own save

    @Test
    public void switchOnRefusedWithoutPublishedNotice() throws Exception {
        mapConsentForm(person);
        assertRefused(person, switchBody(true, false, false), 400, "Consent can't be switched on for Person yet. It needs a published notice.");
    }

    @Test
    public void switchOnRefusedWithoutMappedConsentForm() throws Exception {
        publishNotice(person);
        assertRefused(person, switchBody(true, false, false), 400, "Consent can't be switched on for Person yet. It needs a Consent form.");
    }

    @Test
    public void switchOnRefusedWithoutEither() throws Exception {
        assertRefused(person, switchBody(true, false, false), 400, "Consent can't be switched on for Person yet. It needs a published notice and a Consent form.");
    }

    @Test
    public void switchOnRefusedForGroupHouseholdAndUserSubjectTypes() throws Exception {
        for (Subject type : List.of(Subject.Group, Subject.Household, Subject.User)) {
            SubjectType other = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("A " + type).setType(type).build());
            for (boolean on : List.of(true, false)) {
                assertRefused(other, switchBody(on, true, false), 400, "Consent can only be set up for Person and Individual subject types.");
            }
        }
    }

    @Test
    public void switchWithoutEditSubjectTypeIsRefused() throws Exception {
        readyForConsent(person);
        setUser(own.getUser2());
        assertRefused(person, switchBody(true, false, false), 403, "You need the Edit subject type permission to change consent settings.");
    }

    @Test
    public void switchForUnknownSubjectTypeIs404() throws Exception {
        mockMvc.perform(put("/web/subjectType/no-such-subject-type/consent").contentType(MediaType.APPLICATION_JSON).content(switchBody(true, false, false)))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.message").value("Subject type not found."));
    }

    @Test
    public void switchOnSucceedsAndAnswersTheFourValues() throws Exception {
        readyForConsent(person);
        String body = mockMvc.perform(put(switchPath(person)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"consentRequired\": true, \"minorGuardianAllowed\": true, \"disabilityGuardianAllowed\": false, \"consentSwitchedOnDateTime\": \"2000-01-01T00:00:00.000Z\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        @SuppressWarnings("unchecked") Map<String, Object> answer = mapper.readValue(body, Map.class);

        assertEquals(List.of("consentRequired", "consentSwitchedOnDateTime", "minorGuardianAllowed", "disabilityGuardianAllowed"), List.copyOf(answer.keySet()));
        assertEquals(true, answer.get("consentRequired"));
        assertEquals(true, answer.get("minorGuardianAllowed"));
        assertEquals(false, answer.get("disabilityGuardianAllowed"));
        String date = (String) answer.get("consentSwitchedOnDateTime");
        assertNotEquals("2000-01-01T00:00:00.000Z", date);
        assertTrue(date, date.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}Z"));
        JsonObject stored = reload().getSettings();
        assertEquals(true, stored.get("consentRequired"));
        assertEquals(date, stored.get("consentSwitchedOnDateTime"));
        assertEquals(true, stored.get("minorGuardianAllowed"));
        assertEquals(false, stored.get("disabilityGuardianAllowed"));
    }

    @Test
    public void switchedOnDateIsSetOnceAndKept() throws Exception {
        readyForConsent(person);
        String first = (String) switchTo(true, false, false).get("consentSwitchedOnDateTime");
        Thread.sleep(5);

        Map<String, Object> off = switchTo(false, false, false);
        assertEquals(false, off.get("consentRequired"));
        assertEquals(first, off.get("consentSwitchedOnDateTime"));
        assertEquals(first, switchTo(true, false, false).get("consentSwitchedOnDateTime"));
        assertEquals(first, reload().getSettings().get("consentSwitchedOnDateTime"));
    }

    @Test
    public void guardianOptionsChangeWhileConsentOff() throws Exception {
        Map<String, Object> answer = switchTo(false, true, true);

        assertEquals(false, answer.get("consentRequired"));
        assertNull(answer.get("consentSwitchedOnDateTime"));
        assertTrue(answer.containsKey("consentSwitchedOnDateTime"));
        assertEquals(true, reload().getSettings().get("minorGuardianAllowed"));
        assertEquals(true, reload().getSettings().get("disabilityGuardianAllowed"));
    }

    @Test
    public void onlyTheGuardianOptionChangesWhenConsentStaysOn() throws Exception {
        readyForConsent(person);
        String date = (String) switchTo(true, false, false).get("consentSwitchedOnDateTime");

        Map<String, Object> answer = switchTo(true, false, true);

        assertEquals(true, answer.get("consentRequired"));
        assertEquals(date, answer.get("consentSwitchedOnDateTime"));
        assertEquals(true, reload().getSettings().get("disabilityGuardianAllowed"));
    }

    @Test
    public void staleSubjectTypeSaveKeepsConsentOn() throws Exception {
        readyForConsent(person);
        Map<String, Object> stalePage = appDesignerPage();
        String date = (String) switchTo(true, true, false).get("consentSwitchedOnDateTime");

        saveAppDesignerPage(stalePage);

        JsonObject stored = reload().getSettings();
        assertEquals(true, stored.get("consentRequired"));
        assertEquals(date, stored.get("consentSwitchedOnDateTime"));
        assertEquals(true, stored.get("minorGuardianAllowed"));
    }

    private void readyForConsent(SubjectType subjectType) {
        publishNotice(subjectType);
        mapConsentForm(subjectType);
    }

    private void publishNotice(SubjectType subjectType) {
        testConsentNoticeService.releaseNoticeV1(own.getUser());
        testConsentNoticeService.giveContact(organisationRepository.findOne(own.getOrganisationId()));
        versionService.publish(testConsentNoticeService.publishableDraft(subjectType).getUuid(), "2026.1.0", true);
    }

    private void mapConsentForm(SubjectType subjectType) {
        formMappingRepository.saveFormMapping(new FormMappingBuilder()
                .withForm(formRepository.save(new TestFormBuilder().withDefaultFieldsForNewEntity().withFormType(FormType.Consent).withName("Consent form").build()))
                .withSubjectType(subjectType).build());
    }

    private static String switchPath(SubjectType subjectType) {
        return "/web/subjectType/" + subjectType.getUuid() + "/consent";
    }

    private static String switchBody(boolean consentRequired, boolean minorGuardianAllowed, boolean disabilityGuardianAllowed) throws Exception {
        return mapper.writeValueAsString(Map.of("consentRequired", consentRequired, "minorGuardianAllowed", minorGuardianAllowed,
                "disabilityGuardianAllowed", disabilityGuardianAllowed));
    }

    private Map<String, Object> switchTo(boolean consentRequired, boolean minorGuardianAllowed, boolean disabilityGuardianAllowed) throws Exception {
        String body = mockMvc.perform(put(switchPath(person)).contentType(MediaType.APPLICATION_JSON)
                        .content(switchBody(consentRequired, minorGuardianAllowed, disabilityGuardianAllowed)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        @SuppressWarnings("unchecked") Map<String, Object> answer = mapper.readValue(body, Map.class);
        return answer;
    }

    private void assertRefused(SubjectType subjectType, String body, int status, String message) throws Exception {
        JsonObject before = subjectTypeRepository.findByUuid(subjectType.getUuid()).getSettings();
        mockMvc.perform(put(switchPath(subjectType)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.message").value(message));
        assertEquals(before, subjectTypeRepository.findByUuid(subjectType.getUuid()).getSettings());
    }

    private Map<String, Object> appDesignerPage() throws Exception {
        String body = mockMvc.perform(get("/web/subjectType/" + operationalId())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        @SuppressWarnings("unchecked") Map<String, Object> page = mapper.readValue(body, Map.class);
        return page;
    }

    private void saveAppDesignerPage(Map<String, Object> page) throws Exception {
        mockMvc.perform(put("/web/subjectType/" + operationalId()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(page)))
                .andExpect(status().isOk());
    }

    private Long operationalId() {
        return operationalSubjectTypeRepository.findAll().stream().filter(o -> o.getSubjectType().getUuid().equals(person.getUuid())).findFirst().orElseThrow().getId();
    }

    private void storeSettings(JsonObject settings) {
        SubjectType subjectType = reload();
        subjectType.setSettings(settings);
        subjectTypeRepository.save(subjectType);
    }

    private SubjectType reload() {
        return subjectTypeRepository.findByUuid(person.getUuid());
    }

    private static void assertNoConsentKeys(JsonObject settings) {
        for (String key : List.of("consentRequired", "consentSwitchedOnDateTime", "minorGuardianAllowed", "disabilityGuardianAllowed")) {
            assertFalse(key + " must not be stored", settings != null && settings.containsKey(key));
        }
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
