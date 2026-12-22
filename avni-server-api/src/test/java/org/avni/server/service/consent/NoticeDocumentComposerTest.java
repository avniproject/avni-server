package org.avni.server.service.consent;

import org.avni.server.dao.TranslationRepository;
import org.avni.server.dao.consent.ConsentTemplateSetLanguageRepository;
import org.avni.server.domain.*;
import org.avni.server.domain.Locale;
import org.avni.server.domain.consent.*;
import org.avni.server.service.OrganisationConfigService;
import org.avni.server.service.builder.TestConsentNoticeService;
import org.avni.server.util.BadRequestError;
import org.junit.Before;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The notice written from a draft like the Health sample, with notice.v1 as committed in avni-product-ops.
 */
public class NoticeDocumentComposerTest {
    private static final long ORG_ID = 1L;
    private static final String LABEL = "2026.1.0";

    private ConsentNoticeTreeService treeService;
    private ConsentTemplateSetLanguageRepository languageRepository;
    private OrganisationConfigService organisationConfigService;
    private TranslationRepository translationRepository;
    private NoticeDocumentComposer composer;
    private JsonObject english;
    private ConsentTemplateSet noticeV1;

    @Before
    public void setUp() {
        treeService = mock(ConsentNoticeTreeService.class);
        languageRepository = mock(ConsentTemplateSetLanguageRepository.class);
        organisationConfigService = mock(OrganisationConfigService.class);
        translationRepository = mock(TranslationRepository.class);
        composer = new NoticeDocumentComposer(treeService, languageRepository, organisationConfigService, translationRepository);

        JsonObject set = TestConsentNoticeService.noticeV1();
        noticeV1 = new ConsentTemplateSet();
        noticeV1.setName("notice.v1");
        noticeV1.setStructure(new JsonObject((Map<String, Object>) set.get("structure")));
        english = new JsonObject((Map<String, Object>) ((Map<?, ?>) set.get("languages")).get("en"));
        whenWording(Locale.en, english);
        when(organisationConfigService.getDataProtectionContact(any(Long.class))).thenReturn(contact());
    }

    @Test
    public void sectionsComeInTheCardsOrder() {
        NoticeDocument document = compose(tree());

        assertEquals(Arrays.asList("Before we register you", "What we collect and why", "Screening and early detection", "Referral and follow-up",
                        "Who we share it with", "How long we keep it", "Withdrawing consent", "Your rights", "Complaints", "Contact", null),
                document.sections().stream().map(NoticeSection::heading).toList());
        assertEquals(List.of("Asha Trust is asking for your permission to collect and use your personal information. Please listen carefully. You can say no."),
                document.sections().get(0).paragraphs());
        assertEquals(List.of(), document.sections().get(1).paragraphs());
    }

    @Test
    public void aDraftWithoutAHeadingOpensWithoutOne() {
        ConsentNoticeTree tree = tree();
        tree.version().setHeadingCode(null);

        assertNull(compose(tree).sections().get(0).heading());
    }

    @Test
    public void purposeSaysCategoryDetailFormsItemsThenDisclosures() {
        NoticeDocument document = compose(tree());

        assertEquals(List.of(
                "We check you for early signs of: Oral cancer or Breast cancer.",
                "This covers: Person, Screening.",
                "Information: Full name, Age or date of birth, Phone number, Ration shop visits",
                "We take photos as part of this."), section(document, "Screening and early detection").paragraphs());
        assertEquals(List.of(
                "If you need more care, we refer you to a doctor or hospital and stay in touch to see how you are.",
                "We may refer you to the district hospital.",
                "This covers: Pregnancy.",
                "Information: Full name, Phone number",
                "We may call you about this.",
                "We may visit your home about this."), section(document, "Referral and follow-up").paragraphs());
    }

    @Test
    public void conditionsComeFromDomainTagsOnly() {
        ConsentNoticeTree tree = tree();
        tree.purposes().get(0).setTagCodes(List.of("ORAL_CANCER", "PHOTOS_TAKEN"));

        assertEquals("We check you for early signs of: Oral cancer.", section(compose(tree), "Screening and early detection").paragraphs().get(0));
    }

    @Test
    public void conditionsFallBackWhenNoDomainTag() {
        ConsentNoticeTree tree = tree();
        tree.purposes().get(0).setTagCodes(List.of("SCREENING", "HEALTH_DATA"));

        assertEquals("We check you for early signs of: the conditions in this purpose.",
                section(compose(tree), "Screening and early detection").paragraphs().get(0));
    }

    @Test
    public void onlyDisclosureTagsAddASentence() {
        ConsentNoticeTree tree = tree();
        tree.purposes().get(0).setTagCodes(List.of("ORAL_CANCER", "HEALTH_DATA", "DOCUMENT_SCANNED"));

        assertEquals(3, section(compose(tree), "Screening and early detection").paragraphs().size());
    }

