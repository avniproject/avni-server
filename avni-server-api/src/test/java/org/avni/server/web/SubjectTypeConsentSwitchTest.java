package org.avni.server.web;

import org.avni.server.common.AbstractControllerIntegrationTest;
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
    private UserGroupRepository userGroupRepository;

    private TestDataSetupService.TestOrganisationData own;
    private SubjectType person;

    @Before
    public void setUp() throws Exception {
        super.setUp();
        own = testDataSetupService.setupOrganisation("stconsent");
        asAdmin(own);
        person = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Person").setType(org.avni.server.application.Subject.Person).build());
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
