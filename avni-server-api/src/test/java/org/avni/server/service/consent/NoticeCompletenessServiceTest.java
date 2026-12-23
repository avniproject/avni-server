package org.avni.server.service.consent;

import org.avni.server.dao.consent.ConsentTemplateSetLanguageRepository;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.Locale;
import org.avni.server.domain.OrganisationConfig;
import org.avni.server.domain.consent.ConsentTemplateSet;
import org.avni.server.domain.consent.ConsentTemplateSetLanguage;
import org.avni.server.service.OrganisationConfigService;
import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class NoticeCompletenessServiceTest {
    private ConsentTemplateSetLanguageRepository languageRepository;
    private OrganisationConfigService organisationConfigService;
    private NoticeCompletenessService service;
    private ConsentTemplateSet templateSet;

    @Before
    public void setUp() {
        languageRepository = mock(ConsentTemplateSetLanguageRepository.class);
        organisationConfigService = mock(OrganisationConfigService.class);
        service = new NoticeCompletenessService(languageRepository, organisationConfigService);
        templateSet = new ConsentTemplateSet();
        templateSet.assignUUID();
    }

    private static Map<String, Object> contact() {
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

    private void givenSetHas(Locale locale, boolean voided) {
        ConsentTemplateSetLanguage language = new ConsentTemplateSetLanguage();
        language.setTemplateSet(templateSet);
        language.setLocale(locale);
        language.setVoided(voided);
        when(languageRepository.findByTemplateSetAndLocale(templateSet, locale)).thenReturn(language);
    }

    private void givenOrganisationHas(Object contact, String... languages) {
        OrganisationConfig config = new OrganisationConfig();
        JsonObject settings = new JsonObject().with("languages", Arrays.asList(languages));
        if (contact != null) settings.put(DataProtectionContactValidator.KEY, contact);
        config.setSettings(settings);
        when(organisationConfigService.getCurrentOrganisationConfig()).thenReturn(config);
    }

    @Test
    public void englishIsCompleteWhenTheSetHasEnglishAndTheContactIsComplete() {
        givenSetHas(Locale.en, false);
        givenOrganisationHas(contact(), "en");

        assertEquals(List.of("en"), service.completeLanguages(templateSet));
    }

    @Test
    public void nothingIsCompleteWhenTheSetHasNoEnglish() {
        givenOrganisationHas(contact(), "en");

        assertEquals(Collections.emptyList(), service.completeLanguages(templateSet));
    }

    @Test
    public void nothingIsCompleteWhenTheEnglishRowIsVoided() {
        givenSetHas(Locale.en, true);
        givenOrganisationHas(contact(), "en");

        assertEquals(Collections.emptyList(), service.completeLanguages(templateSet));
    }

    @Test
    public void nothingIsCompleteWithoutAContact() {
        givenSetHas(Locale.en, false);
        givenOrganisationHas(null, "en");

        assertEquals(Collections.emptyList(), service.completeLanguages(templateSet));
    }

    @Test
    public void nothingIsCompleteWithNoOrganisationConfigAtAll() {
        givenSetHas(Locale.en, false);
        when(organisationConfigService.getCurrentOrganisationConfig()).thenReturn(null);

        assertEquals(Collections.emptyList(), service.completeLanguages(templateSet));
    }

    @Test
    public void nothingIsCompleteWhenTheContactMissesARequiredField() {
        givenSetHas(Locale.en, false);
        Map<String, Object> incomplete = contact();
        incomplete.remove("website");
        givenOrganisationHas(incomplete, "en");

        assertEquals(Collections.emptyList(), service.completeLanguages(templateSet));
    }

    @Test
    public void otherOrganisationLanguagesAreNeverCompleteUntilAvniServer1156() {
        givenSetHas(Locale.en, false);
        givenSetHas(Locale.hi_IN, false);
        givenOrganisationHas(contact(), "en", "hi_IN");

        assertEquals(List.of("en"), service.completeLanguages(templateSet));
    }

    @Test
    public void aMissingSetIsAProgrammingError() {
        givenOrganisationHas(contact(), "en");

        assertThrows(IllegalArgumentException.class, () -> service.completeLanguages(null));
    }
}