    @Test
    public void aDisclosureSentenceCanNameTheStaff() {
        ConsentNoticeTree tree = tree();
        tree.purposes().get(0).setTagCodes(List.of("AUTOMATIC_RISK_SCORE"));

        assertEquals("The app works out a risk score from your answers. A ASHA checks it.",
                section(compose(tree), "Screening and early detection").paragraphs().get(3));
    }

    @Test
    public void formsAreNamedWithTheOrganisationsTranslations() {
        Translation translation = new Translation();
        translation.setLanguage(Locale.en);
        translation.setTranslationJson(new JsonObject(Map.of("Pregnancy", "Pregnancy programme", "Person", " ")));
        when(translationRepository.findByOrganisationIdAndLanguage(ORG_ID, Locale.en)).thenReturn(translation);

        NoticeDocument document = compose(tree());

        assertEquals("This covers: Pregnancy programme.", section(document, "Referral and follow-up").paragraphs().get(2));
        assertEquals("a blank translation is no translation", "This covers: Person, Screening.",
                section(document, "Screening and early detection").paragraphs().get(1));
    }

    @Test
    public void organisationDataItemsFollowAvnisItems() {
        assertTrue(section(compose(tree()), "Screening and early detection").paragraphs()
                .contains("Information: Full name, Age or date of birth, Phone number, Ration shop visits"));
    }

    @Test
    public void recipientSentencesFillNamesAndPurposes() {
        NoticeSection recipients = section(compose(tree()), "Who we share it with");

        assertEquals(List.of("We share your information only with:"), recipients.paragraphs());
        assertEquals(List.of(
                "Doctors, hospitals and clinics we refer you to, so they can treat you (District hospital).",
                "The government department (Health Department), for: Screening and early detection."), recipients.items());
    }

    @Test
    public void aRecipientServingTwoPurposesNamesThemInPurposeOrder() {
        ConsentNoticeTree tree = tree();
        ConsentNoticeRecipient government = tree.recipients().get(1);
        government.setPurposeUuids(List.of("purpose-2", "purpose-1"));

        assertEquals("The government department (Health Department), for: Screening and early detection, Referral and follow-up.",
                section(compose(tree), "Who we share it with").items().get(1));
    }

    @Test
    public void retentionUsesTheTriggerAndUnitSentenceAndEndsWithTheLawClause() {
        List<String> paragraphs = section(compose(tree()), "How long we keep it").paragraphs();

        assertEquals(List.of("We keep your information for 5 years after your last visit. After that we delete it, unless a law requires us to keep it longer."), paragraphs);
        assertTrue(paragraphs.get(paragraphs.size() - 1).endsWith("unless a law requires us to keep it longer."));
    }

    @Test
    public void withdrawalAndRightsListTheChannelsWithTheStaffTerm() {
        NoticeDocument document = compose(tree());

        assertEquals("You can withdraw your consent at any time, and it is as easy as giving it: tell your ASHA or call us. " +
                        "If you withdraw, we will stop collecting new information and stop the services that need it. Care you have already received is not affected.",
                section(document, "Withdrawing consent").paragraphs().get(0));
        String rights = section(document, "Your rights").paragraphs().get(0);
        assertTrue(rights, rights.endsWith("To do this: tell your ASHA or call us. We will reply within 30 days."));
    }

    @Test
    public void threeChannelsAreJoinedWithCommasAndOr() {
        ConsentNoticeTree tree = tree();
        tree.version().setWithdrawalChannels(List.of("FIELD_WORKER", "PHONE", "EMAIL"));

        assertTrue(section(compose(tree), "Withdrawing consent").paragraphs().get(0).contains(": tell your ASHA, call us or email us."));
    }

    @Test
    public void theEffectUsesTheLowerCasePhraseWhenTheSetHasOne() {
        String withdrawal = section(compose(tree()), "Withdrawing consent").paragraphs().get(0);

        assertTrue(withdrawal, withdrawal.contains("we will stop collecting new information and stop the services that need it."));
    }

    @Test
    public void theEffectFallsBackToTheOptionLabelInAnOlderSet() {
        english.remove("withdrawalEffectPhrase.STOP_NEW_AND_SERVICES");
        english.remove("withdrawalEffectPhrase.STOP_NEW_ONLY");

        String withdrawal = section(compose(tree()), "Withdrawing consent").paragraphs().get(0);

        assertTrue(withdrawal, withdrawal.contains("we will Stop collecting new information and stop the services that need it."));
    }

    @Test
    public void complaintsSayHowToComplain() {
        assertEquals(List.of("If you have a complaint, contact us first. If you are not happy with our reply, you can complain to the Data Protection Board of India."),
                section(compose(tree()), "Complaints").paragraphs());
    }

