package org.avni.server.service.consent;

import jakarta.persistence.EntityNotFoundException;
import org.avni.server.dao.consent.ConsentTemplateSetLanguageRepository;
import org.avni.server.dao.consent.ConsentTemplateSetRepository;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.Locale;
import org.avni.server.domain.consent.ConsentTemplateSet;
import org.avni.server.domain.consent.ConsentTemplateSetLanguage;
import org.avni.server.service.builder.TestConsentNoticeService;
import org.avni.server.util.BadRequestError;
import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

public class ConsentTemplateSetServiceTest {
    private ConsentTemplateSetRepository templateSetRepository;
    private ConsentTemplateSetLanguageRepository languageRepository;
    private ConsentTemplateSetService service;

    @Before
    public void setUp() {
        templateSetRepository = mock(ConsentTemplateSetRepository.class);
        languageRepository = mock(ConsentTemplateSetLanguageRepository.class);
        service = new ConsentTemplateSetService(templateSetRepository, languageRepository);
    }

    @Test
    public void releaseIsRefusedWhenALanguageMissesAKeyAndNamesTheGap() {
        ConsentTemplateSet draft = draft("notice.v2");
        ConsentTemplateSetLanguage english = completeLanguage(draft, Locale.en, "dataItems.NAME", "Name", "retention.LAST_VISIT.years", "{{retentionPeriod}} years after the last visit");
        ConsentTemplateSetLanguage hindi = completeLanguage(draft, Locale.hi_IN, "dataItems.NAME", "नाम");
        when(languageRepository.findAllByTemplateSetAndIsVoidedFalseOrderByLocaleAsc(draft)).thenReturn(List.of(english, hindi));

        BadRequestError error = assertThrows(BadRequestError.class, () -> service.release(draft.getUuid(), 0));

        assertTrue(error.getMessage(), error.getMessage().contains("hi_IN has no wording for retention.LAST_VISIT.years"));
        assertFalse(draft.isReleased());
        verify(templateSetRepository, never()).save(any());
    }

    @Test
    public void releaseIsRefusedWhenACodeHasNoLabel() {
        ConsentTemplateSet draft = draft("notice.v2");
        draft.getStructure().put("dataItems", Map.of("NAME", Map.of("group", "IDENTITY"), "PHONE", Map.of("group", "CONTACT")));
        when(languageRepository.findAllByTemplateSetAndIsVoidedFalseOrderByLocaleAsc(draft))
                .thenReturn(List.of(language(draft, Locale.en, "dataItems.NAME", "Name")));

        BadRequestError error = assertThrows(BadRequestError.class, () -> service.release(draft.getUuid(), 0));

        assertTrue(error.getMessage(), error.getMessage().contains("en has no wording for dataItems.PHONE"));
    }

    @Test
    public void releaseIsRefusedWithoutEnglish() {
        ConsentTemplateSet draft = draft("notice.v2");
        when(languageRepository.findAllByTemplateSetAndIsVoidedFalseOrderByLocaleAsc(draft))
                .thenReturn(List.of(language(draft, Locale.hi_IN, "dataItems.NAME", "नाम")));

        BadRequestError error = assertThrows(BadRequestError.class, () -> service.release(draft.getUuid(), 0));

        assertTrue(error.getMessage(), error.getMessage().contains("English is missing"));
    }

    @Test
    public void blankWordingCountsAsMissing() {
        ConsentTemplateSet draft = draft("notice.v2");
        List<String> gaps = ConsentTemplateSetService.releaseGaps(draft.getStructure(),
                List.of(completeLanguage(draft, Locale.en, "rights.ACCESS", "  ")));
        assertEquals(List.of("en has no wording for rights.ACCESS"), gaps);
    }

    @Test
    public void completeSetIsReleased() {
        ConsentTemplateSet draft = draft("notice.v2");
        draft.getStructure().put("dataItems", Map.of("NAME", Map.of("group", "IDENTITY")));
        when(languageRepository.findAllByTemplateSetAndIsVoidedFalseOrderByLocaleAsc(draft)).thenReturn(List.of(
                completeLanguage(draft, Locale.en, "dataItems.NAME", "Name", "dataItemGroup.IDENTITY", "Identity"),
                completeLanguage(draft, Locale.ka_IN, "dataItems.NAME", "ಹೆಸರು", "dataItemGroup.IDENTITY", "ಗುರುತು")));
        when(templateSetRepository.save(draft)).thenReturn(draft);

        service.release(draft.getUuid(), 0);

        assertTrue(draft.isReleased());
        assertNotNull(draft.getReleasedDateTime());
    }

    @Test
    public void aReleasedSetRefusesEveryChange() {
        ConsentTemplateSet released = draft("notice.v1");
        released.release();

        assertThrows(BadRequestError.class, () -> service.saveStructure(released.getUuid(), 0, new JsonObject()));
        assertThrows(BadRequestError.class, () -> service.saveLanguage(released.getUuid(), 0, Locale.en, new JsonObject()));
        assertThrows(BadRequestError.class, () -> service.release(released.getUuid(), 0));
        verify(templateSetRepository, never()).save(any());
        verify(languageRepository, never()).save(any());
    }

