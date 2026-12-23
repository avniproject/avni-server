package org.avni.server.service;

import org.springframework.transaction.annotation.Transactional;
import org.avni.server.application.KeyType;
import org.avni.server.application.OrganisationConfigSettingKey;
import org.avni.server.dao.OrganisationConfigRepository;
import org.avni.server.domain.*;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.consent.DataProtectionContactValidator;
import org.avni.server.util.BadRequestError;
import org.avni.server.web.request.OrganisationConfigRequest;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.powermock.core.classloader.annotations.PrepareForTest;

import java.util.*;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.mockito.Mockito.*;

@PrepareForTest({UserContextHolder.class})
@Transactional
public class OrganisationConfigServiceTest {
    // Saving the first export setting used to replace the whole settings with an empty object, losing the
    // languages and the data protection contact.
    @Test
    public void savingTheFirstExportSettingKeepsTheSettings() {
        OrganisationConfigRepository repository = mock(OrganisationConfigRepository.class);
        OrganisationConfig organisationConfig = new OrganisationConfig();
        JsonObject settings = new JsonObject()
                .with(OrganisationConfigSettingKey.languages.name(), List.of("en"))
                .with(DataProtectionContactValidator.KEY, new HashMap<>(Map.of("name", "A. Person")));
        organisationConfig.setSettings(settings);
        when(repository.findAllByIsVoidedFalse()).thenReturn(List.of(organisationConfig));
        OrganisationConfigService service = new OrganisationConfigService(repository, null, null, null, null);

        service.saveNewExportSettings("monthly", new JsonObject().with("format", "csv"));

        assertEquals(List.of("en"), organisationConfig.getSettings().get(OrganisationConfigSettingKey.languages.name()));
        assertTrue(organisationConfig.getSettings().containsKey(DataProtectionContactValidator.KEY));
        assertTrue(organisationConfig.getExportSettings().containsKey("monthly"));
    }

    @Test
    public void shouldRetrieveOptionalObjectFromOrganisationSettings() {
        OrganisationConfigRepository organisationRepository = mock(OrganisationConfigRepository.class);
        OrganisationConfig organisationConfig = new OrganisationConfig();
        JsonObject settings = new JsonObject().with(OrganisationConfigSettingKey.customRegistrationLocations.name(), true);
        organisationConfig.setSettings(settings);
        when(organisationRepository.findByOrganisationId(25l)).thenReturn(organisationConfig);
        OrganisationConfigService organisationConfigService = new OrganisationConfigService(organisationRepository, null, null, null, null);

        Organisation organisation = new Organisation();
        organisation.setId(25l);
        Optional<Object> enableComments = organisationConfigService.getOrganisationSettingsValue(organisation, OrganisationConfigSettingKey.enableComments);
        Optional<Object> optionalKeyValue = organisationConfigService.getOrganisationSettingsValue(organisation, OrganisationConfigSettingKey.customRegistrationLocations);

        assertThat(enableComments.isPresent(), is(false));
        assertThat(optionalKeyValue.isPresent(), is(true));
        assertThat(optionalKeyValue.get(), is(true));
    }

    @Test
    public void shouldCheckIfMessagingFeatureEnabled() {
        OrganisationConfigRepository organisationConfigRepository = mock(OrganisationConfigRepository.class);
        long organisationId = 25l;
        UserContext context = new UserContext();
        Organisation organisation = new Organisation();
        organisation.setId(organisationId);
        context.setOrganisation(organisation);
        UserContextHolder.create(context);

        OrganisationConfig organisationConfigWithoutMessagingEnabled = new OrganisationConfig();
        organisationConfigWithoutMessagingEnabled.setSettings(new JsonObject());
        OrganisationConfig organisationConfigWithMessagingEnabled = new OrganisationConfig();
        JsonObject settings = new JsonObject().with(OrganisationConfigSettingKey.enableMessaging.name(), true);
        organisationConfigWithMessagingEnabled.setSettings(settings);
        when(organisationConfigRepository.findByOrganisationId(organisationId)).thenReturn(organisationConfigWithoutMessagingEnabled).thenReturn(organisationConfigWithMessagingEnabled);
        OrganisationConfigService organisationConfigService = new OrganisationConfigService(organisationConfigRepository, null, null, null, null);

        assertThat(organisationConfigService.isMessagingEnabled(), is(false));
        assertThat(organisationConfigService.isMessagingEnabled(), is(true));
    }