    @Test
    public void contactSectionListsTheContact() {
        NoticeSection contact = section(compose(tree()), "Contact");

        assertEquals(List.of(), contact.paragraphs());
        assertEquals(List.of("Asha Trust", "Ravi Kumar", "Data Protection Officer", "+919876543210", "dpo@ashatrust.org", "https://ashatrust.org"), contact.items());
    }

    @Test
    public void versionLineNamesLabelTypeAndOrganisation() {
        List<NoticeSection> sections = compose(tree()).sections();
        NoticeSection last = sections.get(sections.size() - 1);

        assertNull(last.heading());
        assertEquals(List.of("Notice version 2026.1.0 · Person · Asha Trust"), last.paragraphs());
    }

    @Test
    public void aDraftWithoutALabelComposesForPreviewWithoutAVersionLine() {
        ConsentNoticeTree tree = tree();
        when(treeService.read(tree.version())).thenReturn(tree);

        NoticeDocument document = composer.compose(tree.version(), Locale.en);

        assertEquals("Contact", document.sections().get(document.sections().size() - 1).heading());
    }

    @Test
    public void noSectionHasNullLists() {
        for (NoticeSection section : compose(tree()).sections()) {
            assertNotNull(section.paragraphs());
            assertNotNull(section.items());
        }
    }

    @Test
    public void missingWordingKeyIsRefusedNamingIt() {
        english.remove("notice.rights");

        BadRequestError error = assertThrows(BadRequestError.class, () -> compose(tree()));

        assertEquals("Avni's wording set notice.v1 has no en text for notice.rights", error.getMessage());
    }

    @Test
    public void unknownPlaceholderInTheWordingIsRefused() {
        english.put("notice.opening", "{{orgName}} asks");

        BadRequestError error = assertThrows(BadRequestError.class, () -> compose(tree()));

        assertEquals("Avni's wording set notice.v1 (en) uses {{orgName}} in notice.opening, which the server doesn't know how to fill", error.getMessage());
    }

    @Test
    public void aKnownPlaceholderWhereItCantBeFilledIsRefused() {
        english.put("notice.opening", "{{org}} keeps it for {{unit}}");

        BadRequestError error = assertThrows(BadRequestError.class, () -> compose(tree()));

        assertEquals("Avni's wording set notice.v1 (en) uses {{unit}} in notice.opening, which can't be filled there", error.getMessage());
    }

    @Test
    public void aLanguageTheSetDoesNotHaveIsRefused() {
        ConsentNoticeTree tree = tree();
        when(treeService.read(tree.version())).thenReturn(tree);

        BadRequestError error = assertThrows(BadRequestError.class, () -> composer.compose(tree.version(), LABEL, Locale.ka_IN));

        assertEquals("Avni's wording set notice.v1 has no ka_IN wording", error.getMessage());
    }

    @Test
    public void anIncompleteContactIsRefused() {
        Map<String, Object> contact = contact();
        contact.remove("email");
        when(organisationConfigService.getDataProtectionContact(any(Long.class))).thenReturn(contact);

        BadRequestError error = assertThrows(BadRequestError.class, () -> compose(tree()));

        assertEquals("The data protection contact is missing: email", error.getMessage());
    }

    NoticeDocument compose(ConsentNoticeTree tree) {
        when(treeService.read(tree.version())).thenReturn(tree);
        return composer.compose(tree.version(), LABEL, Locale.en);
    }

    void whenWording(Locale locale, JsonObject content) {
        ConsentTemplateSetLanguage language = new ConsentTemplateSetLanguage();
        language.setTemplateSet(noticeV1);
        language.setLocale(locale);
        language.setContent(content);
        when(languageRepository.findByTemplateSetAndLocale(eq(noticeV1), eq(locale))).thenReturn(language);
    }

    static NoticeSection section(NoticeDocument document, String heading) {
        return document.sections().stream().filter(section -> heading.equals(section.heading())).findFirst()
                .orElseThrow(() -> new AssertionError("No section " + heading));
    }

    static Map<String, Object> contact() {
        Map<String, Object> contact = new LinkedHashMap<>();
        contact.put("publicName", "Asha Trust");
        contact.put("role", "Data Protection Officer");
        contact.put("name", "Ravi Kumar");
        contact.put("phone", "+919876543210");
        contact.put("email", "dpo@ashatrust.org");
        contact.put("staffTerm", "ASHA");
        contact.put("website", "https://ashatrust.org");
        return contact;
    }

    /**
     * Like the Health sample, plus one organisation data item, a detail, a programme link and a GOVERNMENT recipient
     * serving one purpose. Ids and uuids are given so a second tree can differ only in them.
     */
    ConsentNoticeTree tree() {
        return tree(ORG_ID, 100L, "version-1");
    }