    @Test
    public void importOfAReleasedNameIsRefused() {
        ConsentTemplateSet released = draft("notice.v1");
        released.release();
        when(templateSetRepository.findByNameForUpdate("notice.v1")).thenReturn(released);

        JsonObject exported = new JsonObject().with("name", "notice.v1").with("structure", new JsonObject())
                .with("languages", new JsonObject().with("en", new JsonObject()));
        BadRequestError error = assertThrows(BadRequestError.class, () -> service.importSet(exported, null));

        assertTrue(error.getMessage(), error.getMessage().contains("already released"));
        verify(templateSetRepository, never()).save(any());
    }

    @Test
    public void structureRefusesUnknownListsAndAReplacementThatIsNotInTheList() {
        JsonObject structure = new JsonObject()
                .with("colours", Map.of())
                .with("dataItems", Map.of("AADHAAR", Map.of("deprecatedIn", "notice.v2", "replacedBy", "ID_NUMBER")));

        BadRequestError error = assertThrows(BadRequestError.class, () -> ConsentTemplateSetService.validateStructure(structure));

        assertTrue(error.getMessage(), error.getMessage().contains("colours is not one of"));
        assertTrue(error.getMessage(), error.getMessage().contains("dataItems.AADHAAR is replaced by ID_NUMBER, which is not in dataItems"));
    }

    @Test
    public void wordingMustBeText() {
        BadRequestError error = assertThrows(BadRequestError.class,
                () -> ConsentTemplateSetService.validateContent(new JsonObject().with("dataItems.NAME", 5)));
        assertTrue(error.getMessage(), error.getMessage().contains("dataItems.NAME must be text"));
    }

    @Test
    public void unknownLocaleIsRefusedWithTheKnownOnes() {
        BadRequestError error = assertThrows(BadRequestError.class, () -> ConsentTemplateSetService.parseLocale("kn_IN"));
        assertTrue(error.getMessage(), error.getMessage().contains("ka_IN"));
    }

    @Test
    public void optionsMarkRetiredCodesWithTheirReplacementAndUseTheChosenLanguage() {
        ConsentTemplateSet released = draft("notice.v1");
        released.getStructure().put("dataItems", Map.of(
                "AADHAAR", Map.of("group", "IDENTITY", "sensitive", true, "deprecatedIn", "notice.v1", "replacedBy", "ID_NUMBER"),
                "ID_NUMBER", Map.of("group", "IDENTITY", "sensitive", true)));
        released.release();
        when(languageRepository.findByTemplateSetAndLocale(released, Locale.hi_IN))
                .thenReturn(language(released, Locale.hi_IN, "dataItems.AADHAAR", "आधार", "dataItems.ID_NUMBER", "पहचान संख्या"));

        JsonObject options = service.options(released.getUuid(), Locale.hi_IN);

        @SuppressWarnings("unchecked")
        List<JsonObject> dataItems = (List<JsonObject>) ((JsonObject) options.get("lists")).get("dataItems");
        JsonObject aadhaar = dataItems.stream().filter(o -> "AADHAAR".equals(o.get("code"))).findFirst().orElseThrow();
        assertEquals("आधार", aadhaar.get("label"));
        assertEquals(true, aadhaar.get("retired"));
        assertEquals("ID_NUMBER", aadhaar.get("replacedBy"));
        assertEquals("IDENTITY", aadhaar.get("group"));
        JsonObject idNumber = dataItems.stream().filter(o -> "ID_NUMBER".equals(o.get("code"))).findFirst().orElseThrow();
        assertEquals(false, idNumber.get("retired"));
    }

    @Test
    public void optionsForALanguageTheSetLacksAreRefused() {
        ConsentTemplateSet released = draft("notice.v1");
        released.release();
        when(languageRepository.findAllByTemplateSetAndIsVoidedFalseOrderByLocaleAsc(released))
                .thenReturn(List.of(language(released, Locale.en, "dataItems.NAME", "Name")));

        BadRequestError error = assertThrows(BadRequestError.class, () -> service.options(released.getUuid(), Locale.mr_IN));
        assertTrue(error.getMessage(), error.getMessage().contains("has no mr_IN wording. It has: en"));
    }

    @Test
    public void aStructureWithTheOldListOfTagsIsRefusedNamingTheThreeListsThatReplacedIt() {
        JsonObject structure = new JsonObject()
                .with("tags", Map.of("DIABETES", Map.of("group", "DOMAIN", "disclosure", false)))
                .with("domainSamples", Map.of("HEALTH", Map.of("purposes", List.of(Map.of("category", "SCREENING", "tags", List.of("DIABETES"))))))
                .with("internalTags", Map.of("SURVEY", Map.of("group", "ACTIVITY", "disclosure", true)));

        BadRequestError error = assertThrows(BadRequestError.class, () -> ConsentTemplateSetService.validateStructure(structure));

        assertEquals("The structure can't be saved: tags is now three lists: put each code in conditions, collectionMethods or internalTags; " +
                "internalTags.SURVEY has disclosure, which is no longer read: a code that adds a sentence goes in collectionMethods; " +
                "domainSamples.HEALTH has a purpose with tags: put each code in its conditions, collectionMethods or internalTags", error.getMessage());
    }