    @Test
    public void shouldRemoveVoidedAddressLevelTypeFromCustomRegistrationLocations() {
        // Setup
        OrganisationConfigRepository organisationConfigRepository = mock(OrganisationConfigRepository.class);
        OrganisationConfigService organisationConfigService = new OrganisationConfigService(organisationConfigRepository, null, null, null, null);

        // Create test data
        Organisation organisation = new Organisation();
        organisation.setId(1L);

        // Create subject type setting with two location types
        SubjectTypeSetting setting = new SubjectTypeSetting();
        setting.setSubjectTypeUUID("subject-type-1");
        setting.setLocationTypeUUIDs(Arrays.asList("location-type-1", "location-type-2", "location-type-to-void"));

        // Create mock OrganisationConfig with the setting
        OrganisationConfig orgConfig = new OrganisationConfig();
        JsonObject settings = new JsonObject();
        List<SubjectTypeSetting> customRegistrationLocations = new ArrayList<>();
        customRegistrationLocations.add(setting);
        settings.put(KeyType.customRegistrationLocations.toString(), customRegistrationLocations);
        orgConfig.setSettings(settings);

        when(organisationConfigRepository.findByOrganisationId(1L)).thenReturn(orgConfig);

        // Execute method - remove the voided address level type
        organisationConfigService.removeVoidedAddressLevelTypeFromCustomRegistrationLocations(
                organisation, "location-type-to-void");

        // Verify that the repository was called to save the updated config
        ArgumentCaptor<OrganisationConfig> configCaptor = ArgumentCaptor.forClass(OrganisationConfig.class);
        verify(organisationConfigRepository).save(configCaptor.capture());

        // Verify that the voided address level type was removed
        OrganisationConfig savedConfig = configCaptor.getValue();
        List<SubjectTypeSetting> updatedSettings = savedConfig.getCustomRegistrationLocations();
        assertEquals(1, updatedSettings.size());

        SubjectTypeSetting updatedSetting = updatedSettings.get(0);
        assertEquals("subject-type-1", updatedSetting.getSubjectTypeUUID());
        assertEquals(2, updatedSetting.getLocationTypeUUIDs().size());
        assertTrue(updatedSetting.getLocationTypeUUIDs().contains("location-type-1"));
        assertTrue(updatedSetting.getLocationTypeUUIDs().contains("location-type-2"));
    }

    @Test
    public void shouldRemoveEntireSettingWhenAllLocationTypesVoided() {
        // Setup
        OrganisationConfigRepository organisationConfigRepository = mock(OrganisationConfigRepository.class);
        OrganisationConfigService organisationConfigService = new OrganisationConfigService(organisationConfigRepository, null, null, null, null);

        // Create test data
        Organisation organisation = new Organisation();
        organisation.setId(1L);

        // Create subject type setting with only the location type that will be voided
        SubjectTypeSetting setting = new SubjectTypeSetting();
        setting.setSubjectTypeUUID("subject-type-1");
        setting.setLocationTypeUUIDs(Collections.singletonList("location-type-to-void"));

        // Create a second setting that should be unaffected
        SubjectTypeSetting otherSetting = new SubjectTypeSetting();
        otherSetting.setSubjectTypeUUID("subject-type-2");
        otherSetting.setLocationTypeUUIDs(Collections.singletonList("location-type-other"));

        // Create mock OrganisationConfig with the settings
        OrganisationConfig orgConfig = new OrganisationConfig();
        JsonObject settings = new JsonObject();
        List<SubjectTypeSetting> customRegistrationLocations = new ArrayList<>();
        customRegistrationLocations.add(setting);
        customRegistrationLocations.add(otherSetting);
        settings.put(KeyType.customRegistrationLocations.toString(), customRegistrationLocations);
        orgConfig.setSettings(settings);

        when(organisationConfigRepository.findByOrganisationId(1L)).thenReturn(orgConfig);

        // Execute method - remove the only location type from the first setting
        organisationConfigService.removeVoidedAddressLevelTypeFromCustomRegistrationLocations(
                organisation, "location-type-to-void");

        // Verify that the repository was called to save the updated config
        ArgumentCaptor<OrganisationConfig> configCaptor = ArgumentCaptor.forClass(OrganisationConfig.class);
        verify(organisationConfigRepository).save(configCaptor.capture());

        // Verify that the entire setting was removed
        OrganisationConfig savedConfig = configCaptor.getValue();
        List<SubjectTypeSetting> updatedSettings = savedConfig.getCustomRegistrationLocations();
        assertEquals(1, updatedSettings.size());

        // Only the second setting should remain
        SubjectTypeSetting remainingSetting = updatedSettings.get(0);
        assertEquals("subject-type-2", remainingSetting.getSubjectTypeUUID());
        assertEquals(1, remainingSetting.getLocationTypeUUIDs().size());
        assertTrue(remainingSetting.getLocationTypeUUIDs().contains("location-type-other"));
    }

