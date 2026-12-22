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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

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
    private org.avni.server.service.OrganisationService organisationService;
    @Autowired
    private org.avni.server.service.BundleService bundleService;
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
    @Autowired
    private javax.sql.DataSource dataSource;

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
            assertRefused(other, switchBody(true, true, false), 400, "Consent can only be set up for Person and Individual subject types.");
        }
    }

    // A subject type changed to Household by an older path, with consent still on, can always be switched off.
    @Test
    public void switchOffSucceedsForAHouseholdWithConsentOn() throws Exception {
        SubjectType household = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("A Household").setType(Subject.Household).build());
        SubjectType stored = subjectTypeRepository.findByUuid(household.getUuid());
        stored.setSettings(new JsonObject().with("consentRequired", true).with("consentSwitchedOnDateTime", D));
        subjectTypeRepository.save(stored);

        mockMvc.perform(put(switchPath(household)).contentType(MediaType.APPLICATION_JSON).content(switchBody(false, false, false)))
                .andExpect(status().isOk());

        JsonObject settings = subjectTypeRepository.findByUuid(household.getUuid()).getSettings();
        assertEquals(false, settings.get("consentRequired"));
        assertEquals(D, settings.get("consentSwitchedOnDateTime"));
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
    public void switchOnRefusedForAVoidedSubjectTypeAndSwitchOffAllowed() throws Exception {
        SubjectType voided = reload();
        voided.setVoided(true);
        voided.setSettings(new JsonObject().with("consentRequired", true).with("consentSwitchedOnDateTime", D));
        subjectTypeRepository.save(voided);

        assertRefused(person, switchBody(true, false, false), 404, "Subject type not found.");

        mockMvc.perform(put(switchPath(person)).contentType(MediaType.APPLICATION_JSON).content(switchBody(false, false, false)))
                .andExpect(status().isOk());
        assertEquals(false, reload().getSettings().get("consentRequired"));
    }

    @Test
    public void switchForTheParentOrganisationsSubjectTypeIs404() throws Exception {
        TestDataSetupService.TestOrganisationData parent = testDataSetupService.setupOrganisation("stconsentparent");
        asAdmin(parent);
        SubjectType parents = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Parent person").setType(Subject.Person).build());
        setUser(userRepository.getDefaultSuperAdmin());
        new org.springframework.jdbc.core.JdbcTemplate(dataSource).update("update public.organisation set parent_organisation_id = ? where id = ?",
                parent.getOrganisationId(), own.getOrganisationId());
        asAdmin(own);

        for (boolean on : List.of(true, false)) {
            mockMvc.perform(put(switchPath(parents)).contentType(MediaType.APPLICATION_JSON).content(switchBody(on, false, false)))
                    .andExpect(status().isNotFound())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andExpect(jsonPath("$.message").value("Subject type not found."));
        }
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

    // Task 7: the switch stays out of bundles and template organisations

    @Test
    public void consentSwitchIsNotExported() throws Exception {
        storeSettings(consentOn());

        List<Map<String, Object>> exported = exportedSubjectTypes(exportSubjectTypes(own.getOrganisationId()));

        assertFalse(exported.isEmpty());
        for (Map<String, Object> subjectType : exported) {
            @SuppressWarnings("unchecked") Map<String, Object> settings = (Map<String, Object>) subjectType.get("settings");
            assertNoConsentKeys(settings == null ? null : new JsonObject(settings));
        }
        @SuppressWarnings("unchecked") Map<String, Object> personSettings = (Map<String, Object>) exported.stream()
                .filter(subjectType -> person.getUuid().equals(subjectType.get("uuid"))).findFirst().orElseThrow().get("settings");
        assertEquals(true, personSettings.get("displayPlannedEncounters"));
    }

    @Test
    public void exportDoesNotChangeStoredSettings() throws Exception {
        storeSettings(consentOn());
        SubjectType before = reload();
        org.joda.time.DateTime lastModified = before.getLastModifiedDateTime();
        int version = before.getVersion();

        exportSubjectTypes(own.getOrganisationId());

        SubjectType after = reload();
        assertEquals(consentOn(), after.getSettings());
        assertEquals(lastModified, after.getLastModifiedDateTime());
        assertEquals(version, after.getVersion());
    }

    /**
     * The template apply job uploads the template's bundle and runs the bundle import. The job itself is not run here;
     * this generates the template's bundle as applyTemplate does and imports its subjectTypes.json as the job does.
     */
    @Test
    public void templateOrganisationApplyLeavesConsentOff() throws Exception {
        storeSettings(consentOn());
        TestDataSetupService.TestOrganisationData destination = testDataSetupService.setupOrganisation("stconsentdest");
        asAdmin(destination);

        ByteArrayOutputStream bundle = bundleService.generateBundleForOrg(own.getOrganisationId());
        SubjectTypeContract[] contracts = mapper.readValue(zipEntry(bundle, "subjectTypes.json"), SubjectTypeContract[].class);
        subjectTypeService.saveSubjectTypesFromBundle(contracts);

        SubjectType applied = subjectTypeRepository.findByUuid(person.getUuid());
        assertEquals(String.valueOf(destination.getOrganisationId()), String.valueOf(applied.getOrganisationId()));
        assertNoConsentKeys(applied.getSettings());
    }

    private static JsonObject consentOn() {
        return new JsonObject().with("displayPlannedEncounters", true).with("consentRequired", true).with("consentSwitchedOnDateTime", D)
                .with("minorGuardianAllowed", true).with("disabilityGuardianAllowed", false);
    }

    private ByteArrayOutputStream exportSubjectTypes(Long organisationId) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            organisationService.addSubjectTypesJson(organisationId, zip);
        }
        return bytes;
    }

    private List<Map<String, Object>> exportedSubjectTypes(ByteArrayOutputStream zip) throws Exception {
        @SuppressWarnings("unchecked") List<Map<String, Object>> subjectTypes = mapper.readValue(zipEntry(zip, "subjectTypes.json"), List.class);
        return subjectTypes;
    }

    private static String zipEntry(ByteArrayOutputStream zip, String name) throws Exception {
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip.toByteArray()))) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                if (entry.getName().equals(name)) return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name + " not in the bundle");
    }

    // Conductor decision 9(a): App Designer cannot change a subject type with consent on away from Person or Individual

    @Test
    public void typeChangeAwayFromPersonWhileConsentOnIsRefused() throws Exception {
        storeSettings(consentOn());
        for (String type : List.of("Household", "Group", "User")) {
            Map<String, Object> page = appDesignerPage();
            page.put("type", type);
            page.put("groupRoles", List.of());

            mockMvc.perform(put("/web/subjectType/" + operationalId()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(page)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Switch consent off before changing Person to " + type + "."));
            assertEquals(Subject.Person, reload().getType());
        }
    }

    @Test
    public void typeChangeBetweenPersonAndIndividualOrWithConsentOffIsAllowed() throws Exception {
        storeSettings(consentOn());
        Map<String, Object> page = appDesignerPage();
        page.put("type", "Individual");
        saveAppDesignerPage(page);
        assertEquals(Subject.Individual, reload().getType());

        storeSettings(new JsonObject().with("consentRequired", false).with("consentSwitchedOnDateTime", D));
        page = appDesignerPage();
        page.put("type", "Group");
        page.put("groupRoles", List.of());
        saveAppDesignerPage(page);
        assertEquals(Subject.Group, reload().getType());
    }

    @Test
    public void bulkSaveChangingTypeAwayFromPersonWhileConsentOnIsRefused() throws Exception {
        storeSettings(consentOn());
        SubjectTypeContract contract = SubjectTypeContract.fromSubjectType(reload());
        contract.setType("Household");
        contract.setHousehold(true);
        contract.setIsGroup(true);

        mockMvc.perform(MockMvcRequestBuilders.post("/subjectTypes").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(List.of(contract))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.message").value("Switch consent off before changing Person to Household."));
        assertEquals(Subject.Person, reload().getType());
        assertEquals(consentOn(), reload().getSettings());
    }

    @Test
    public void bundleChangingTypeAwayFromPersonWhileConsentOnClearsConsent() {
        storeSettings(consentOn());
        SubjectTypeContract fromBundle = SubjectTypeContract.fromSubjectType(reload());
        fromBundle.setType("Household");
        fromBundle.setHousehold(true);
        fromBundle.setIsGroup(true);
        fromBundle.setSettings(new JsonObject().with("displayPlannedEncounters", true));

        subjectTypeService.saveSubjectTypesFromBundle(new SubjectTypeContract[]{fromBundle});

        SubjectType saved = reload();
        assertEquals(Subject.Household, saved.getType());
        assertNoConsentKeys(saved.getSettings());
        assertEquals(true, saved.getSettings().get("displayPlannedEncounters"));
    }

    @Test
    public void unknownTypeInAppDesignerUpdateIsABadRequest() throws Exception {
        for (JsonObject settings : List.of(consentOn(), new JsonObject())) {
            storeSettings(settings);
            Map<String, Object> page = appDesignerPage();
            page.put("type", "Nonsense");

            mockMvc.perform(put("/web/subjectType/" + operationalId()).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(page)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("Nonsense is not a known type of subject type."));
            assertEquals(Subject.Person, reload().getType());
        }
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