    ConsentNoticeTree tree(long organisationId, long idBase, String versionUuid) {
        SubjectType person = new SubjectType();
        person.setId(idBase + 1);
        person.setName("Person");
        EncounterType screening = new EncounterType();
        screening.setId(idBase + 2);
        screening.setName("Screening");
        Program pregnancy = new Program();
        pregnancy.setId(idBase + 3);
        pregnancy.setName("Pregnancy");

        ConsentNoticeVersion version = new ConsentNoticeVersion();
        version.setId(idBase);
        version.setUuid(versionUuid);
        version.setOrganisationId(organisationId);
        version.setSubjectType(person);
        version.setTemplateSet(noticeV1);
        version.setVersionOrder(1);
        version.setDomain("HEALTH");
        version.setHeadingCode("BEFORE_WE_REGISTER_YOU");
        version.setRetentionCount(5);
        version.setRetentionUnit("YEARS");
        version.setRetentionTrigger("LAST_VISIT");
        version.setWithdrawalChannels(List.of("FIELD_WORKER", "PHONE"));
        version.setWithdrawalEffect("STOP_NEW_AND_SERVICES");
        version.setReplyDays(30);

        ConsentPersonalDataItem rationShop = new ConsentPersonalDataItem();
        rationShop.setId(idBase + 4);
        rationShop.setUuid("item-1");
        rationShop.setName("Ration shop visits");

        ConsentNoticePurpose screeningPurpose = purpose(version, idBase + 5, "purpose-1", "Screening and early detection", "SCREENING", null, 1,
                List.of("FULL_NAME", "AGE_OR_DATE_OF_BIRTH", "PHONE_NUMBER"), List.of("item-1"),
                List.of("ORAL_CANCER", "BREAST_CANCER", "SCREENING", "HEALTH_DATA", "PHOTOS_TAKEN"));
        ConsentNoticePurpose referral = purpose(version, idBase + 6, "purpose-2", "Referral and follow-up", "REFERRAL_FOLLOWUP",
                "We may refer you to the district hospital.", 2, List.of("FULL_NAME", "PHONE_NUMBER"), List.of(),
                List.of("REFERRAL", "PHONE_CALLS", "HOME_VISITS"));

        Map<String, List<ConsentNoticePurposeLink>> links = new LinkedHashMap<>();
        links.put("purpose-1", List.of(link(screeningPurpose, idBase + 7, person, null, null, 1), link(screeningPurpose, idBase + 8, null, null, screening, 2)));
        links.put("purpose-2", List.of(link(referral, idBase + 9, null, pregnancy, null, 1)));

        List<ConsentNoticeRecipient> recipients = List.of(
                recipient(version, idBase + 10, "HEALTH_PROVIDER", "District hospital", List.of("purpose-2"), 1),
                recipient(version, idBase + 11, "GOVERNMENT", "Health Department", List.of("purpose-1"), 2));
        return new ConsentNoticeTree(version, List.of(screeningPurpose, referral), links, recipients, Map.of("item-1", rationShop));
    }

    private static ConsentNoticePurpose purpose(ConsentNoticeVersion version, long id, String uuid, String name, String category, String detail,
                                                int displayOrder, List<String> items, List<String> orgItems, List<String> tags) {
        ConsentNoticePurpose purpose = new ConsentNoticePurpose();
        purpose.setId(id);
        purpose.setUuid(uuid);
        purpose.setConsentNoticeVersion(version);
        purpose.setName(name);
        purpose.setCategoryCode(category);
        purpose.setDetail(detail);
        purpose.setDisplayOrder(displayOrder);
        purpose.setDataItemCodes(items);
        purpose.setOrgDataItemUuids(orgItems);
        purpose.setTagCodes(tags);
        return purpose;
    }

    private static ConsentNoticePurposeLink link(ConsentNoticePurpose purpose, long id, SubjectType subjectType, Program program,
                                                 EncounterType encounterType, int displayOrder) {
        ConsentNoticePurposeLink link = new ConsentNoticePurposeLink();
        link.setId(id);
        link.setPurpose(purpose);
        link.setSubjectType(subjectType);
        link.setProgram(program);
        link.setEncounterType(encounterType);
        link.setDisplayOrder(displayOrder);
        return link;
    }

    private static ConsentNoticeRecipient recipient(ConsentNoticeVersion version, long id, String type, String names, List<String> purposeUuids,
                                                    int displayOrder) {
        ConsentNoticeRecipient recipient = new ConsentNoticeRecipient();
        recipient.setId(id);
        recipient.setConsentNoticeVersion(version);
        recipient.setTypeCode(type);
        recipient.setNames(names);
        recipient.setPurposeUuids(purposeUuids);
        recipient.setDisplayOrder(displayOrder);
        return recipient;
    }
}