    @Test
    public void wordingUnderTheOldTagKeysIsRefusedNamingTheNewOnes() {
        JsonObject content = new JsonObject().with("tags.DIABETES", "Diabetes").with("tagGroup.DOMAIN", "Domain").with("disclosureSentence.SMS", "We may send you SMS.");

        BadRequestError error = assertThrows(BadRequestError.class, () -> ConsentTemplateSetService.validateContent(content));

        assertEquals("The wording can't be saved: disclosureSentence.SMS is now collectionMethodSentence.SMS; " +
                "tagGroup.DOMAIN is now collectionMethodGroup.DOMAIN or internalTagGroup.DOMAIN; " +
                "tags.DIABETES is now conditions.DIABETES, collectionMethods.DIABETES or internalTags.DIABETES", error.getMessage());
    }

    private ConsentTemplateSet draft(String name) {
        ConsentTemplateSet templateSet = new ConsentTemplateSet();
        templateSet.assignUUID();
        templateSet.setName(name);
        templateSet.setStructure(new JsonObject());
        when(templateSetRepository.findByUuid(templateSet.getUuid())).thenReturn(templateSet);
        when(templateSetRepository.findByUuidForUpdate(templateSet.getUuid())).thenReturn(templateSet);
        return templateSet;
    }

    private ConsentTemplateSetLanguage language(ConsentTemplateSet templateSet, Locale locale, String... keysAndTexts) {
        ConsentTemplateSetLanguage language = new ConsentTemplateSetLanguage();
        language.assignUUID();
        language.setTemplateSet(templateSet);
        language.setLocale(locale);
        JsonObject content = new JsonObject();
        for (int i = 0; i < keysAndTexts.length; i += 2) content.put(keysAndTexts[i], keysAndTexts[i + 1]);
        language.setContent(content);
        return language;
    }

    private ConsentTemplateSetLanguage completeLanguage(ConsentTemplateSet templateSet, Locale locale, String... keysAndTexts) {
        ConsentTemplateSetLanguage language = language(templateSet, locale);
        language.setContent(TestConsentNoticeService.wording(keysAndTexts));
        return language;
    }

    @Test
    public void aDraftIsAnsweredLikeAnUnknownSetSoItsNameDoesNotReachOrganisationUsers() {
        ConsentTemplateSet draft = draft("notice.v2");

        EntityNotFoundException error = assertThrows(EntityNotFoundException.class, () -> service.options(draft.getUuid(), Locale.en));

        assertFalse(error.getMessage(), error.getMessage().contains("notice.v2"));
        verifyNoInteractions(languageRepository);
    }

    @Test
    public void aStructureAttributeCannotReplaceTheCodeOrTheTranslatedLabel() {
        ConsentTemplateSet released = draft("notice.v1");
        released.getStructure().put("dataItems", Map.of("NAME", Map.of("code", "OTHER", "label", "internal", "group", "IDENTITY")));
        released.release();
        when(languageRepository.findByTemplateSetAndLocale(released, Locale.hi_IN))
                .thenReturn(language(released, Locale.hi_IN, "dataItems.NAME", "नाम"));

        JsonObject options = service.options(released.getUuid(), Locale.hi_IN);

        @SuppressWarnings("unchecked")
        JsonObject name = ((List<JsonObject>) ((JsonObject) options.get("lists")).get("dataItems")).get(0);
        assertEquals("NAME", name.get("code"));
        assertEquals("नाम", name.get("label"));
        assertEquals("IDENTITY", name.get("group"));
    }

    @Test
    public void aSaveFromAStaleCopyIsRefusedAndChangesNothing() {
        ConsentTemplateSet draft = draft("notice.v2");
        draft.setVersion(3);

        BadRequestError error = assertThrows(BadRequestError.class,
                () -> service.saveStructure(draft.getUuid(), 2, new JsonObject()));
        assertTrue(error.getMessage(), error.getMessage().contains("changed by someone else"));
        assertThrows(BadRequestError.class, () -> service.saveLanguage(draft.getUuid(), 2, Locale.en, new JsonObject()));
        assertThrows(BadRequestError.class, () -> service.release(draft.getUuid(), 2));
        verify(templateSetRepository, never()).save(any());
        verify(languageRepository, never()).save(any());
    }

    @Test
    public void everySaveMovesTheVersionOn() {
        ConsentTemplateSet draft = draft("notice.v2");
        when(templateSetRepository.save(draft)).thenReturn(draft);

        service.saveStructure(draft.getUuid(), 0, new JsonObject());
        service.saveLanguage(draft.getUuid(), 1, Locale.en, new JsonObject().with("dataItems.NAME", "Name"));

        assertEquals(2, draft.getVersion());
    }
}