    // ---- avniproject/avni-server#1141: the data protection contact ----

    private static final String CONTACT = DataProtectionContactValidator.KEY;
    private static final long ORG_ID = 25L;

    private OrganisationConfigRepository contactRepository;
    private OrganisationConfigService contactService;
    private OrganisationConfig stored;
    private Organisation contactOrganisation;

    private void givenStoredSettings(JsonObject settings) {
        contactRepository = mock(OrganisationConfigRepository.class);
        contactService = new OrganisationConfigService(contactRepository, null, null, null, null);
        Account account = new Account();
        account.setRegion("IN");
        contactOrganisation = new Organisation();
        contactOrganisation.setId(ORG_ID);
        contactOrganisation.setAccount(account);
        UserContext context = new UserContext();
        context.setOrganisation(contactOrganisation);
        UserContextHolder.create(context);
        stored = new OrganisationConfig();
        stored.setOrganisationId(ORG_ID);
        stored.setSettings(settings);
        when(contactRepository.findByOrganisationId(ORG_ID)).thenReturn(stored);
        when(contactRepository.findAll()).thenReturn(new ArrayList<>(Collections.singletonList(stored)));
        when(contactRepository.save(any(OrganisationConfig.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static Map<String, Object> validContact() {
        Map<String, Object> contact = new HashMap<>();
        contact.put("publicName", "Example Trust");
        contact.put("role", "Data Protection Officer");
        contact.put("name", "A. Person");
        contact.put("phone", "9876543210");
        contact.put("email", "dpo@example.org");
        contact.put("staffTerm", "our team");
        contact.put("website", "https://example.org");
        return contact;
    }

    private static Map<String, Object> contactMissingRoleAndStaffTerm() {
        Map<String, Object> contact = validContact();
        contact.remove("role");
        contact.remove("staffTerm");
        return contact;
    }

    private static OrganisationConfigRequest requestWith(JsonObject settings) {
        OrganisationConfigRequest request = new OrganisationConfigRequest();
        request.setSettings(settings);
        return request;
    }

    private static JsonObject settingsWithContact(Object contact) {
        return new JsonObject().with("languages", Collections.singletonList("en")).with(CONTACT, contact);
    }

    private void assertRefused(Runnable action, String expectedFragment) {
        try {
            action.run();
        } catch (BadRequestError e) {
            assertTrue(e.getMessage(), e.getMessage().contains(expectedFragment));
            return;
        }
        fail("expected the save to be refused");
    }

    @Test
    public void updateOrganisationConfigRefusesAnInvalidContactAndLeavesStoredSettingsAlone() {
        givenStoredSettings(new JsonObject().with("languages", Collections.singletonList("en")));
        JsonObject incoming = new JsonObject()
                .with("languages", Arrays.asList("en", "hi_IN"))
                .with(CONTACT, contactMissingRoleAndStaffTerm());

        assertRefused(() -> contactService.updateOrganisationConfig(requestWith(incoming), stored), "role is required");

        assertEquals(Collections.singletonList("en"), stored.getSettings().get("languages"));
        assertTrue(!stored.getSettings().containsKey(CONTACT));
        verify(contactRepository, never()).save(any(OrganisationConfig.class));
    }

    @Test
    public void updateOrganisationConfigSavesAValidContact() {
        givenStoredSettings(new JsonObject().with("languages", Collections.singletonList("en")));

        contactService.updateOrganisationConfig(requestWith(settingsWithContact(validContact())), stored);

        assertEquals(validContact(), stored.getSettings().get(CONTACT));
        verify(contactRepository).save(stored);
    }

    @Test
    public void anUnchangedContactIsNotRevalidated() {
        Map<String, Object> incomplete = contactMissingRoleAndStaffTerm();
        givenStoredSettings(settingsWithContact(incomplete));
        JsonObject incoming = new JsonObject().with(CONTACT, new HashMap<>(incomplete)).with("searchFilters", new ArrayList<>());

        contactService.updateOrganisationConfig(requestWith(incoming), stored);

        verify(contactRepository).save(stored);
        assertTrue(stored.getSettings().containsKey("searchFilters"));
    }

    @Test
    public void updateOrganisationConfigRefusesClearingAStoredContact() {
        for (Object cleared : new Object[]{null, new HashMap<>(), ""}) {
            givenStoredSettings(settingsWithContact(validContact()));
            JsonObject incoming = new JsonObject().with(CONTACT, cleared);

            assertRefused(() -> contactService.updateOrganisationConfig(requestWith(incoming), stored), "Data protection contact");

            assertEquals(validContact(), stored.getSettings().get(CONTACT));
            verify(contactRepository, never()).save(any(OrganisationConfig.class));
        }
    }

    @Test
    public void updateOrganisationConfigKeepsAStoredContactWhenTheRequestHasNone() {
        givenStoredSettings(settingsWithContact(validContact()));

        contactService.updateOrganisationConfig(requestWith(new JsonObject().with("languages", Arrays.asList("en", "hi_IN"))), stored);

        assertEquals(validContact(), stored.getSettings().get(CONTACT));
        assertEquals(Arrays.asList("en", "hi_IN"), stored.getSettings().get("languages"));
    }

    @Test
    public void saveOrganisationConfigRefusesAnInvalidContact() {
        givenStoredSettings(new JsonObject().with("languages", Collections.singletonList("en")));

        assertRefused(() -> contactService.saveOrganisationConfig(requestWith(settingsWithContact(contactMissingRoleAndStaffTerm())), contactOrganisation), "role is required");

        verify(contactRepository, never()).save(any(OrganisationConfig.class));
    }

    @Test
    public void saveOrganisationConfigRefusesClearingAStoredContact() {
        givenStoredSettings(settingsWithContact(validContact()));

        assertRefused(() -> contactService.saveOrganisationConfig(requestWith(new JsonObject().with(CONTACT, null)), contactOrganisation), "Data protection contact");

        assertEquals(validContact(), stored.getSettings().get(CONTACT));
        verify(contactRepository, never()).save(any(OrganisationConfig.class));
    }

    @Test
    public void saveOrganisationConfigSavesAValidContact() {
        givenStoredSettings(new JsonObject().with("languages", Collections.singletonList("en")));

        OrganisationConfig saved = contactService.saveOrganisationConfig(requestWith(settingsWithContact(validContact())), contactOrganisation);

        assertEquals(validContact(), saved.getSettings().get(CONTACT));
    }

    @Test
    public void postWithoutTheContactKeepsIt() {
        givenStoredSettings(settingsWithContact(validContact()));

        OrganisationConfig saved = contactService.saveOrganisationConfig(requestWith(new JsonObject().with("languages", Arrays.asList("en", "hi_IN"))), contactOrganisation);

        assertEquals(validContact(), saved.getSettings().get(CONTACT));
        assertEquals(Arrays.asList("en", "hi_IN"), saved.getSettings().get("languages"));
    }

    @Test
    public void postWithNullSettingsKeepsTheContact() {
        givenStoredSettings(settingsWithContact(validContact()));

        OrganisationConfig saved = contactService.saveOrganisationConfig(requestWith(null), contactOrganisation);

        assertEquals(validContact(), saved.getSettings().get(CONTACT));
    }

    @Test
    public void updateOrganisationSettingsRefusesAnInvalidContact() {
        givenStoredSettings(new JsonObject().with("languages", Collections.singletonList("en")));

        assertRefused(() -> contactService.updateOrganisationSettings(new JsonObject().with(CONTACT, contactMissingRoleAndStaffTerm())), "role is required");

        assertTrue(!stored.getSettings().containsKey(CONTACT));
        verify(contactRepository, never()).save(any(OrganisationConfig.class));
    }

    @Test
    public void updateOrganisationSettingsRefusesClearingAStoredContact() {
        givenStoredSettings(settingsWithContact(validContact()));

        assertRefused(() -> contactService.updateOrganisationSettings(new JsonObject().with(CONTACT, null)), "Data protection contact");

        assertEquals(validContact(), stored.getSettings().get(CONTACT));
    }

    @Test
    public void updateSettingsRefusesAnInvalidContactKey() {
        givenStoredSettings(new JsonObject().with("languages", Collections.singletonList("en")));

        assertRefused(() -> contactService.updateSettings(CONTACT, contactMissingRoleAndStaffTerm()), "role is required");

        assertTrue(!stored.getSettings().containsKey(CONTACT));
        verify(contactRepository, never()).save(any(OrganisationConfig.class));
    }

    @Test
    public void updateSettingsRefusesClearingAStoredContact() {
        givenStoredSettings(settingsWithContact(validContact()));

        assertRefused(() -> contactService.updateSettings(CONTACT, null), "Data protection contact");

        assertEquals(validContact(), stored.getSettings().get(CONTACT));
    }

    @Test
    public void updateSettingsForAnotherKeyIsNotValidated() {
        givenStoredSettings(settingsWithContact(contactMissingRoleAndStaffTerm()));

        contactService.updateSettings("otpLength", 4);

        assertEquals(4, stored.getSettings().get("otpLength"));
        verify(contactRepository).save(stored);
    }

    private static Map<String, Object> anotherContact() {
        Map<String, Object> contact = validContact();
        contact.put("publicName", "The Bundle's Trust");
        return contact;
    }

    @Test
    public void importKeepsTheDestinationsContactWhenTheBundleCarriesAnother() {
        givenStoredSettings(settingsWithContact(validContact()));

        OrganisationConfig saved = contactService.importOrganisationConfig(
                requestWith(new JsonObject().with("languages", Arrays.asList("en", "hi_IN")).with(CONTACT, anotherContact())), contactOrganisation);

        assertEquals(validContact(), saved.getSettings().get(CONTACT));
        assertEquals(Arrays.asList("en", "hi_IN"), saved.getSettings().get("languages"));
    }

    @Test
    public void importKeepsTheDestinationsContactWhenTheBundleHasNone() {
        givenStoredSettings(settingsWithContact(validContact()));

        OrganisationConfig saved = contactService.importOrganisationConfig(
                requestWith(new JsonObject().with("languages", Arrays.asList("en", "hi_IN"))), contactOrganisation);

        assertEquals(validContact(), saved.getSettings().get(CONTACT));
    }

    @Test
    public void importIntoAnOrganisationWithNoContactDropsTheBundlesContact() {
        givenStoredSettings(new JsonObject().with("languages", Collections.singletonList("en")));

        OrganisationConfig saved = contactService.importOrganisationConfig(
                requestWith(new JsonObject().with("languages", Arrays.asList("en", "hi_IN")).with(CONTACT, anotherContact())), contactOrganisation);

        assertTrue(!saved.getSettings().containsKey(CONTACT));
        assertEquals(Arrays.asList("en", "hi_IN"), saved.getSettings().get("languages"));
    }

    @Test
    public void importWithNullSettingsKeepsTheContact() {
        givenStoredSettings(settingsWithContact(validContact()));

        OrganisationConfig saved = contactService.importOrganisationConfig(requestWith(null), contactOrganisation);

        assertEquals(validContact(), saved.getSettings().get(CONTACT));
    }

    @Test
    public void importDoesNotRefuseABundleWhoseContactIsInvalid() {
        givenStoredSettings(settingsWithContact(validContact()));

        OrganisationConfig saved = contactService.importOrganisationConfig(
                requestWith(new JsonObject().with(CONTACT, contactMissingRoleAndStaffTerm())), contactOrganisation);

        assertEquals(validContact(), saved.getSettings().get(CONTACT));
    }

    @Test
    public void importDoesNotChangeTheRequestsSettings() {
        givenStoredSettings(settingsWithContact(validContact()));
        JsonObject bundleSettings = new JsonObject().with(CONTACT, anotherContact());

        contactService.importOrganisationConfig(requestWith(bundleSettings), contactOrganisation);

        assertEquals(anotherContact(), bundleSettings.get(CONTACT));
    }

    @Test
    public void theStoredContactCanBeReadAndPutBackOntoAFreshConfig() {
        givenStoredSettings(settingsWithContact(validContact()));
        assertEquals(validContact(), contactService.getDataProtectionContact(contactOrganisation));

        OrganisationConfig fresh = contactService.createDefaultOrganisationConfig(contactOrganisation);
        assertTrue(!fresh.getSettings().containsKey(CONTACT));
        contactService.restoreDataProtectionContact(contactOrganisation, validContact());

        assertEquals(validContact(), stored.getSettings().get(CONTACT));
        assertEquals(1, ((String[]) stored.getSettings().get("languages")).length);
    }

    @Test
    public void restoringNoContactLeavesTheSettingsAsTheyAre() {
        givenStoredSettings(new JsonObject().with("languages", Collections.singletonList("en")));
        assertEquals(null, contactService.getDataProtectionContact(contactOrganisation));

        contactService.restoreDataProtectionContact(contactOrganisation, null);

        assertTrue(!stored.getSettings().containsKey(CONTACT));
        verify(contactRepository, never()).save(any(OrganisationConfig.class));
    }
}
